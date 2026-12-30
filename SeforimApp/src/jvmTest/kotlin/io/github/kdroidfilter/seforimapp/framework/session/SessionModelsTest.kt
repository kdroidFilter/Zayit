package io.github.kdroidfilter.seforimapp.framework.session

import io.github.kdroidfilter.seforim.tabs.SearchScope
import io.github.kdroidfilter.seforim.tabs.TabType
import io.github.kdroidfilter.seforim.tabs.TabsDestination
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.SplitDefaults
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.Serializable
import kotlinx.serialization.decodeFromByteArray
import kotlinx.serialization.encodeToByteArray
import kotlinx.serialization.protobuf.ProtoBuf
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class SessionModelsTest {
    @Test
    fun `SavedSessionV2 has correct default values`() {
        val session = SavedSessionV2()

        assertEquals(2, session.version)
        assertTrue(session.tabs.isEmpty())
        assertEquals(0, session.selectedIndex)
        assertTrue(session.tabStates.isEmpty())
    }

    @Test
    fun `TabPersistedState has correct default values`() {
        val state = TabPersistedState()

        assertEquals(BookContentPersistedState(), state.bookContent)
        assertNull(state.search)
    }

    @Test
    fun `BookContentPersistedState has correct navigation defaults`() {
        val state = BookContentPersistedState()

        assertEquals(-1L, state.selectedBookId)
        assertEquals(-1L, state.selectedCategoryId)
        assertTrue(state.expandedCategoryIds.isEmpty())
        assertEquals("", state.navigationSearchText)
        assertTrue(state.isBookTreeVisible)
        assertEquals(0, state.bookTreeScrollIndex)
        assertEquals(0, state.bookTreeScrollOffset)
    }

    @Test
    fun `BookContentPersistedState has correct TOC defaults`() {
        val state = BookContentPersistedState()

        assertFalse(state.isTocVisible)
        assertTrue(state.expandedTocEntryIds.isEmpty())
        assertEquals(-1L, state.selectedTocEntryId)
        assertEquals(0, state.tocScrollIndex)
        assertEquals(0, state.tocScrollOffset)
    }

    @Test
    fun `BookContentPersistedState has correct content defaults`() {
        val state = BookContentPersistedState()

        assertTrue(state.selectedLineIds.isEmpty())
        assertEquals(-1L, state.primarySelectedLineId)
        assertFalse(state.isTocEntrySelection)
        assertFalse(state.showCommentaries)
        assertFalse(state.showTargum)
        assertFalse(state.showSources)
        assertEquals(0, state.paragraphScrollPosition)
        assertEquals(0, state.chapterScrollPosition)
        assertEquals(0, state.selectedChapter)
    }

    @Test
    fun `BookContentPersistedState has correct layout defaults`() {
        val state = BookContentPersistedState()

        assertEquals(SplitDefaults.MAIN, state.mainSplitPosition)
        assertEquals(SplitDefaults.TOC, state.tocSplitPosition)
        assertEquals(SplitDefaults.CONTENT, state.contentSplitPosition)
        assertEquals(0.8f, state.targumSplitPosition)
    }

    @Test
    fun `BookContentPersistedState has correct commentaries defaults`() {
        val state = BookContentPersistedState()

        assertEquals(0, state.commentariesSelectedTab)
        assertTrue(state.commentariesColumnScrollIndexByCommentator.isEmpty())
        assertTrue(state.selectedCommentatorsByLine.isEmpty())
        assertTrue(state.selectedCommentatorsByBook.isEmpty())
    }

    @Test
    fun `SearchPersistedState has correct default values`() {
        val state = SearchPersistedState()

        assertEquals("", state.query)
        assertFalse(state.globalExtended)
        assertEquals("global", state.datasetScope)
        assertEquals(0L, state.filterCategoryId)
        assertEquals(0L, state.filterBookId)
        assertEquals(0L, state.filterTocId)
        assertEquals(0, state.scrollIndex)
        assertEquals(0, state.scrollOffset)
        assertEquals(-1L, state.anchorId)
        assertNull(state.snapshot)
        assertTrue(state.breadcrumbs.isEmpty())
    }

    @Test
    fun `BookContentPersistedState copy works correctly`() {
        val original = BookContentPersistedState(selectedBookId = 100L)
        val modified = original.copy(primarySelectedLineId = 200L)

        assertEquals(100L, modified.selectedBookId)
        assertEquals(200L, modified.primarySelectedLineId)
    }

    @Test
    fun `SearchPersistedState copy works correctly`() {
        val original = SearchPersistedState(query = "test")
        val modified = original.copy(globalExtended = true)

        assertEquals("test", modified.query)
        assertTrue(modified.globalExtended)
    }

    @Test
    fun `SavedSessionV2 can store tab states`() {
        val tabState =
            TabPersistedState(
                bookContent = BookContentPersistedState(selectedBookId = 42L),
            )
        val session =
            SavedSessionV2(
                tabStates = mapOf("tab1" to tabState),
            )

        assertEquals(1, session.tabStates.size)
        assertEquals(42L, session.tabStates["tab1"]?.bookContent?.selectedBookId)
    }

    /** [SerializableTabTitle] as saved before tabs could be pinned. */
    @Serializable
    private data class LegacyTabTitle(
        val title: String,
        val tabType: TabType,
    )

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `a tab title saved before pinning reads back unpinned, and a pin round-trips`() {
        val legacy = ProtoBuf.encodeToByteArray(LegacyTabTitle("Book", TabType.BOOK))
        assertEquals(SerializableTabTitle("Book", TabType.BOOK), ProtoBuf.decodeFromByteArray<SerializableTabTitle>(legacy))

        val pinned = SerializableTabTitle("Book", TabType.BOOK, pinned = true)
        assertTrue(ProtoBuf.decodeFromByteArray<SerializableTabTitle>(ProtoBuf.encodeToByteArray(pinned)).pinned)
    }

    @Test
    fun `a search saved scoped to a category runs everywhere`() {
        val saved = SearchPersistedState(datasetScope = "category", filterCategoryId = 7L, fetchCategoryId = 7L)
        assertEquals(SearchScope.Global, saved.scope)
        val again = saved.withScope(saved.scope)
        assertEquals(0L, again.filterCategoryId)
        assertEquals(0L, again.fetchCategoryId)
        assertEquals("global", again.datasetScope)
        assertEquals(SearchScope.Global, SearchPersistedState().withScope(SearchScope.Category(7L)).scope)
    }

    @Test
    fun `a search scoped to an author keeps it, and a book scope drops it`() {
        val author = SearchPersistedState().withScope(SearchScope.Author(150L))
        assertEquals(SearchScope.Author(150L), ProtoBuf.decodeFromByteArray<SearchPersistedState>(ProtoBuf.encodeToByteArray(author)).scope)
        assertEquals(SearchScope.Book(3L), author.withScope(SearchScope.Book(3L)).scope)
        assertEquals(SearchScope.Global, author.withScope(SearchScope.Global).scope)
    }

    /** [WindowSnapshot] as the versions before the panes were saved wrote it. */
    @Serializable
    private data class WindowSnapshotWithoutPanes(
        val destinations: List<TabsDestination> = emptyList(),
        val selectedIndex: Int = 0,
        val titles: Map<String, SerializableTabTitle> = emptyMap(),
        val geometry: SavedGeometry? = null,
    )

    @OptIn(ExperimentalSerializationApi::class)
    @Test
    fun `a window saved without its panes still opens, and one saved with them comes back whole`() {
        val old = WindowSnapshotWithoutPanes(selectedIndex = 2, geometry = SavedGeometry(x = 5))
        val read = ProtoBuf.decodeFromByteArray<WindowSnapshot>(ProtoBuf.encodeToByteArray(old))
        assertEquals(2, read.selectedIndex)
        assertEquals(5, read.geometry?.x)
        assertNull(read.panes)

        val comments = SavedPane("Left", order = 1, extent = 410f)
        val sources = SavedPane("Bottom")
        val panes = SavedPanes(lines = SavedDock(mapOf("comments" to comments, "sources" to sources), mapOf("Bottom" to 240f)))
        val window = WindowSnapshot(panes = panes)
        assertEquals(window, ProtoBuf.decodeFromByteArray<WindowSnapshot>(ProtoBuf.encodeToByteArray(window)))
    }
}
