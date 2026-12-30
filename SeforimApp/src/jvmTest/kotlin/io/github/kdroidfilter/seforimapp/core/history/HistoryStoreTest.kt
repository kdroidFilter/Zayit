package io.github.kdroidfilter.seforimapp.core.history

import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.kdroidfilter.seforim.tabs.SearchScope
import io.github.kdroidfilter.seforimapp.db.UserSettingsDb
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class HistoryStoreTest {
    @Test
    fun `a search scoped to an author reopens in their books`() =
        runBlocking {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also(UserSettingsDb.Schema::create)
            val store = HistoryStore(UserSettingsDb(driver))
            store.recordSearchVisit("גט", SearchScope.Author(150L), globalExtended = false, scopeLabel = "רשב\"א", timestamp = 2)
            store.recordSearchVisit("גט", SearchScope.Author(150L), globalExtended = true, scopeLabel = "רשב\"א", timestamp = 1)
            store.recordSearchVisit("גט", SearchScope.Global, globalExtended = false, scopeLabel = null, timestamp = 0)
            assertEquals(
                listOf(SearchScope.Author(150L), SearchScope.Author(150L), SearchScope.Global),
                store.query("", limit = 10).map { it.searchScope },
            )
        }

    @Test
    fun `a book keeps its latest places, a section once, and the history's clearing takes them too`() =
        runBlocking {
            val driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY).also(UserSettingsDb.Schema::create)
            val store = HistoryStore(UserSettingsDb(driver))

            fun place(
                book: Long,
                section: Long,
                line: Long,
                at: Long,
            ) = ReadingPlace(book, section, "ספר $book", "פרק $section", line, at)
            for (section in 1L..7L) store.recordPlace(place(1, section, line = section * 10, at = section))
            store.recordPlace(place(1, 4, line = 45, at = 8))
            // The tab came back where it was
            store.recordPlace(place(1, 4, line = 45, at = 99))
            store.recordPlace(place(2, 1, line = 500, at = 9))
            assertEquals(listOf(4L, 7L, 6L, 5L, 3L), store.places(1).map { it.tocEntryId })
            assertEquals(listOf(500L, 45L), store.latestPlaces(10).map { it.lineId })
            store.clearAll()
            assertEquals(emptyList(), store.latestPlaces(10))
        }
}
