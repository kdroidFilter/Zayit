package io.github.kdroidfilter.seforimapp.core.history

import androidx.compose.runtime.Stable
import io.github.kdroidfilter.seforim.tabs.SearchScope
import io.github.kdroidfilter.seforimapp.db.Reading_place
import io.github.kdroidfilter.seforimapp.db.UserSettingsDb
import io.github.kdroidfilter.seforimapp.db.Visit_history
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext

/** One deduplicated history entry (Chrome-like: last visit wins, count accumulates). */
@Stable
data class VisitEntry(
    val key: String,
    val kind: VisitKind,
    val bookId: Long?,
    val searchQuery: String?,
    val title: String,
    val visitedAt: Long,
    val visitCount: Long,
    val tocEntryId: Long? = null,
    val lineId: Long? = null,
    val searchScope: SearchScope = SearchScope.Global,
    val searchGlobalExtended: Boolean = false,
)

/** A place the user was reading at: the section [label] of a book, at [lineId]. */
@Stable
data class ReadingPlace(
    val bookId: Long,
    /** The section's TOC entry; 0 in a book without a table of contents. */
    val tocEntryId: Long,
    val bookTitle: String,
    val label: String,
    val lineId: Long,
    val readAt: Long,
)

enum class VisitKind { BOOK, SEARCH }

/**
 * Persistent full visit history (the chrome://history equivalent): every opened book and every
 * executed search, unbounded, stored in the local user database. Rows are deduplicated by target
 * key; a revisit bumps `visitedAt`/`visitCount`.
 *
 * Reads are on-demand SQL queries (recency-ordered, LIKE search); [revision] bumps on every
 * write so UI can re-run its current query reactively.
 */
class HistoryStore(
    database: UserSettingsDb,
) {
    private val queries = database.visitHistoryQueries
    private val placeQueries = database.readingPlacesQueries

    private val _revision = MutableStateFlow(0L)
    val revision: StateFlow<Long> = _revision.asStateFlow()

    /**
     * Records a book visit at an optional TOC position (Chrome records precise URLs, we record
     * book + chapter): one history row per (book, tocEntry), with the line to reopen at.
     */
    suspend fun recordBookVisit(
        bookId: Long,
        title: String,
        timestamp: Long,
        tocEntryId: Long? = null,
        lineId: Long? = null,
    ): Unit =
        withContext(Dispatchers.IO) {
            if (title.isBlank()) return@withContext
            queries.upsertVisit(
                key = if (tocEntryId != null) "book:$bookId:$tocEntryId" else "book:$bookId",
                kind = KIND_BOOK,
                bookId = bookId,
                searchQuery = null,
                title = title,
                visitedAt = timestamp,
                tocEntryId = tocEntryId,
                lineId = lineId,
                searchCategoryId = null,
                searchBookId = null,
                searchTocId = null,
                searchExtended = false,
            )
            _revision.update { it + 1 }
        }

    /**
     * Records an executed search with the [scope] it ran in: one history row per (query, scope, extended), titled
     * with [scopeLabel] (the scope's name) so a scoped search reads apart from the same query elsewhere.
     */
    suspend fun recordSearchVisit(
        query: String,
        scope: SearchScope,
        globalExtended: Boolean,
        scopeLabel: String?,
        timestamp: Long,
    ): Unit =
        withContext(Dispatchers.IO) {
            val q = query.trim()
            if (q.isBlank()) return@withContext
            queries.upsertVisit(
                key = searchKey(q, scope, globalExtended),
                kind = KIND_SEARCH,
                bookId = null,
                searchQuery = q,
                title = if (scopeLabel.isNullOrBlank()) q else "$q — $scopeLabel",
                visitedAt = timestamp,
                tocEntryId = null,
                lineId = null,
                searchCategoryId = null,
                searchBookId =
                    when (scope) {
                        is SearchScope.Book -> scope.bookId
                        is SearchScope.Toc -> scope.bookId
                        else -> null
                    },
                searchTocId = (scope as? SearchScope.Toc)?.tocId,
                searchExtended = globalExtended,
            )
            _revision.update { it + 1 }
        }

    /** Most recent entries, or entries whose title matches [query] when non-blank. */
    suspend fun query(
        query: String,
        limit: Int,
    ): List<VisitEntry> =
        withContext(Dispatchers.IO) {
            val rows =
                if (query.isBlank()) {
                    queries.selectRecent(limit.toLong()).executeAsList()
                } else {
                    queries.searchByTitle(query = query.trim(), limitCount = limit.toLong()).executeAsList()
                }
            rows.map { it.toEntry() }
        }

    /** Remembers [place], the line reached in its section; each book keeps its latest [PLACES_PER_BOOK] sections. */
    suspend fun recordPlace(place: ReadingPlace): Unit =
        withContext(Dispatchers.IO) {
            val latest = placeQueries.selectPlaces(place.bookId).executeAsList().firstOrNull()
            // A tab brought back where it was: nothing new was read
            if (latest?.lineId == place.lineId) return@withContext
            placeQueries.transaction {
                with(place) { placeQueries.upsertPlace(bookId, tocEntryId, bookTitle, label, lineId, readAt) }
                placeQueries.trimPlaces(bookId = place.bookId, keep = PLACES_PER_BOOK)
            }
            _revision.update { it + 1 }
        }

    /** The places last read in [bookId], the latest first. */
    suspend fun places(bookId: Long): List<ReadingPlace> =
        withContext(Dispatchers.IO) { placeQueries.selectPlaces(bookId).executeAsList().map { it.toPlace() } }

    /** The latest place of each of the [limit] books read last. */
    suspend fun latestPlaces(limit: Int): List<ReadingPlace> =
        withContext(Dispatchers.IO) { placeQueries.selectLatest(limit.toLong()).executeAsList().map { it.toPlace() } }

    private fun Reading_place.toPlace() = ReadingPlace(bookId, tocEntryId, bookTitle, label, lineId, readAt)

    suspend fun delete(key: String): Unit =
        withContext(Dispatchers.IO) {
            queries.deleteByKey(key)
            _revision.update { it + 1 }
        }

    suspend fun clearAll(): Unit =
        withContext(Dispatchers.IO) {
            queries.deleteAll()
            placeQueries.deleteAllPlaces()
            _revision.update { it + 1 }
        }

    private fun Visit_history.toEntry(): VisitEntry =
        VisitEntry(
            key = key,
            kind = if (kind == KIND_SEARCH) VisitKind.SEARCH else VisitKind.BOOK,
            bookId = bookId,
            searchQuery = searchQuery,
            title = title,
            visitedAt = visitedAt,
            visitCount = visitCount,
            tocEntryId = tocEntryId,
            lineId = lineId,
            searchScope =
                when {
                    searchTocId != null && searchBookId != null -> SearchScope.Toc(bookId = searchBookId, tocId = searchTocId)
                    searchBookId != null -> SearchScope.Book(searchBookId)
                    // No column for an author: their id is in the key only. A search once scoped to a
                    // category (searchCategoryId) runs everywhere now
                    else -> authorIdInKey(key)?.let(SearchScope::Author) ?: SearchScope.Global
                },
            searchGlobalExtended = searchExtended,
        )

    private fun searchKey(
        query: String,
        scope: SearchScope,
        globalExtended: Boolean,
    ): String {
        val scopeKey =
            when (scope) {
                SearchScope.Global, is SearchScope.Category -> "g"
                is SearchScope.Book -> "b${scope.bookId}"
                is SearchScope.Toc -> "t${scope.tocId}"
                is SearchScope.Author -> "$AUTHOR_KEY${scope.authorId}"
            } + if (globalExtended) "x" else ""
        return "search:$scopeKey:$query"
    }

    // `search:a150:…` (or `a150x`) → 150
    private fun authorIdInKey(key: String): Long? =
        key
            .removePrefix("$KIND_SEARCH:$AUTHOR_KEY")
            .takeIf { it != key }
            ?.takeWhile(Char::isDigit)
            ?.toLongOrNull()

    private companion object {
        const val PLACES_PER_BOOK = 5L
        const val KIND_BOOK = "book"
        const val KIND_SEARCH = "search"
        const val AUTHOR_KEY = "a"
    }
}
