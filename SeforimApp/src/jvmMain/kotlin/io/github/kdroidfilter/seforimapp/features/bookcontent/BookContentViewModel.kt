package io.github.kdroidfilter.seforimapp.features.bookcontent

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.paging.PagingData
import androidx.paging.cachedIn
import dev.zacsweers.metro.Assisted
import dev.zacsweers.metro.AssistedFactory
import dev.zacsweers.metro.AssistedInject
import dev.zacsweers.metro.ContributesIntoMap
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactory
import dev.zacsweers.metrox.viewmodel.ViewModelAssistedFactoryKey
import io.github.kdroidfilter.seforim.tabs.*
import io.github.kdroidfilter.seforimapp.core.coroutines.runSuspendCatching
import io.github.kdroidfilter.seforimapp.core.history.HistoryStore
import io.github.kdroidfilter.seforimapp.core.history.ReadingPlace
import io.github.kdroidfilter.seforimapp.core.presentation.tabs.pinnedTabLabel
import io.github.kdroidfilter.seforimapp.core.presentation.text.DiacriticsMode
import io.github.kdroidfilter.seforimapp.core.settings.AppSettings
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.BookContentState
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.BookContentStateManager
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.MarkedRange
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.NavigationState
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.Providers
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.StateKeys
import io.github.kdroidfilter.seforimapp.features.bookcontent.state.needsLineSelectionFor
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.BookContentUseCaseFactory
import io.github.kdroidfilter.seforimapp.features.bookcontent.usecases.altTocIdOfSearchMatch
import io.github.kdroidfilter.seforimapp.features.search.domain.BookDetailsLoader
import io.github.kdroidfilter.seforimapp.features.search.domain.SearchEntity
import io.github.kdroidfilter.seforimapp.framework.desktop.DesktopManager
import io.github.kdroidfilter.seforimapp.framework.di.AppScope
import io.github.kdroidfilter.seforimapp.framework.session.SessionManager
import io.github.kdroidfilter.seforimapp.framework.session.TabPersistedStateStore
import io.github.kdroidfilter.seforimapp.logger.debugln
import io.github.kdroidfilter.seforimlibrary.core.models.Book
import io.github.kdroidfilter.seforimlibrary.core.models.Line
import io.github.kdroidfilter.seforimlibrary.dao.repository.SeforimRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import org.jetbrains.compose.splitpane.ExperimentalSplitPaneApi
import java.util.UUID

/** Simplified ViewModel for the book content screen */
@OptIn(ExperimentalSplitPaneApi::class)
@AssistedInject
class BookContentViewModel(
    @Assisted savedStateHandle: SavedStateHandle,
    private val persistedStore: TabPersistedStateStore,
    private val repository: SeforimRepository,
    private val useCaseFactory: BookContentUseCaseFactory,
    private val titleUpdateManager: TabTitleUpdateManager,
    private val desktopManager: DesktopManager,
    private val historyStore: HistoryStore,
    sessionManager: SessionManager,
    private val appSettings: AppSettings,
) : ViewModel() {
    @AssistedFactory
    @ViewModelAssistedFactoryKey(BookContentViewModel::class)
    @ContributesIntoMap(AppScope::class)
    fun interface Factory : ViewModelAssistedFactory {
        override fun create(extras: CreationExtras): BookContentViewModel = create(extras.createSavedStateHandle())

        fun create(
            @Assisted savedStateHandle: SavedStateHandle,
        ): BookContentViewModel
    }

    internal val tabId: String = savedStateHandle.get<String>(StateKeys.TAB_ID) ?: ""

    // True when this ViewModel was created by the boot session restore: its book was already
    // recorded when originally opened, so the first load must not re-enter the history.
    private val createdDuringSessionRestore = sessionManager.isRestoringSession.value

    // Pre-set loading before uiState is initialized to avoid a single-frame Home flash.
    private val hasBookToLoad: Boolean =
        savedStateHandle
            .get<Long>(StateKeys.BOOK_ID)
            ?.let { it > 0 } == true ||
            persistedStore
                .get(tabId)
                ?.bookContent
                ?.selectedBookId
                ?.let { it > 0 } == true

    // Centralized State Manager
    private val stateManager =
        BookContentStateManager(tabId, persistedStore).also { manager ->
            if (hasBookToLoad) manager.setLoading(true)
        }

    // UseCases - created via factory
    private val navigationUseCase = useCaseFactory.createNavigationUseCase(stateManager)
    private val contentUseCase = useCaseFactory.createContentUseCase(stateManager)
    private val tocUseCase = useCaseFactory.createTocUseCase(stateManager, viewModelScope)
    private val notesUseCase = useCaseFactory.createNotesUseCase(stateManager)
    private val altTocUseCase = useCaseFactory.createAltTocUseCase(stateManager)
    private val commentariesUseCase = useCaseFactory.createCommentariesUseCase(stateManager, viewModelScope)
    private val categoryDisplaySettingsUseCase = useCaseFactory.createCategoryDisplaySettingsUseCase()

    // Paging for lines
    private val _linesPagingData = MutableStateFlow<Flow<PagingData<Line>>?>(null)

    @OptIn(ExperimentalCoroutinesApi::class)
    val linesPagingData: Flow<PagingData<Line>> =
        _linesPagingData
            .filterNotNull()
            .flatMapLatest { it }
            .cachedIn(viewModelScope)

    private val _diacritics = MutableStateFlow(DiacriticsMode.All)
    val diacritics: StateFlow<DiacriticsMode> = _diacritics.asStateFlow()
    private var currentRootCategoryId: Long? = null

    // Per-line `charCount` vector for the current book, ordered by lineIndex. Feeds the
    // visual-line model of the content-aware scrollbar: each scroll frame turns this
    // vector into `ceil(charCount / capacity) * capacity` at the measured capacity, so
    // a short verse still contributes one visual line to the thumb metrics. Null while
    // the async load is in flight; reset to null on book change.
    private val _bookCharCounts = MutableStateFlow<IntArray?>(null)
    val bookCharCounts: StateFlow<IntArray?> = _bookCharCounts.asStateFlow()

    // État UI unifié (state is already UI-ready; just inject providers and compute per-line selections)
    val uiState: StateFlow<BookContentState> =
        stateManager.state
            .map { state ->
                val lineId = state.content.primarySelectedLineId
                val bookId = state.navigation.selectedBook?.id
                // Prefer per-line selection; if empty, fall back to sticky per-book selection
                val selectedCommentators: Set<Long> =
                    when {
                        lineId != null -> {
                            val perLine = state.content.selectedCommentatorsByLine[lineId].orEmpty()
                            perLine.ifEmpty { state.content.selectedCommentatorsByBook[bookId].orEmpty() }
                        }
                        else -> state.content.selectedCommentatorsByBook[bookId].orEmpty()
                    }
                val selectedLinks: Set<Long> =
                    when {
                        lineId != null -> {
                            val perLine = state.content.selectedLinkSourcesByLine[lineId].orEmpty()
                            perLine.ifEmpty { state.content.selectedLinkSourcesByBook[bookId].orEmpty() }
                        }
                        else -> state.content.selectedLinkSourcesByBook[bookId].orEmpty()
                    }
                state.copy(
                    providers =
                        Providers(
                            linesPagingData = linesPagingData,
                            buildCommentariesPagerFor = commentariesUseCase::buildCommentariesPager,
                            getAvailableCommentatorsForLine = commentariesUseCase::getAvailableCommentators,
                            getCommentatorGroupsForLine = commentariesUseCase::getCommentatorGroups,
                            loadLineConnections = commentariesUseCase::loadLineConnections,
                            prefetchCommentaries = commentariesUseCase::prefetchCommentaries,
                            buildLinksPagerFor = commentariesUseCase::buildLinksPager,
                            getAvailableLinksForLine = commentariesUseCase::getAvailableLinks,
                            // Multi-line providers
                            buildCommentariesPagerForLines = commentariesUseCase::buildCommentariesPagerForLines,
                            getCommentatorGroupsForLines = commentariesUseCase::getCommentatorGroupsForLines,
                            buildLinksPagerForLines = commentariesUseCase::buildLinksPagerForLines,
                            getAvailableLinksForLines = commentariesUseCase::getAvailableLinksForLines,
                            getCommentaryCharCountsForLine = commentariesUseCase::getCommentaryCharCountsForLine,
                            getCommentaryCharCountsForLines = commentariesUseCase::getCommentaryCharCountsForLines,
                            getLinkCharCountsForLine = commentariesUseCase::getLinkCharCountsForLine,
                            getLinkCharCountsForLines = commentariesUseCase::getLinkCharCountsForLines,
                            loadTocChildren = tocUseCase::tocChildren,
                            loadRootToc = tocUseCase::rootToc,
                        ),
                    content =
                        state.content.copy(
                            selectedCommentatorIds = selectedCommentators,
                            selectedTargumSourceIds = selectedLinks,
                        ),
                )
            }.stateIn(
                viewModelScope,
                SharingStarted.WhileSubscribed(5000),
                run {
                    val s = stateManager.state.value
                    val lineId = s.content.primarySelectedLineId
                    val bookId = s.navigation.selectedBook?.id
                    val selectedCommentators: Set<Long> =
                        when {
                            lineId != null -> {
                                val perLine = s.content.selectedCommentatorsByLine[lineId].orEmpty()
                                perLine.ifEmpty { s.content.selectedCommentatorsByBook[bookId].orEmpty() }
                            }
                            else -> s.content.selectedCommentatorsByBook[bookId].orEmpty()
                        }
                    val selectedLinks: Set<Long> =
                        when {
                            lineId != null -> {
                                val perLine = s.content.selectedLinkSourcesByLine[lineId].orEmpty()
                                perLine.ifEmpty { s.content.selectedLinkSourcesByBook[bookId].orEmpty() }
                            }
                            else -> s.content.selectedLinkSourcesByBook[bookId].orEmpty()
                        }
                    s.copy(
                        providers =
                            Providers(
                                linesPagingData = linesPagingData,
                                buildCommentariesPagerFor = commentariesUseCase::buildCommentariesPager,
                                getAvailableCommentatorsForLine = commentariesUseCase::getAvailableCommentators,
                                getCommentatorGroupsForLine = commentariesUseCase::getCommentatorGroups,
                                loadLineConnections = commentariesUseCase::loadLineConnections,
                                prefetchCommentaries = commentariesUseCase::prefetchCommentaries,
                                buildLinksPagerFor = commentariesUseCase::buildLinksPager,
                                getAvailableLinksForLine = commentariesUseCase::getAvailableLinks,
                                // Multi-line providers
                                buildCommentariesPagerForLines = commentariesUseCase::buildCommentariesPagerForLines,
                                getCommentatorGroupsForLines = commentariesUseCase::getCommentatorGroupsForLines,
                                buildLinksPagerForLines = commentariesUseCase::buildLinksPagerForLines,
                                getAvailableLinksForLines = commentariesUseCase::getAvailableLinksForLines,
                                getCommentaryCharCountsForLine = commentariesUseCase::getCommentaryCharCountsForLine,
                                getCommentaryCharCountsForLines = commentariesUseCase::getCommentaryCharCountsForLines,
                                getLinkCharCountsForLine = commentariesUseCase::getLinkCharCountsForLine,
                                getLinkCharCountsForLines = commentariesUseCase::getLinkCharCountsForLines,
                                loadTocChildren = tocUseCase::tocChildren,
                                loadRootToc = tocUseCase::rootToc,
                            ),
                        content =
                            s.content.copy(
                                selectedCommentatorIds = selectedCommentators,
                                selectedTargumSourceIds = selectedLinks,
                            ),
                    )
                },
            )

    private val bookDetailsLoader = BookDetailsLoader(repository)

    /** The book's details (categories, authors, main parts), for the book-details pane. */
    @OptIn(ExperimentalCoroutinesApi::class)
    val bookDetailsFlow: StateFlow<SearchEntity.BookEntity?> =
        uiState
            .map { it.navigation.selectedBook?.id }
            .distinctUntilChanged()
            .mapLatest { id -> id?.let { bookDetailsLoader.load(it) } }
            .flowOn(Dispatchers.IO)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    // The tab destination this ViewModel last opened: its init opens the one it was created for, so the tab's
    // first composition must not open it again (that rebuilt the pager and re-hid the text on every open).
    private var openedDestination: Triple<Long, Long?, Long?>? =
        savedStateHandle.get<Long>(StateKeys.BOOK_ID)?.takeIf { it > 0 }?.let { bookId ->
            Triple(
                bookId,
                savedStateHandle.get<Long>(StateKeys.LINE_ID)?.takeIf { it > 0 },
                savedStateHandle.get<Long>(StateKeys.MARK_END_LINE_ID),
            )
        }

    /** Opens the tab's destination when it changes while this ViewModel is reused. */
    fun openDestination(
        bookId: Long,
        lineId: Long?,
        endLineId: Long?,
    ) {
        if (bookId <= 0) return
        val destination = Triple(bookId, lineId?.takeIf { it > 0 }, endLineId)
        if (destination == openedDestination) return
        openedDestination = destination
        val line = destination.second
        onEvent(if (line != null) BookContentEvent.OpenBookAtLine(bookId, line, endLineId) else BookContentEvent.OpenBookById(bookId))
    }

    init {
        initialize(savedStateHandle)
        observeDiacriticsSettings()
    }

    /** ViewModel initialization */
    private fun initialize(savedStateHandle: SavedStateHandle) {
        val persistedBookState = persistedStore.get(tabId)?.bookContent
        val persistedBookId: Long? = persistedBookState?.selectedBookId?.takeIf { it > 0 }
        val argBookId: Long? = savedStateHandle.get<Long>(StateKeys.BOOK_ID)?.takeIf { it > 0 }
        val bookIdToOpen: Long? = argBookId ?: persistedBookId

        debugln {
            "[BookContentViewModel] init tabId=$tabId argBookId=$argBookId persistedBookId=$persistedBookId " +
                "selectedLineIds=${persistedBookState?.selectedLineIds} " +
                "primarySelectedLineId=${persistedBookState?.primarySelectedLineId} " +
                "isTocEntrySelection=${persistedBookState?.isTocEntrySelection} " +
                "anchorLineId=${persistedBookState?.contentAnchorLineId} " +
                "scroll=(${persistedBookState?.contentScrollIndex},${persistedBookState?.contentScrollOffset})"
        }

        viewModelScope.launch {
            // Load root categories
            navigationUseCase.loadRootCategories()

            val requestedLineId: Long? = savedStateHandle.get<Long>(StateKeys.LINE_ID)?.takeIf { it > 0 }
            debugln { "[BookContentViewModel] init tabId=$tabId requestedLineId=$requestedLineId bookIdToOpen=$bookIdToOpen" }
            if (bookIdToOpen != null) {
                // Explicit line navigation wins (e.g., search result / deep link)
                if (requestedLineId != null) {
                    loadBookById(bookIdToOpen, requestedLineId, triggerScroll = true)
                    markRange(bookIdToOpen, requestedLineId, savedStateHandle.get<Long>(StateKeys.MARK_END_LINE_ID))
                    // An aliya opened from the Shnayim Mikra widget
                    if (savedStateHandle.get<Boolean>(StateKeys.SHNAYIM_MIKRA) == true) {
                        stateManager.updateContent { copy(shnayimMikra = true) }
                    }
                    // A note opened from the notes page or widget: its pane, on its line
                    if (savedStateHandle.get<Boolean>(StateKeys.OPEN_NOTES) == true && !stateManager.state.value.notes.isVisible) {
                        notesUseCase.toggleNotes()
                    }
                } else {
                    // Restore from persisted state: build the pager around the persisted anchor/selection.
                    // This provides a stable starting window for Paging3 so scroll restoration can be exact.
                    loadBookById(bookIdToOpen, lineId = null, triggerScroll = false)
                }
            }

            // Record ONE history entry per book OPENED in this tab, with the TOC position it
            // opened at (Chrome records the navigation, not every position read afterwards).
            // The position is read 2s after the open so the breadcrumb has settled. Tabs
            // restored at boot and background compositions (hover preload, LRU rebuilds)
            // don't record.
            launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                stateManager.state
                    .map { it.navigation.selectedBook?.id }
                    .filterNotNull()
                    .distinctUntilChanged()
                    .drop(if (createdDuringSessionRestore) 1 else 0)
                    .debounce(HISTORY_RECORD_DEBOUNCE_MS)
                    .collect { openedBookId ->
                        // Only the tab actually in front records a visit
                        if (!isInFront()) return@collect

                        val state = stateManager.state.value
                        val book = state.navigation.selectedBook?.takeIf { it.id == openedBookId } ?: return@collect
                        val toc = state.toc.breadcrumbPath.lastOrNull()
                        // Some books' root TOC entry repeats the book title — avoid "X - X"
                        val tocLabel = toc?.text?.takeIf { it.isNotBlank() && it != book.title }
                        historyStore.recordBookVisit(
                            bookId = book.id,
                            title = if (tocLabel != null) "${book.title} - $tocLabel" else book.title,
                            timestamp = System.currentTimeMillis(),
                            tocEntryId = toc?.id,
                            lineId = toc?.lineId,
                        )
                    }
            }

            // Remember where the user reads in each book, once they have stayed there a while
            launch {
                @OptIn(kotlinx.coroutines.FlowPreview::class)
                stateManager.state
                    .map { state ->
                        val content = state.content
                        val lineId = content.anchorId.takeIf { it > 0 } ?: content.primarySelectedLineId
                        state.navigation.selectedBook?.id to lineId
                    }.filter { (bookId, lineId) -> bookId != null && lineId != null }
                    .distinctUntilChanged()
                    .debounce(READING_PLACE_DEBOUNCE_MS)
                    .collect { (_, lineId) -> if (lineId != null && isInFront()) runSuspendCatching { recordReadingPlace(lineId) } }
            }

            // Observe the selected book and current TOC to update the title
            var labelledBookId: Long? = null
            var pinnedLabel = ""
            stateManager.state
                .map { state ->
                    val book = state.navigation.selectedBook
                    val bookTitle = book?.title.orEmpty()
                    val tocLabel =
                        state.toc.breadcrumbPath
                            .lastOrNull()
                            ?.text
                            ?.takeIf { it.isNotBlank() }
                    val combined =
                        if (bookTitle.isNotBlank() && tocLabel != null) {
                            "$bookTitle - $tocLabel"
                        } else {
                            bookTitle
                        }
                    Triple(book?.id, bookTitle, combined)
                }.filter { (_, _, combined) -> combined.isNotEmpty() }
                .distinctUntilChanged()
                .collect { (bookId, bookTitle, combined) ->
                    // Once per book: what the tab shows when pinned.
                    if (bookId != labelledBookId) {
                        labelledBookId = bookId
                        pinnedLabel = pinnedTabLabel(bookTitle, bookId?.let { repository.getAcronymsForBook(it) }.orEmpty())
                    }
                    titleUpdateManager.updateTabTitle(tabId, combined, TabType.BOOK, pinnedLabel)
                }
        }
    }

    /** Whether this is the tab shown in its window. */
    private fun isInFront(): Boolean {
        val hostTabs = desktopManager.tabsViewModelFor(tabId)?.state?.value ?: return false
        return hostTabs.tabs
            .getOrNull(hostTabs.selectedTabIndex)
            ?.destination
            ?.tabId == tabId
    }

    /** Remembers [lineId]'s section as the place reached in the book shown. */
    private suspend fun recordReadingPlace(lineId: Long) {
        val book = stateManager.state.value.navigation.selectedBook ?: return
        // While another book loads, the line can still be the previous one's
        if (repository.getLine(lineId)?.bookId != book.id) return
        val entry = repository.getTocEntryForLine(lineId)
        // "סימן א, סעיף ב": the section and the one it is in, but for the book's own title at the root
        val parent = entry?.parentId?.let { repository.getTocEntry(it) }
        val label = listOfNotNull(parent?.text, entry?.text).filter { it.isNotBlank() && it != book.title }.joinToString(", ")
        historyStore.recordPlace(
            ReadingPlace(
                bookId = book.id,
                tocEntryId = entry?.id ?: 0L,
                bookTitle = book.title,
                label = label,
                lineId = lineId,
                readAt = System.currentTimeMillis(),
            ),
        )
        // Reading on elsewhere: the places offered at the book's start have had their time
        if (entry?.id != openedAtTocId) stateManager.updateContent(save = false) { copy(resumePlaces = emptyList()) }
    }

    // The section the book opened at when it opened at its start
    private var openedAtTocId: Long? = null

    /** Offers the places last read in [book], opened at its start, [startLineId]; none in that same first section. */
    private suspend fun offerToResume(
        book: Book,
        startLineId: Long?,
    ) {
        val start = startLineId?.let { repository.getTocEntryIdForLine(it) }
        openedAtTocId = start
        val places = historyStore.places(book.id).filter { it.label.isNotBlank() && it.tocEntryId != start }.take(RESUME_PLACES)
        if (stateManager.state.value.navigation.selectedBook
                ?.id != book.id
        ) {
            return
        }
        stateManager.updateContent(save = false) { copy(resumePlaces = places) }
    }

    private fun observeDiacriticsSettings() {
        viewModelScope.launch {
            stateManager.state
                .map { it.navigation }
                .map { nav ->
                    nav to
                        Triple(
                            nav.selectedBook?.id,
                            nav.rootCategories.size,
                            nav.categoryChildren.size,
                        )
                }.distinctUntilChanged { old, new -> old.second == new.second }
                .collectLatest { (nav, _) ->
                    refreshDiacriticsForNavigation(nav)
                }
        }

        viewModelScope.launch {
            categoryDisplaySettingsUseCase.categoryChanges.collectLatest { categoryId ->
                if (categoryId == currentRootCategoryId) {
                    val nav = stateManager.state.value.navigation
                    _diacritics.value =
                        categoryDisplaySettingsUseCase
                            .getDiacriticsForCategory(categoryId, nav)
                            .diacritics
                }
            }
        }
    }

    private suspend fun refreshDiacriticsForNavigation(nav: NavigationState) {
        val categoryId = nav.selectedBook?.categoryId
        if (categoryId == null || categoryId <= 0) {
            currentRootCategoryId = null
            _diacritics.value = DiacriticsMode.All
            return
        }

        val setting = categoryDisplaySettingsUseCase.getDiacriticsForCategory(categoryId, nav)
        currentRootCategoryId = setting.rootCategoryId
        _diacritics.value = setting.diacritics
    }

    /** Event handling */
    fun onEvent(event: BookContentEvent) {
        viewModelScope.launch {
            when (event) {
                // Navigation
                is BookContentEvent.CategorySelected ->
                    navigationUseCase.selectCategory(event.category)

                is BookContentEvent.RevealCategory ->
                    navigationUseCase.revealCategory(event.category)

                BookContentEvent.FocusText ->
                    stateManager.updateContent(save = false) { copy(focusTextRequest = focusTextRequest + 1) }

                BookContentEvent.CategoryRevealed ->
                    navigationUseCase.clearCategoryReveal()

                is BookContentEvent.BookSelected ->
                    loadBook(event.book)

                is BookContentEvent.BookSelectedInNewTab ->
                    openBookInNewTab(event.book)

                is BookContentEvent.SearchTextChanged ->
                    navigationUseCase.updateSearchText(event.text)

                is BookContentEvent.SearchInDatabase -> {
                    val newTabId =
                        java.util.UUID
                            .randomUUID()
                            .toString()
                    desktopManager.tabsViewModelFor(tabId)?.openTab(
                        TabsDestination.Search(
                            searchQuery = event.query,
                            tabId = newTabId,
                        ),
                    )
                }

                BookContentEvent.ToggleBookTree ->
                    navigationUseCase.toggleBookTree()

                is BookContentEvent.BookTreeScrolled ->
                    navigationUseCase.updateBookTreeScrollPosition(event.index, event.offset)

                BookContentEvent.ToggleBookTreeSearch ->
                    navigationUseCase.toggleSearch()

                BookContentEvent.CloseBookTreeSearch ->
                    navigationUseCase.closeSearch()

                is BookContentEvent.BookTreeSearchQueryChanged ->
                    navigationUseCase.search(event.query)

                is BookContentEvent.BookTreeSearchBookSelected ->
                    navigationUseCase.selectSearchBook(event.bookId)?.let { loadBook(it) }

                // TOC
                is BookContentEvent.TocEntryExpanded ->
                    tocUseCase.toggleTocEntry(event.entry)

                BookContentEvent.ToggleToc ->
                    tocUseCase.toggleToc()

                is BookContentEvent.TocScrolled ->
                    tocUseCase.updateTocScrollPosition(event.index, event.offset)

                BookContentEvent.ToggleTocSearch ->
                    tocUseCase.toggleSearch()

                BookContentEvent.CloseTocSearch ->
                    tocUseCase.closeSearch()

                is BookContentEvent.TocSearchQueryChanged ->
                    tocUseCase.search(event.query)

                is BookContentEvent.TocSearchEntrySelected ->
                    openTocSearchMatch(event.tocId)

                BookContentEvent.ToggleNotes ->
                    notesUseCase.toggleNotes()

                is BookContentEvent.NotesScrolled ->
                    notesUseCase.updateNotesScrollPosition(event.index, event.offset)

                is BookContentEvent.AltTocEntryExpanded ->
                    altTocUseCase.toggleAltTocEntry(event.entry)

                is BookContentEvent.AltTocScrolled ->
                    altTocUseCase.updateAltTocScrollPosition(event.index, event.offset)

                is BookContentEvent.AltTocStructureSelected -> {
                    altTocUseCase.selectStructure(event.structure)
                    tocUseCase.refreshSearch()
                }

                is BookContentEvent.AltTocEntrySelected -> {
                    val lineId = altTocUseCase.selectAltEntry(event.entry)
                    lineId?.let { loadAndSelectLine(it, syncAltToc = false) }
                }

                // Content
                is BookContentEvent.LineSelected -> {
                    selectLine(event.line, event.isModifierPressed)
                    // A click on the line outside any passage lets the passage go
                    if (!event.isModifierPressed) stateManager.updateContent { copy(selectedPassage = null) }
                }

                is BookContentEvent.PassageSelected -> {
                    val content = stateManager.state.value.content
                    if (content.needsLineSelectionFor(event.line.id)) selectLine(event.line)
                    stateManager.updateContent { copy(selectedPassage = event.passage) }
                }

                is BookContentEvent.ResumeReading -> {
                    stateManager.updateContent(save = false) { copy(resumePlaces = emptyList()) }
                    loadAndSelectLine(event.lineId)
                }

                BookContentEvent.DismissResume ->
                    stateManager.updateContent(save = false) { copy(resumePlaces = emptyList()) }

                is BookContentEvent.LoadAndSelectLine ->
                    loadAndSelectLine(event.lineId)

                is BookContentEvent.OpenBookAtLine -> {
                    markRange(event.bookId, event.lineId, event.endLineId)
                    // If already on the target book, just jump to the line
                    val currentBookId =
                        stateManager.state.value.navigation.selectedBook
                            ?.id
                    if (currentBookId == event.bookId) {
                        loadAndSelectLine(event.lineId)
                    } else {
                        // Load the target book and force-anchor to the requested line
                        val book = repository.getBookCore(event.bookId)
                        if (book != null) {
                            // Select the book in navigation and open TOC on first open
                            navigationUseCase.selectBook(book)
                            ensureTocVisibleOnFirstOpen()
                            loadBookData(book, forceAnchorId = event.lineId)
                            // Automatically close the book tree panel if the setting is enabled
                            closeBookTreeIfEnabled()
                        }
                    }
                }

                is BookContentEvent.OpenBookById -> {
                    val book = repository.getBookCore(event.bookId)
                    if (book != null) {
                        loadBook(book)
                    }
                }

                is BookContentEvent.OpenBookByIdInNewTab -> {
                    // Opened from the commentaries pane: jump to the line this commentator links
                    // to for the displayed base lines, falling back to the book's start.
                    val targetLineId =
                        if (event.baseLineIds.isNotEmpty()) {
                            commentariesUseCase.resolveCommentaryTargetLine(event.baseLineIds, event.bookId)
                        } else {
                            null
                        }
                    if (targetLineId != null) {
                        openCommentaryTarget(event.bookId, targetLineId)
                    } else {
                        val book = repository.getBookCore(event.bookId)
                        if (book != null) {
                            openBookInNewTab(book)
                        }
                    }
                }

                BookContentEvent.NavigateToPreviousLine -> {
                    val line = contentUseCase.navigateToPreviousLine()
                    if (line != null) {
                        prefetchCommentariesAround(line)
                        val bookId =
                            stateManager.state.value.navigation.selectedBook
                                ?.id ?: line.bookId
                        postSelectLine(line, bookId)
                    }
                }

                BookContentEvent.NavigateToNextLine -> {
                    val line = contentUseCase.navigateToNextLine()
                    if (line != null) {
                        prefetchCommentariesAround(line)
                        val bookId =
                            stateManager.state.value.navigation.selectedBook
                                ?.id ?: line.bookId
                        postSelectLine(line, bookId)
                    }
                }

                BookContentEvent.ToggleCommentaries ->
                    contentUseCase.toggleCommentaries()

                BookContentEvent.ToggleTargum ->
                    contentUseCase.toggleTargum()

                BookContentEvent.ToggleShnayimMikra ->
                    stateManager.updateContent { copy(shnayimMikra = !shnayimMikra) }

                BookContentEvent.ToggleSources ->
                    contentUseCase.toggleSources()

                BookContentEvent.ToggleReferences ->
                    stateManager.updateContent { copy(showReferences = !showReferences) }

                BookContentEvent.ToggleBookDetails ->
                    appSettings.setBookDetailsPaneVisible(!appSettings.isBookDetailsPaneVisible())

                BookContentEvent.CycleDiacritics ->
                    cycleDiacriticsForCurrentCategory()

                is BookContentEvent.ContentScrolled ->
                    contentUseCase.updateContentScrollPosition(
                        event.bookId,
                        event.anchorId,
                        event.anchorIndex,
                        event.scrollIndex,
                        event.scrollOffset,
                    )

                is BookContentEvent.ContentScrollToLineIndex ->
                    scrollToLineIndex(event.lineIndex)

                is BookContentEvent.ParagraphScrolled ->
                    contentUseCase.updateParagraphScrollPosition(event.position)

                is BookContentEvent.ChapterScrolled ->
                    contentUseCase.updateChapterScrollPosition(event.position)

                is BookContentEvent.ChapterSelected ->
                    contentUseCase.selectChapter(event.index)

                is BookContentEvent.OpenCommentaryTarget ->
                    event.lineId?.let { openCommentaryTarget(event.bookId, it) }

                is BookContentEvent.OpenAuthor ->
                    desktopManager.tabsViewModelFor(tabId)?.openTab(
                        TabsDestination.Author(tabId = UUID.randomUUID().toString(), authorId = event.authorId),
                    )

                // Commentaries
                is BookContentEvent.CommentariesTabSelected ->
                    commentariesUseCase.updateCommentariesTab(event.index)

                is BookContentEvent.CommentariesScrolled ->
                    commentariesUseCase.updateCommentariesScrollPosition(event.index, event.offset)

                is BookContentEvent.CommentatorsListScrolled ->
                    commentariesUseCase.updateCommentatorsListScrollPosition(event.index, event.offset)

                is BookContentEvent.CommentaryColumnScrolled ->
                    run {
                        commentariesUseCase.updateCommentaryColumnScrollPosition(
                            event.commentatorId,
                            event.index,
                            event.offset,
                        )
                        if (event.persist) {
                            stateManager.saveAllStates()
                        }
                    }

                is BookContentEvent.CommentariesVisibleChanged ->
                    stateManager.updateContent(save = false) { copy(visibleCommentatorIds = event.commentatorIds) }

                is BookContentEvent.CommentariesPageChanged ->
                    stateManager.updateContent(save = false) {
                        copy(commentariesPageIndex = event.page)
                    }

                BookContentEvent.FlushCommentariesState ->
                    stateManager.saveAllStates()

                BookContentEvent.ToggleCommentatorsList ->
                    stateManager.updateContent {
                        copy(isCommentatorsListVisible = !isCommentatorsListVisible)
                    }

                is BookContentEvent.SelectedCommentatorsChanged ->
                    commentariesUseCase.updateSelectedCommentators(event.lineId, event.selectedIds)

                is BookContentEvent.SelectedTargumSourcesChanged ->
                    commentariesUseCase.updateSelectedLinkSources(event.lineId, event.selectedIds)

                // State
                BookContentEvent.SaveState ->
                    stateManager.saveAllStates()
            }
        }
    }

    private suspend fun cycleDiacriticsForCurrentCategory() {
        val nav = stateManager.state.value.navigation
        val book = nav.selectedBook ?: return
        val setting =
            categoryDisplaySettingsUseCase.cycleDiacriticsForCategory(book.categoryId, nav, book.hasTeamim) ?: return
        currentRootCategoryId = setting.rootCategoryId
        _diacritics.value = setting.diacritics
    }

    /** Loads a book by ID */
    private suspend fun loadBookById(
        bookId: Long,
        lineId: Long? = null,
        triggerScroll: Boolean = true,
    ) {
        stateManager.setLoading(true)
        try {
            repository.getBookCore(bookId)?.let { book ->
                val persistedBeforeLoad = persistedStore.get(tabId)?.bookContent
                val isRestore = !triggerScroll

                // During cold-boot restore, avoid persisting intermediate state before the restored
                // selection is rehydrated (otherwise IDs can be overwritten with -1).
                navigationUseCase.selectBook(book, save = !isRestore)
                // Expand navigation tree up to the selected book's category
                runSuspendCatching { navigationUseCase.expandPathToBook(book, save = !isRestore) }

                if (lineId != null) {
                    if (triggerScroll) {
                        // Normal navigation: center pager on line and trigger scroll animation
                        stateManager.updateContent {
                            copy(
                                anchorId = lineId,
                                scrollIndex = 0,
                                scrollOffset = 0,
                            )
                        }
                        loadBookData(book, lineId)

                        repository.getLine(lineId)?.let { line ->
                            selectLine(line)
                            stateManager.updateContent {
                                copy(scrollToLineTimestamp = System.currentTimeMillis())
                            }
                            // Expand TOC to the line's TOC entry so the branch is visible
                            runSuspendCatching { tocUseCase.expandPathToLine(line.id) }
                        }

                        // Fermer automatiquement le panneau de l'arbre des livres si l'option est activée
                        closeBookTreeIfEnabled()
                    } else {
                        // Restore path: keep the persisted scroll anchor and just ensure the book is loaded.
                        loadBookData(book)

                        repository.getLine(lineId)?.let { line ->
                            selectLine(line)
                            // Expand TOC to the line's TOC entry so the branch is visible
                            runSuspendCatching { tocUseCase.expandPathToLine(line.id) }
                        }
                    }
                } else {
                    if (triggerScroll) {
                        loadBook(book)
                    } else {
                        // Use the snapshot captured before any background loads start updating state.
                        val persisted = persistedBeforeLoad ?: persistedStore.get(tabId)?.bookContent
                        val shouldEnsureSelectionForPanes =
                            persisted?.let {
                                it.showCommentaries || it.showTargum || it.showSources || it.showReferences
                            } == true
                        // Restaurer la sélection multi-ligne ou simple
                        val selectedLineIds = persisted?.selectedLineIds?.takeIf { it.isNotEmpty() }
                        val primaryLineId = persisted?.primarySelectedLineId?.takeIf { it > 0 }
                        val isTocEntrySelection = persisted?.isTocEntrySelection ?: false

                        val lineIdToSelect: Long? =
                            primaryLineId
                                ?: persisted?.contentAnchorLineId?.takeIf { it > 0 && shouldEnsureSelectionForPanes }

                        // Restore path: load the book without resetting persisted scroll/selection.
                        loadBookData(book)

                        if (lineIdToSelect != null) {
                            repository.getLine(lineIdToSelect)?.let { line ->
                                if (line.bookId == book.id) {
                                    if (isTocEntrySelection || selectedLineIds == null || selectedLineIds.size <= 1) {
                                        // TOC entry ou sélection simple: utiliser selectLine qui gère automatiquement
                                        selectLine(line)
                                    } else {
                                        // Multi-sélection manuelle: restaurer toutes les lignes
                                        val lines = selectedLineIds.mapNotNull { id -> repository.getLine(id) }.toSet()
                                        if (lines.isNotEmpty()) {
                                            stateManager.updateContent {
                                                copy(
                                                    selectedLines = lines,
                                                    primarySelectedLineId = primaryLineId,
                                                    isTocEntrySelection = false,
                                                )
                                            }
                                        }
                                    }
                                    runSuspendCatching { tocUseCase.expandPathToLine(line.id) }
                                }
                            }
                        }
                    }
                }
            }
        } finally {
            stateManager.setLoading(false)
        }
    }

    /**
     * Ensures the TOC pane is shown when opening the first book in a tab
     * (e.g., from Home/Reference flow), mirroring the behavior of loadBook().
     */
    private fun ensureTocVisibleOnFirstOpen() {
        val current = stateManager.state.value
        if (!current.toc.isVisible) {
            // Restore last known TOC split position and show the pane
            current.layout.tocSplitState.positionPercentage = current.layout.previousPositions.toc
            stateManager.updateToc { copy(isVisible = true) }
        }
    }

    /**
     * Automatically closes the book tree panel if the setting is enabled.
     * Called when opening a book from search results, toolbar, or links.
     */
    private fun closeBookTreeIfEnabled() {
        if (appSettings.getCloseBookTreeOnNewBookSelected()) {
            val isTreeVisible = stateManager.state.value.navigation.isVisible
            if (isTreeVisible) {
                navigationUseCase.toggleBookTree()
            }
        }
    }

    /** Loads a book */
    private suspend fun loadBook(book: Book) {
        val resolvedBook = repository.getBookCore(book.id) ?: book
        val previousBook = stateManager.state.value.navigation.selectedBook

        // On a book change, flip to loading BEFORE selecting the new book so the loader shows
        // and the content remounts fresh once the new pager is ready. The teardown of the
        // previous book's LazyColumn emits one last scroll update; that stale write is rejected
        // in updateContentScrollPosition() by its bookId tag (the isLoading flag alone is racy:
        // the event is handled asynchronously and can land after loading completes).
        if (previousBook?.id != resolvedBook.id) {
            stateManager.setLoading(true)
        }

        navigationUseCase.selectBook(resolvedBook)
        // Expand navigation tree up to the selected book's category
        viewModelScope.launch { runSuspendCatching { navigationUseCase.expandPathToBook(resolvedBook) } }

        // Automatically show TOC on first book selection if hidden
        if (previousBook == null && !stateManager.state.value.toc.isVisible) {
            val current = stateManager.state.value
            // Restore previous TOC splitter position
            current.layout.tocSplitState.positionPercentage = current.layout.previousPositions.toc
            stateManager.updateToc {
                copy(isVisible = true)
            }
        }

        // Reset positions and selections when changing book
        if (previousBook?.id != resolvedBook.id) {
            debugln { "Loading new book, resetting positions and selections" }
            contentUseCase.resetScrollPositions()
            tocUseCase.resetToc()

            // Reset commentator and targum/links selections and the selected line
            stateManager.resetForNewBook()

            // Hide commentaries when changing book
            if (stateManager.state.value.content.showCommentaries) {
                contentUseCase.toggleCommentaries()
            }
            // Hide targum when changing book
            if (stateManager.state.value.content.showTargum) {
                contentUseCase.toggleTargum()
            }

            // Automatically close the book tree panel if the setting is enabled
            closeBookTreeIfEnabled()
        }

        loadBookData(resolvedBook)
    }

    /** Loads book data */
    private fun loadBookData(
        book: Book,
        forceAnchorId: Long? = null,
    ) {
        viewModelScope.launch {
            stateManager.setLoading(true)
            try {
                // Pre-apply default commentators for this book (if defined in database)
                runSuspendCatching { commentariesUseCase.applyDefaultCommentatorsForBook(book.id) }

                val state = stateManager.state.value
                // Always prefer an explicit anchor when present (e.g., opening from a commentary link) —
                // but only if it actually belongs to this book. A stale anchor leaked from a previously
                // displayed book (and possibly persisted with the tab) would otherwise keep the content
                // hidden while the restore effect waits 1.5s for a line that can never appear here.
                val persistedAnchorId = state.content.anchorId
                val shouldUseAnchor =
                    persistedAnchorId != -1L &&
                        runSuspendCatching { repository.getLine(persistedAnchorId)?.bookId }.getOrNull() == book.id
                val anchorWasStale = persistedAnchorId != -1L && !shouldUseAnchor
                if (anchorWasStale) {
                    debugln { "Dropping stale content anchor $persistedAnchorId (not in book ${book.id})" }
                    stateManager.updateContent {
                        copy(anchorId = -1L, anchorIndex = 0, scrollIndex = 0, scrollOffset = 0)
                    }
                }
                val savedScrollAnchorId =
                    if (!shouldUseAnchor && !anchorWasStale && state.content.scrollIndex > 0) {
                        runSuspendCatching { repository.getLineByIndex(book.id, state.content.scrollIndex)?.id }
                            .getOrNull()
                    } else {
                        null
                    }

                // Resolve initial line anchor if any, otherwise fall back to the first TOC's first line
                // so that opening a book from the category tree selects the first meaningful section.
                val currentPrimaryLine = state.content.primaryLine
                val shouldSelectLine =
                    forceAnchorId != null ||
                        (!shouldUseAnchor && state.content.primaryLine == null)
                val opensAtStart =
                    forceAnchorId == null && !shouldUseAnchor && savedScrollAnchorId == null && currentPrimaryLine == null
                val resolvedInitialLineId: Long? =
                    when {
                        forceAnchorId != null -> forceAnchorId
                        shouldUseAnchor -> state.content.anchorId
                        savedScrollAnchorId != null -> savedScrollAnchorId
                        currentPrimaryLine != null -> currentPrimaryLine.id
                        else -> {
                            // Compute from TOC: take the first root TOC entry (or its first leaf) and
                            // select its first associated line. Fallback to the very first line of the book.
                            runSuspendCatching {
                                val root = repository.getBookRootToc(book.id)
                                val first = root.firstOrNull()
                                val targetEntryId =
                                    if (first == null) {
                                        null
                                    } else {
                                        repository.getFirstLeafTocId(first.id)
                                            ?: first.id
                                    }
                                val fromToc =
                                    targetEntryId?.let { id ->
                                        repository.getLineIdsForTocEntry(id).firstOrNull()
                                    }
                                fromToc ?: repository.getLineByIndex(book.id, 0)?.id
                            }.getOrNull()
                        }
                    }

                debugln { "Loading book data - initialLineId: $resolvedInitialLineId" }

                // Reset the per-line charCount vector — the content-aware scrollbar will hide
                // until the async load below populates it for the new book.
                _bookCharCounts.value = null
                viewModelScope.launch {
                    runSuspendCatching { repository.getBookCharCounts(book.id) }
                        .onSuccess { _bookCharCounts.value = it }
                }

                // Build pager — content can now render
                _linesPagingData.value = contentUseCase.buildLinesPager(book.id, resolvedInitialLineId)

                // Release loading indicator immediately so the user sees content
                stateManager.setLoading(false)

                // Load TOC, alt-TOC, and line selection in parallel
                coroutineScope {
                    if (opensAtStart) launch { runSuspendCatching { offerToResume(book, resolvedInitialLineId) } }
                    launch { tocUseCase.loadRootToc(book.id) }
                    launch {
                        altTocUseCase.loadStructures(book)
                        // A search typed meanwhile missed the alt TOC
                        tocUseCase.refreshSearch()
                    }
                    if (resolvedInitialLineId != null && shouldSelectLine) {
                        launch {
                            loadAndSelectLine(resolvedInitialLineId, recreatePager = false, scroll = false)
                            runSuspendCatching { tocUseCase.expandPathToLine(resolvedInitialLineId) }
                        }
                    }
                }
            } finally {
                stateManager.setLoading(false)
            }
        }
    }

    /** Reapplies commentaries and syncs alt-TOC after a line selection change. */
    private suspend fun postSelectLine(
        line: Line,
        bookId: Long,
        syncAltToc: Boolean = true,
    ) {
        val currentState = stateManager.state.value
        val selectedLines = currentState.content.selectedLines

        if (selectedLines.size > 1) {
            val lineIds = selectedLines.map { it.id }
            val primaryLineId = currentState.content.primarySelectedLineId ?: lineIds.firstOrNull() ?: line.id
            commentariesUseCase.reapplySelectedCommentatorsForLines(lineIds, primaryLineId, bookId)
            commentariesUseCase.reapplySelectedLinkSourcesForLines(lineIds, primaryLineId, bookId)
        } else {
            val primaryLine = selectedLines.firstOrNull() ?: line
            commentariesUseCase.reapplySelectedCommentators(primaryLine)
            commentariesUseCase.reapplySelectedLinkSources(primaryLine)
        }

        if (syncAltToc) {
            altTocUseCase.selectAltEntryForLine(line.id)
        }
    }

    /**
     * Loads the commentaries a selection of [line] shows while its state propagates (they are then drawn in the
     * selection's first frame), then those of its neighbors, which keyboard navigation selects next.
     */
    private fun prefetchCommentariesAround(line: Line) {
        val state = stateManager.state.value
        if (!state.content.showCommentaries) return
        val bookId = state.navigation.selectedBook?.id ?: line.bookId
        val byBook = state.content.selectedCommentatorsByBook[bookId].orEmpty()

        fun commentatorsFor(lineId: Long) =
            state.content.selectedCommentatorsByLine[lineId]
                .orEmpty()
                .ifEmpty { byBook }
        if (commentatorsFor(line.id).isEmpty()) return
        viewModelScope.launch {
            commentariesUseCase.prefetchCommentaries(line.id, commentatorsFor(line.id))
            listOfNotNull(
                runSuspendCatching { repository.getNextLine(bookId, line.lineIndex) }.getOrNull(),
                runSuspendCatching { repository.getPreviousLine(bookId, line.lineIndex) }.getOrNull(),
            ).forEach { commentariesUseCase.prefetchCommentaries(it.id, commentatorsFor(it.id)) }
        }
    }

    /** Selects a line */
    private suspend fun selectLine(
        line: Line,
        isModifierPressed: Boolean = false,
    ) {
        if (!isModifierPressed) prefetchCommentariesAround(line)
        contentUseCase.selectLine(line, isModifierPressed)
        val bookId =
            stateManager.state.value.navigation.selectedBook
                ?.id ?: line.bookId
        postSelectLine(line, bookId)
    }

    /**
     * Jumps the content view to the given global line index. Called by the content-aware
     * scrollbar when the user drags the thumb onto a line that isn't currently loaded in
     * the pager window. The actual scroll snap inside the new window is handled by the
     * view once the page materializes.
     */
    fun scrollToLineIndex(lineIndex: Int) {
        val book = stateManager.state.value.navigation.selectedBook ?: return
        viewModelScope.launch {
            val line =
                runSuspendCatching { repository.getLineByIndex(book.id, lineIndex) }
                    .getOrNull()
                    ?: return@launch
            // Set the anchor first so the view scrolls to the line once the new page lands.
            stateManager.updateContent {
                copy(
                    anchorId = line.id,
                    anchorIndex = 0,
                    scrollIndex = 0,
                    scrollOffset = 0,
                )
            }
            _linesPagingData.value = contentUseCase.buildLinesPager(book.id, line.id)
        }
    }

    /** Marks the lines from [startLineId] to [endLineId] of [bookId], or nothing without an end. */
    private suspend fun markRange(
        bookId: Long,
        startLineId: Long,
        endLineId: Long?,
    ) {
        val range =
            endLineId?.let {
                val first = repository.getLine(startLineId)?.lineIndex
                val last = repository.getLine(it)?.lineIndex
                if (first != null && last != null && last >= first) MarkedRange(bookId, first, last) else null
            }
        stateManager.updateContent { copy(markedRange = range) }
    }

    /** Opens the match [matchId] of the TOC search, a TOC or an alt TOC entry. */
    private suspend fun openTocSearchMatch(matchId: Long) {
        val altId = altTocIdOfSearchMatch(matchId)
        if (altId == null) {
            tocUseCase.selectSearchEntry(matchId)?.let { loadAndSelectLine(it) }
            return
        }
        // Closed already: a double click or a held Enter must not jump twice
        if (stateManager.state.value.toc.search == null) return
        tocUseCase.closeSearch()
        altTocUseCase.revealAltEntry(altId)?.let { loadAndSelectLine(it, syncAltToc = false) }
    }

    /** Loads and selects a line */
    private suspend fun loadAndSelectLine(
        lineId: Long,
        syncAltToc: Boolean = true,
        recreatePager: Boolean = true,
        scroll: Boolean = true,
    ) {
        val book = stateManager.state.value.navigation.selectedBook ?: return

        contentUseCase.loadAndSelectLine(lineId, scroll = scroll)?.let { line ->
            if (line.bookId == book.id) {
                if (recreatePager) {
                    _linesPagingData.value = contentUseCase.buildLinesPager(book.id, line.id)
                }
                postSelectLine(line, book.id, syncAltToc)
            }
        }
    }

    /** Opens a book in a new tab */
    private fun openBookInNewTab(book: Book) {
        val newTabId =
            java.util.UUID
                .randomUUID()
                .toString()

        // Copy only lightweight navigation preferences to the new tab to keep tree context.
        val fromNav = persistedStore.get(tabId)?.bookContent
        if (fromNav != null) {
            persistedStore.update(newTabId) { current ->
                current.copy(
                    bookContent =
                        current.bookContent.copy(
                            expandedCategoryIds = fromNav.expandedCategoryIds,
                            selectedCategoryId = fromNav.selectedCategoryId,
                            navigationSearchText = fromNav.navigationSearchText,
                            isBookTreeVisible = fromNav.isBookTreeVisible,
                            bookTreeScrollIndex = fromNav.bookTreeScrollIndex,
                            bookTreeScrollOffset = fromNav.bookTreeScrollOffset,
                            selectedBookId = book.id,
                            // Mimic the previous UX: show TOC on first open in the new tab.
                            isTocVisible = true,
                            // Reset per-book scroll/anchor in the new tab to start clean.
                            selectedLineIds = emptySet(),
                            primarySelectedLineId = -1L,
                            isTocEntrySelection = false,
                            contentAnchorLineId = -1L,
                            contentAnchorIndex = 0,
                            contentScrollIndex = 0,
                            contentScrollOffset = 0,
                        ),
                    search = null,
                )
            }
        } else {
            persistedStore.update(newTabId) { current ->
                current.copy(
                    bookContent =
                        current.bookContent.copy(
                            selectedBookId = book.id,
                            isTocVisible = true,
                        ),
                    search = null,
                )
            }
        }

        // Navigate directly to book content in the new tab
        desktopManager.tabsViewModelFor(tabId)?.openTab(
            TabsDestination.BookContent(
                bookId = book.id,
                tabId = newTabId,
            ),
        )
    }

    /** Opens a commentary target */
    private suspend fun openCommentaryTarget(
        bookId: Long,
        lineId: Long,
    ) {
        // Create a new tab and pre-initialize it to avoid initial flashing
        val newTabId =
            java.util.UUID
                .randomUUID()
                .toString()

        // Seed persisted state so the new tab can restore scroll/anchor deterministically.
        persistedStore.update(newTabId) { current ->
            current.copy(
                bookContent =
                    current.bookContent.copy(
                        selectedBookId = bookId,
                        selectedLineIds = setOf(lineId),
                        primarySelectedLineId = lineId,
                        isTocEntrySelection = false,
                        contentAnchorLineId = lineId,
                        contentAnchorIndex = 0,
                        contentScrollIndex = 0,
                        contentScrollOffset = 0,
                        isTocVisible = true,
                    ),
                search = null,
            )
        }

        desktopManager.tabsViewModelFor(tabId)?.openTab(
            TabsDestination.BookContent(
                bookId = bookId,
                tabId = newTabId,
                lineId = lineId,
            ),
        )
    }
}

private const val HISTORY_RECORD_DEBOUNCE_MS = 2_000L

// How long the text stays still before its place counts as read: a book leafed through leaves none
private const val READING_PLACE_DEBOUNCE_MS = 5_000L

// How many of a book's last places its start offers
private const val RESUME_PLACES = 3
