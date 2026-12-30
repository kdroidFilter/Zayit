package io.github.kdroidfilter.seforimapp.features.bookcontent

import androidx.lifecycle.SavedStateHandle
import androidx.paging.PagingData
import io.github.kdroidfilter.seforim.tabs.TabTitleUpdateManager
import io.github.kdroidfilter.seforimapp.core.history.HistoryStore
import io.github.kdroidfilter.seforimapp.core.history.ReadingPlace
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.BookContentStateManager
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.StateKeys
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.AltTocUseCase
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.BookContentUseCaseFactory
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.CategoryDisplaySettingsUseCase
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.CommentariesUseCase
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.ContentUseCase
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.NavigationUseCase
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.NotesUseCase
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.TocUseCase
import io.github.kdroidfilter.seforimapp.features.search.SearchHomeViewModel
import io.github.kdroidfilter.seforimapp.framework.desktop.DesktopManager
import io.github.kdroidfilter.seforimapp.framework.session.TabPersistedStateStore
import io.github.kdroidfilter.seforimapp.framework.session.TabThumbnailStore
import io.github.kdroidfilter.seforimapp.testAppSettings
import io.github.kdroidfilter.seforimlibrary.core.models.AltTocEntry
import io.github.kdroidfilter.seforimlibrary.dao.repository.SeforimRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Tests that postSelectLine correctly syncs alt-TOC and reapplies commentaries
 * when different event types trigger line selection.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class PostSelectLineTest {
    private val testTabId = "test-tab"
    private val testBook = TestFactories.createBook(id = 1L)
    private val testLine = TestFactories.createLine(id = 10L, bookId = 1L)

    private val testDispatcher = UnconfinedTestDispatcher()

    private lateinit var persistedStore: TabPersistedStateStore
    private lateinit var repository: SeforimRepository
    private lateinit var useCaseFactory: BookContentUseCaseFactory
    private lateinit var titleUpdateManager: TabTitleUpdateManager
    private lateinit var desktopManager: DesktopManager

    // Mocked use cases
    private lateinit var contentUseCase: ContentUseCase
    private lateinit var commentariesUseCase: CommentariesUseCase
    private lateinit var altTocUseCase: AltTocUseCase
    private lateinit var tocUseCase: TocUseCase
    private lateinit var navigationUseCase: NavigationUseCase
    private lateinit var notesUseCase: NotesUseCase
    private lateinit var categoryDisplaySettingsUseCase: CategoryDisplaySettingsUseCase

    private val historyStore = mockk<HistoryStore>(relaxed = true)

    // Captured from factory calls so we can manipulate VM-internal state
    private var capturedStateManager: BookContentStateManager? = null

    @BeforeTest
    fun setup() {
        Dispatchers.setMain(testDispatcher)

        persistedStore = TabPersistedStateStore()
        repository = mockk(relaxed = true)
        titleUpdateManager = TabTitleUpdateManager()
        desktopManager =
            DesktopManager(
                tabPersistedStateStore = persistedStore,
                thumbnails =
                    TabThumbnailStore(
                        kotlin.io.path
                            .createTempDirectory()
                            .toFile(),
                    ),
                titleUpdateManager = titleUpdateManager,
                searchHomeViewModelFactory = {
                    SearchHomeViewModel(TabPersistedStateStore(), mockk(relaxed = true), mockk(relaxed = true), testAppSettings())
                },
                defaultDesktopName = "D1",
            )

        // Create mocked use cases
        contentUseCase = mockk(relaxed = true)
        commentariesUseCase = mockk(relaxed = true)
        altTocUseCase = mockk(relaxed = true)
        tocUseCase = mockk(relaxed = true)
        navigationUseCase = mockk(relaxed = true)
        notesUseCase = mockk(relaxed = true)
        categoryDisplaySettingsUseCase = mockk(relaxed = true)

        // CategoryDisplaySettingsUseCase.categoryChanges must return a flow
        every { categoryDisplaySettingsUseCase.categoryChanges } returns MutableSharedFlow()

        // Factory returns mocked use cases; capture stateManager from the first call
        val stateManagerSlot = slot<BookContentStateManager>()
        useCaseFactory =
            mockk {
                every { createNavigationUseCase(capture(stateManagerSlot)) } answers {
                    capturedStateManager = stateManagerSlot.captured
                    navigationUseCase
                }
                every { createContentUseCase(any()) } returns contentUseCase
                every { createCommentariesUseCase(any(), any()) } returns commentariesUseCase
                every { createAltTocUseCase(any()) } returns altTocUseCase
                every { createTocUseCase(any(), any()) } returns tocUseCase
                every { createNotesUseCase(any()) } returns notesUseCase
                every { createCategoryDisplaySettingsUseCase() } returns categoryDisplaySettingsUseCase
            }

        // Stub init-block calls
        coEvery { navigationUseCase.loadRootCategories() } returns Unit

        // ContentUseCase.buildLinesPager needs to return a flow
        every { contentUseCase.buildLinesPager(any(), any()) } returns flowOf(PagingData.empty())
    }

    @AfterTest
    fun tearDown() {
        Dispatchers.resetMain()
    }

    private fun createViewModel(): BookContentViewModel {
        val savedStateHandle =
            SavedStateHandle(
                mapOf(StateKeys.TAB_ID to testTabId),
            )
        return BookContentViewModel(
            savedStateHandle = savedStateHandle,
            persistedStore = persistedStore,
            repository = repository,
            useCaseFactory = useCaseFactory,
            titleUpdateManager = titleUpdateManager,
            desktopManager = desktopManager,
            historyStore = historyStore,
            sessionManager = mockk { every { isRestoringSession } returns MutableStateFlow(false) },
            appSettings = testAppSettings(),
        )
    }

    /**
     * Creates a ViewModel with a book pre-selected in state so that
     * loadAndSelectLine does not early-return.
     */
    private fun createViewModelWithBook(): BookContentViewModel {
        val vm = createViewModel()
        // Set the book on the VM's internal stateManager (captured via factory)
        capturedStateManager!!.updateNavigation { copy(selectedBook = testBook) }
        return vm
    }

    // --- LineSelected ---

    @Test
    fun `LineSelected syncs alt-TOC`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.selectLine(any(), any()) } returns Unit

            vm.onEvent(BookContentEvent.LineSelected(testLine))
            testScheduler.advanceUntilIdle()

            coVerify { altTocUseCase.selectAltEntryForLine(testLine.id) }
        }

    @Test
    fun `LineSelected reapplies commentaries for single line`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.selectLine(any(), any()) } returns Unit

            vm.onEvent(BookContentEvent.LineSelected(testLine))
            testScheduler.advanceUntilIdle()

            coVerify { commentariesUseCase.reapplySelectedCommentators(any()) }
            coVerify { commentariesUseCase.reapplySelectedLinkSources(any()) }
        }

    @Test
    fun `LineSelected reapplies commentaries for multi-selection`() =
        runTest {
            val line1 = TestFactories.createLine(id = 10L, bookId = 1L)
            val line2 = TestFactories.createLine(id = 11L, bookId = 1L)

            val vm = createViewModelWithBook()

            // Pre-populate state with multi-selection on the VM's internal stateManager
            capturedStateManager!!.updateContent {
                copy(
                    selectedLines = setOf(line1, line2),
                    primarySelectedLineId = line1.id,
                )
            }

            coEvery { contentUseCase.selectLine(any(), any()) } returns Unit

            vm.onEvent(BookContentEvent.LineSelected(line1))
            testScheduler.advanceUntilIdle()

            coVerify {
                commentariesUseCase.reapplySelectedCommentatorsForLines(any(), any(), any())
            }
            coVerify {
                commentariesUseCase.reapplySelectedLinkSourcesForLines(any(), any(), any())
            }
        }

    // --- LoadAndSelectLine ---

    @Test
    fun `LoadAndSelectLine syncs alt-TOC`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.loadAndSelectLine(testLine.id, scroll = true) } returns testLine

            vm.onEvent(BookContentEvent.LoadAndSelectLine(testLine.id))
            testScheduler.advanceUntilIdle()

            coVerify { altTocUseCase.selectAltEntryForLine(testLine.id) }
        }

    @Test
    fun `LoadAndSelectLine reapplies commentaries`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.loadAndSelectLine(testLine.id, scroll = true) } returns testLine

            vm.onEvent(BookContentEvent.LoadAndSelectLine(testLine.id))
            testScheduler.advanceUntilIdle()

            coVerify { commentariesUseCase.reapplySelectedCommentators(any()) }
            coVerify { commentariesUseCase.reapplySelectedLinkSources(any()) }
        }

    // --- NavigateToPreviousLine ---

    @Test
    fun `NavigateToPreviousLine syncs alt-TOC`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.navigateToPreviousLine() } returns testLine

            vm.onEvent(BookContentEvent.NavigateToPreviousLine)
            testScheduler.advanceUntilIdle()

            coVerify { altTocUseCase.selectAltEntryForLine(testLine.id) }
        }

    @Test
    fun `NavigateToPreviousLine reapplies commentaries`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.navigateToPreviousLine() } returns testLine

            vm.onEvent(BookContentEvent.NavigateToPreviousLine)
            testScheduler.advanceUntilIdle()

            coVerify { commentariesUseCase.reapplySelectedCommentators(any()) }
            coVerify { commentariesUseCase.reapplySelectedLinkSources(any()) }
        }

    @Test
    fun `NavigateToPreviousLine does nothing when no previous line`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.navigateToPreviousLine() } returns null

            vm.onEvent(BookContentEvent.NavigateToPreviousLine)
            testScheduler.advanceUntilIdle()

            coVerify(exactly = 0) { altTocUseCase.selectAltEntryForLine(any()) }
            coVerify(exactly = 0) { commentariesUseCase.reapplySelectedCommentators(any()) }
        }

    // --- NavigateToNextLine ---

    @Test
    fun `NavigateToNextLine syncs alt-TOC`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.navigateToNextLine() } returns testLine

            vm.onEvent(BookContentEvent.NavigateToNextLine)
            testScheduler.advanceUntilIdle()

            coVerify { altTocUseCase.selectAltEntryForLine(testLine.id) }
        }

    @Test
    fun `NavigateToNextLine reapplies commentaries`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.navigateToNextLine() } returns testLine

            vm.onEvent(BookContentEvent.NavigateToNextLine)
            testScheduler.advanceUntilIdle()

            coVerify { commentariesUseCase.reapplySelectedCommentators(any()) }
            coVerify { commentariesUseCase.reapplySelectedLinkSources(any()) }
        }

    @Test
    fun `NavigateToNextLine does nothing when no next line`() =
        runTest {
            val vm = createViewModelWithBook()
            coEvery { contentUseCase.navigateToNextLine() } returns null

            vm.onEvent(BookContentEvent.NavigateToNextLine)
            testScheduler.advanceUntilIdle()

            coVerify(exactly = 0) { altTocUseCase.selectAltEntryForLine(any()) }
            coVerify(exactly = 0) { commentariesUseCase.reapplySelectedCommentators(any()) }
        }

    // --- AltTocEntrySelected ---

    @Test
    fun `AltTocEntrySelected does not re-sync alt-TOC`() =
        runTest {
            val entry = AltTocEntry(id = 5L, structureId = 1L, level = 0, lineId = testLine.id)
            val vm = createViewModelWithBook()
            coEvery { altTocUseCase.selectAltEntry(entry) } returns testLine.id
            coEvery { contentUseCase.loadAndSelectLine(testLine.id, scroll = true) } returns testLine

            vm.onEvent(BookContentEvent.AltTocEntrySelected(entry))
            testScheduler.advanceUntilIdle()

            // selectAltEntry is called (to resolve the entry)
            coVerify { altTocUseCase.selectAltEntry(entry) }
            // selectAltEntryForLine must NOT be called (syncAltToc = false)
            coVerify(exactly = 0) { altTocUseCase.selectAltEntryForLine(any()) }
        }

    @Test
    fun `AltTocEntrySelected still reapplies commentaries`() =
        runTest {
            val entry = AltTocEntry(id = 5L, structureId = 1L, level = 0, lineId = testLine.id)
            val vm = createViewModelWithBook()
            coEvery { altTocUseCase.selectAltEntry(entry) } returns testLine.id
            coEvery { contentUseCase.loadAndSelectLine(testLine.id, scroll = true) } returns testLine

            vm.onEvent(BookContentEvent.AltTocEntrySelected(entry))
            testScheduler.advanceUntilIdle()

            coVerify { commentariesUseCase.reapplySelectedCommentators(any()) }
            coVerify { commentariesUseCase.reapplySelectedLinkSources(any()) }
        }

    // --- Resume reading ---

    @Test
    fun `a book opened at its start offers its last places, but for that same section`() =
        runTest {
            fun place(
                section: Long,
                line: Long,
            ) = ReadingPlace(testBook.id, section, testBook.title, "פרק $section", line, readAt = line)
            coEvery { historyStore.places(testBook.id) } returns listOf(place(3, 30), place(1, 10))
            coEvery { repository.getBookCore(testBook.id) } returns testBook
            coEvery { repository.getBookRootToc(testBook.id) } returns emptyList()
            coEvery { repository.getLineByIndex(testBook.id, 0) } returns testLine
            coEvery { repository.getTocEntryIdForLine(testLine.id) } returns 1L
            coEvery { navigationUseCase.selectBook(any(), any()) } answers {
                capturedStateManager!!.updateNavigation { copy(selectedBook = testBook) }
            }
            val vm = createViewModel()

            vm.onEvent(BookContentEvent.OpenBookById(testBook.id))
            testScheduler.advanceUntilIdle()
            assertEquals(
                listOf(30L),
                capturedStateManager!!
                    .state.value.content.resumePlaces
                    .map { it.lineId },
            )

            vm.onEvent(BookContentEvent.ResumeReading(30L))
            testScheduler.advanceUntilIdle()
            assertEquals(
                emptyList(),
                capturedStateManager!!
                    .state.value.content.resumePlaces,
            )
            coVerify { contentUseCase.loadAndSelectLine(30L, scroll = true) }
        }
}
