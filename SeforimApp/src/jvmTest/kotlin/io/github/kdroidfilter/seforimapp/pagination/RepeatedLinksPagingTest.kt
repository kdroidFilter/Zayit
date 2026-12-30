package io.github.kdroidfilter.seforimapp.pagination

import androidx.paging.PagingSource
import app.cash.sqldelight.driver.jdbc.sqlite.JdbcSqliteDriver
import io.github.kdroidfilter.seforimlibrary.core.models.Book
import io.github.kdroidfilter.seforimlibrary.core.models.Category
import io.github.kdroidfilter.seforimlibrary.core.models.ConnectionType
import io.github.kdroidfilter.seforimlibrary.core.models.Line
import io.github.kdroidfilter.seforimlibrary.core.models.Link
import io.github.kdroidfilter.seforimlibrary.core.models.TocEntry
import io.github.kdroidfilter.seforimlibrary.dao.repository.CommentaryWithText
import io.github.kdroidfilter.seforimlibrary.dao.repository.SeforimRepository
import kotlinx.coroutines.runBlocking
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/** A comment on several lines shows once when those lines are shown together (a selection, or a heading's section). */
class RepeatedLinksPagingTest {
    private lateinit var driver: JdbcSqliteDriver
    private lateinit var repository: SeforimRepository

    private var heading = 0L
    private var lines = emptyList<Long>()

    @BeforeTest
    fun setup() =
        runBlocking {
            driver = JdbcSqliteDriver(JdbcSqliteDriver.IN_MEMORY)
            repository = SeforimRepository(":memory:", driver)
            val source = repository.insertSource("Test")
            val category = repository.insertCategory(Category(parentId = null, title = "C", level = 0, order = 1))

            suspend fun book(
                title: String,
                order: Float,
                texts: List<String>,
            ): Pair<Long, List<Long>> {
                val id = repository.insertBook(Book(categoryId = category, sourceId = source, title = title, order = order))
                return id to texts.mapIndexed { index, text -> repository.insertLine(Line(bookId = id, lineIndex = index, content = text)) }
            }

            val (baseId, baseLines) = book("Berakhot", 1f, listOf("<h2>Daf</h2>", "1", "2", "3"))
            heading = baseLines.first()
            lines = baseLines.drop(1)
            val toc = repository.insertTocEntry(TocEntry(bookId = baseId, text = "Daf", level = 1, lineId = heading))
            repository.bulkUpsertLineToc(baseLines.map { it to toc })

            for ((order, type) in listOf(ConnectionType.COMMENTARY, ConnectionType.TARGUM).withIndex()) {
                val (targetId, targets) = book(type.name, 2f + order, listOf("on all three", "on the second"))
                val links = lines.map { it to 0 } + (lines[1] to 1)
                for ((line, target) in links) {
                    repository.insertLink(
                        Link(
                            sourceBookId = baseId,
                            targetBookId = targetId,
                            sourceLineId = line,
                            targetLineId = targets[target],
                            targetLineIndex = target,
                            connectionType = type,
                        ),
                    )
                }
            }
        }

    @AfterTest
    fun tearDown() = driver.close()

    private fun texts(
        source: PagingSource<Int, CommentaryWithText>,
        pageSize: Int = 10,
    ): List<String> =
        generateSequence(0) { it + 1 }
            .map { page ->
                val params = PagingSource.LoadParams.Refresh(key = page, loadSize = pageSize, placeholdersEnabled = false)
                runBlocking { source.load(params) } as PagingSource.LoadResult.Page
            }.takeWhile { it.data.isNotEmpty() }
            .flatMap { page -> page.data.map { it.targetText } }
            .toList()

    @Test
    fun `selected lines show a shared comment once, across pages too`() {
        assertEquals(listOf("on all three", "on the second"), texts(MultiLineCommentsPagingSource(repository, lines)))
        assertEquals(listOf("on all three", "on the second"), texts(MultiLineCommentsPagingSource(repository, lines), pageSize = 1))
    }

    @Test
    fun `a heading shows its section's shared comments and links once`() {
        assertEquals(listOf("on all three", "on the second"), texts(CommentsForLineOrTocPagingSource(repository, heading)))
        assertEquals(listOf("on all three", "on the second"), texts(LineTargumPagingSource(repository, heading)))
    }

    @Test
    fun `each line alone still shows the comment they share`() {
        for (line in lines) {
            assertEquals("on all three", texts(CommentsForLineOrTocPagingSource(repository, line)).first())
        }
    }
}
