@file:OptIn(ExperimentalSplitPaneApi::class)

package io.github.kdroidfilter.seforimapp.features.bookcontent.state

import io.github.kdroidfilter.seforimapp.framework.session.BookContentPersistedState
import io.github.kdroidfilter.seforimapp.framework.session.TabPersistedStateStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.jetbrains.compose.splitpane.ExperimentalSplitPaneApi
import org.jetbrains.compose.splitpane.SplitPaneState

/**
 * Gestionnaire d'état centralisé pour BookContent
 */
class BookContentStateManager(
    private val tabId: String,
    private val persistedStore: TabPersistedStateStore,
) {
    private val _state = MutableStateFlow(loadInitialState())
    val state: StateFlow<BookContentState> = _state.asStateFlow()

    /**
     * Charge l'état initial depuis le store persisté (par tabId)
     */
    @OptIn(ExperimentalSplitPaneApi::class)
    private fun loadInitialState(): BookContentState {
        val persisted: BookContentPersistedState = persistedStore.get(tabId)?.bookContent ?: BookContentPersistedState()

        // Derive visibility flags so split pane positions match from the first frame
        val navVisible = persisted.isBookTreeVisible
        val tocVisible = persisted.isTocVisible
        val notesVisible = persisted.isNotesVisible
        val bottomPaneVisible = persisted.showCommentaries || persisted.showSources
        val targumVisible = persisted.showTargum

        return BookContentState(
            tabId = tabId,
            navigation =
                NavigationState(
                    expandedCategories = persisted.expandedCategoryIds,
                    categoryChildren = emptyMap(),
                    booksInCategory = emptySet(),
                    selectedCategory = null,
                    selectedBook = null,
                    searchText = persisted.navigationSearchText,
                    isVisible = navVisible,
                    scrollIndex = persisted.bookTreeScrollIndex,
                    scrollOffset = persisted.bookTreeScrollOffset,
                ),
            toc =
                TocState(
                    expandedEntries = persisted.expandedTocEntryIds,
                    children = emptyMap(),
                    selectedEntryId = persisted.selectedTocEntryId.takeIf { it > 0 },
                    isVisible = tocVisible,
                    scrollIndex = persisted.tocScrollIndex,
                    scrollOffset = persisted.tocScrollOffset,
                ),
            notes =
                NotesState(
                    isVisible = notesVisible,
                    scrollIndex = persisted.notesScrollIndex,
                    scrollOffset = persisted.notesScrollOffset,
                ),
            altToc = AltTocState(),
            content =
                ContentState(
                    selectedLines = emptySet(), // Les objets Line seront chargés par le ViewModel
                    primarySelectedLineId = persisted.primarySelectedLineId.takeIf { it > 0 },
                    isTocEntrySelection = persisted.isTocEntrySelection,
                    showCommentaries = persisted.showCommentaries,
                    showTargum = persisted.showTargum,
                    showSources = persisted.showSources,
                    showReferences = persisted.showReferences,
                    shnayimMikra = persisted.shnayimMikra,
                    scrollIndex = persisted.contentScrollIndex,
                    scrollOffset = persisted.contentScrollOffset,
                    // A restored tab with no saved position opens on its selected line: its pager is
                    // centred there, and the text lays out on it, the lines above loading as it scrolls up.
                    anchorId =
                        persisted.contentAnchorLineId.takeIf { it > 0 }
                            ?: persisted.primarySelectedLineId.takeIf {
                                it > 0 && persisted.contentScrollIndex == 0 && persisted.contentScrollOffset == 0
                            } ?: persisted.contentAnchorLineId,
                    anchorIndex = persisted.contentAnchorIndex,
                    paragraphScrollPosition = persisted.paragraphScrollPosition,
                    chapterScrollPosition = persisted.chapterScrollPosition,
                    selectedChapter = persisted.selectedChapter,
                    commentariesSelectedTab = persisted.commentariesSelectedTab,
                    commentariesScrollIndex = persisted.commentariesScrollIndex,
                    commentariesScrollOffset = persisted.commentariesScrollOffset,
                    commentatorsListScrollIndex = persisted.commentatorsListScrollIndex,
                    commentatorsListScrollOffset = persisted.commentatorsListScrollOffset,
                    commentariesColumnScrollIndexByCommentator = persisted.commentariesColumnScrollIndexByCommentator,
                    commentariesColumnScrollOffsetByCommentator = persisted.commentariesColumnScrollOffsetByCommentator,
                    commentariesPageIndex = persisted.commentariesPageIndex,
                    isCommentatorsListVisible = persisted.isCommentatorsListVisible,
                    selectedCommentatorsByLine = persisted.selectedCommentatorsByLine,
                    selectedCommentatorsByBook = persisted.selectedCommentatorsByBook,
                    selectedLinkSourcesByLine = persisted.selectedTargumSourcesByLine,
                    selectedLinkSourcesByBook = persisted.selectedTargumSourcesByBook,
                ),
            layout =
                LayoutState(
                    mainSplitState =
                        SplitPaneState(
                            initialPositionPercentage = if (navVisible) persisted.mainSplitPosition else 0f,
                            moveEnabled = navVisible,
                        ),
                    tocSplitState =
                        SplitPaneState(
                            initialPositionPercentage = if (tocVisible) persisted.tocSplitPosition else 0f,
                            moveEnabled = tocVisible,
                        ),
                    notesSplitState =
                        SplitPaneState(
                            initialPositionPercentage = if (notesVisible) persisted.notesSplitPosition else 0f,
                            moveEnabled = notesVisible,
                        ),
                    contentSplitState =
                        SplitPaneState(
                            initialPositionPercentage = if (bottomPaneVisible) persisted.contentSplitPosition else 1f,
                            moveEnabled = bottomPaneVisible,
                        ),
                    targumSplitState =
                        SplitPaneState(
                            initialPositionPercentage = if (targumVisible) persisted.targumSplitPosition else 1f,
                            moveEnabled = targumVisible,
                        ),
                    previousPositions =
                        PreviousPositions(
                            main = persisted.previousMainSplitPosition,
                            toc = persisted.previousTocSplitPosition,
                            notes = persisted.previousNotesSplitPosition,
                            content = persisted.previousContentSplitPosition,
                            sources = persisted.previousSourcesSplitPosition,
                            links = persisted.previousTargumSplitPosition,
                        ),
                ),
        )
    }

    /**
     * Met à jour l'état et sauvegarde optionnellement
     */
    fun update(
        save: Boolean = true,
        transform: BookContentState.() -> BookContentState,
    ) {
        _state.update { it.transform().withPassageOfItsSelection(previous = it) }
        if (save) {
            saveAllStates()
        }
    }

    /**
     * Met à jour uniquement la navigation
     */
    fun updateNavigation(
        save: Boolean = true,
        transform: NavigationState.() -> NavigationState,
    ) {
        update(save) { copy(navigation = navigation.transform()) }
    }

    /**
     * Met à jour uniquement le TOC
     */
    fun updateToc(
        save: Boolean = true,
        transform: TocState.() -> TocState,
    ) {
        update(save) { copy(toc = toc.transform()) }
    }

    /**
     * Updates the notes pane state only.
     */
    fun updateNotes(
        save: Boolean = true,
        transform: NotesState.() -> NotesState,
    ) {
        update(save) { copy(notes = notes.transform()) }
    }

    /**
     * Met à jour uniquement le contenu
     */
    fun updateContent(
        save: Boolean = true,
        transform: ContentState.() -> ContentState,
    ) {
        update(save) { copy(content = content.transform()) }
    }

    /**
     * Met à jour uniquement l'état des TOC alternatifs
     */
    fun updateAltToc(
        save: Boolean = true,
        transform: AltTocState.() -> AltTocState,
    ) {
        update(save) { copy(altToc = altToc.transform()) }
    }

    /**
     * Réinitialise les sélections et positions de contenu lors d'un changement de livre
     * (rend le code appelant plus propre)
     */
    fun resetForNewBook() {
        updateContent {
            copy(
                selectedCommentatorsByLine = emptyMap(),
                selectedLinkSourcesByLine = emptyMap(),
                selectedTargumSourceIds = emptySet(),
                selectedLines = emptySet(),
                primarySelectedLineId = null,
                anchorId = -1L,
                scrollIndex = 0,
                scrollOffset = 0,
                showSources = false,
                showReferences = false,
                topAnchorLineId = -1L,
                topAnchorRequestTimestamp = 0L,
                resumePlaces = emptyList(),
            )
        }
        updateAltToc(save = false) { AltTocState() }
    }

    /**
     * Met à jour uniquement le layout
     */
    fun updateLayout(
        save: Boolean = true,
        transform: LayoutState.() -> LayoutState,
    ) {
        update(save) { copy(layout = layout.transform()) }
    }

    /**
     * Met à jour l'état de chargement
     */
    fun setLoading(isLoading: Boolean) {
        _state.update { it.copy(isLoading = isLoading) }
    }

    /**
     * Sauvegarde tous les états
     */
    fun saveAllStates() {
        val currentState = _state.value

        val persisted =
            BookContentPersistedState(
                selectedBookId = currentState.navigation.selectedBook?.id ?: -1L,
                selectedCategoryId = currentState.navigation.selectedCategory?.id ?: -1L,
                expandedCategoryIds = currentState.navigation.expandedCategories,
                navigationSearchText = currentState.navigation.searchText,
                isBookTreeVisible = currentState.navigation.isVisible,
                bookTreeScrollIndex = currentState.navigation.scrollIndex,
                bookTreeScrollOffset = currentState.navigation.scrollOffset,
                isTocVisible = currentState.toc.isVisible,
                expandedTocEntryIds = currentState.toc.expandedEntries,
                selectedTocEntryId = currentState.toc.selectedEntryId ?: -1L,
                tocScrollIndex = currentState.toc.scrollIndex,
                tocScrollOffset = currentState.toc.scrollOffset,
                isNotesVisible = currentState.notes.isVisible,
                notesScrollIndex = currentState.notes.scrollIndex,
                notesScrollOffset = currentState.notes.scrollOffset,
                selectedLineIds = currentState.content.selectedLineIds,
                primarySelectedLineId = currentState.content.primarySelectedLineId ?: -1L,
                isTocEntrySelection = currentState.content.isTocEntrySelection,
                showCommentaries = currentState.content.showCommentaries,
                showTargum = currentState.content.showTargum,
                showSources = currentState.content.showSources,
                showReferences = currentState.content.showReferences,
                shnayimMikra = currentState.content.shnayimMikra,
                paragraphScrollPosition = currentState.content.paragraphScrollPosition,
                chapterScrollPosition = currentState.content.chapterScrollPosition,
                selectedChapter = currentState.content.selectedChapter,
                contentScrollIndex = currentState.content.scrollIndex,
                contentScrollOffset = currentState.content.scrollOffset,
                contentAnchorLineId = currentState.content.anchorId,
                contentAnchorIndex = currentState.content.anchorIndex,
                commentariesSelectedTab = currentState.content.commentariesSelectedTab,
                commentariesScrollIndex = currentState.content.commentariesScrollIndex,
                commentariesScrollOffset = currentState.content.commentariesScrollOffset,
                commentatorsListScrollIndex = currentState.content.commentatorsListScrollIndex,
                commentatorsListScrollOffset = currentState.content.commentatorsListScrollOffset,
                commentariesColumnScrollIndexByCommentator = currentState.content.commentariesColumnScrollIndexByCommentator,
                commentariesColumnScrollOffsetByCommentator = currentState.content.commentariesColumnScrollOffsetByCommentator,
                commentariesPageIndex = currentState.content.commentariesPageIndex,
                isCommentatorsListVisible = currentState.content.isCommentatorsListVisible,
                selectedCommentatorsByLine = currentState.content.selectedCommentatorsByLine,
                selectedCommentatorsByBook = currentState.content.selectedCommentatorsByBook,
                selectedTargumSourcesByLine = currentState.content.selectedLinkSourcesByLine,
                selectedTargumSourcesByBook = currentState.content.selectedLinkSourcesByBook,
                mainSplitPosition = currentState.layout.mainSplitState.positionPercentage,
                tocSplitPosition = currentState.layout.tocSplitState.positionPercentage,
                notesSplitPosition = currentState.layout.notesSplitState.positionPercentage,
                contentSplitPosition = currentState.layout.contentSplitState.positionPercentage,
                targumSplitPosition = currentState.layout.targumSplitState.positionPercentage,
                previousMainSplitPosition = currentState.layout.previousPositions.main,
                previousTocSplitPosition = currentState.layout.previousPositions.toc,
                previousNotesSplitPosition = currentState.layout.previousPositions.notes,
                previousContentSplitPosition = currentState.layout.previousPositions.content,
                previousSourcesSplitPosition = currentState.layout.previousPositions.sources,
                previousTargumSplitPosition = currentState.layout.previousPositions.links,
            )

        persistedStore.update(tabId) { current ->
            current.copy(bookContent = persisted)
        }
    }
}

/**
 * The selected passage belongs to the line selection: it stands only on the primary line, and a selection that changes
 * without setting it again lets it go. Every state write goes through here, so no path can leave a stale passage.
 */
internal fun BookContentState.withPassageOfItsSelection(previous: BookContentState): BookContentState {
    val passage = content.selectedPassage ?: return this
    // By identity first, then by ids: most writes (scrolling…) carry the same set, and lines never need comparing whole
    val lines = content.selectedLines
    val previousLines = previous.content.selectedLines
    val selectionChanged =
        content.primarySelectedLineId != previous.content.primarySelectedLineId ||
            (lines !== previousLines && lines.mapTo(HashSet()) { it.id } != previousLines.mapTo(HashSet()) { it.id })
    val isStale = passage.lineId != content.primarySelectedLineId || (selectionChanged && passage == previous.content.selectedPassage)
    return if (isStale) copy(content = content.copy(selectedPassage = null)) else this
}
