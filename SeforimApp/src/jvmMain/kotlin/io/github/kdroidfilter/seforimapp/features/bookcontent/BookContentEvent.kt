package io.github.kdroidfilter.seforimapp.features.bookcontent

import io.github.kdroidfilter.seforimapp.features.bookcontent.segments.SelectedPassage
import io.github.kdroidfilter.seforimlibrary.core.models.*

/**
 * Represents different events related to book content, including navigation, table of contents (TOC),
 * book tree interaction, content-specific actions, commentaries, targum, scroll events, and state management.
 * This sealed interface is used as an event model for handling various user interactions and application states
 * in the context of book content exploration.
 */
sealed interface BookContentEvent {
    // Navigation events
    data class SearchTextChanged(
        val text: String,
    ) : BookContentEvent

    data class SearchInDatabase(
        val query: String,
    ) : BookContentEvent

    data class CategorySelected(
        val category: Category,
    ) : BookContentEvent

    /** Reveals a category in the tree (expanding, never collapsing). */
    data class RevealCategory(
        val category: Category,
    ) : BookContentEvent

    /** Hands the keyboard focus back to the book text. */
    data object FocusText : BookContentEvent

    /** The tree scrolled to the revealed category. */
    data object CategoryRevealed : BookContentEvent

    data class BookSelected(
        val book: Book,
    ) : BookContentEvent

    data class BookSelectedInNewTab(
        val book: Book,
    ) : BookContentEvent

    data object ToggleBookTree : BookContentEvent

    // Search bar of the book tree pane
    data object ToggleBookTreeSearch : BookContentEvent

    data object CloseBookTreeSearch : BookContentEvent

    data class BookTreeSearchQueryChanged(
        val query: String,
    ) : BookContentEvent

    data class BookTreeSearchBookSelected(
        val bookId: Long,
    ) : BookContentEvent

    // TOC events
    data class TocEntryExpanded(
        val entry: TocEntry,
    ) : BookContentEvent

    data object ToggleToc : BookContentEvent

    // Search bar of the TOC pane
    data object ToggleTocSearch : BookContentEvent

    data object CloseTocSearch : BookContentEvent

    data class TocSearchQueryChanged(
        val query: String,
    ) : BookContentEvent

    // A TOC entry, or an alt TOC one by its negated id
    data class TocSearchEntrySelected(
        val tocId: Long,
    ) : BookContentEvent

    // Notes pane
    data object ToggleNotes : BookContentEvent

    data class NotesScrolled(
        val index: Int,
        val offset: Int,
    ) : BookContentEvent

    data class TocScrolled(
        val index: Int,
        val offset: Int,
    ) : BookContentEvent

    data class AltTocEntryExpanded(
        val entry: AltTocEntry,
    ) : BookContentEvent

    data class AltTocScrolled(
        val index: Int,
        val offset: Int,
    ) : BookContentEvent

    data class AltTocStructureSelected(
        val structure: AltTocStructure,
    ) : BookContentEvent

    data class AltTocEntrySelected(
        val entry: AltTocEntry,
    ) : BookContentEvent

    // Book tree events
    data class BookTreeScrolled(
        val index: Int,
        val offset: Int,
    ) : BookContentEvent

    // Content events
    data class LineSelected(
        val line: Line,
        val isModifierPressed: Boolean = false,
    ) : BookContentEvent

    /** A plain click on a passage of [line]: selects the line and the passage. A click outside any passage lets it go. */
    data class PassageSelected(
        val line: Line,
        val passage: SelectedPassage,
    ) : BookContentEvent

    data class LoadAndSelectLine(
        val lineId: Long,
    ) : BookContentEvent

    // Open a specific book and jump to a given line in the current tab

    /** Goes on reading at one of the places offered (see [ContentState.resumePlaces]). */
    data class ResumeReading(
        val lineId: Long,
    ) : BookContentEvent

    data object DismissResume : BookContentEvent

    data class OpenBookAtLine(
        val bookId: Long,
        val lineId: Long,
        /** Marks the lines from [lineId] to this one (see [ContentState.markedRange]). */
        val endLineId: Long? = null,
    ) : BookContentEvent

    // Open a book by its id (VM resolves Book)
    data class OpenBookById(
        val bookId: Long,
    ) : BookContentEvent

    // Open a book by its id in a new tab (VM resolves Book).
    // When [baseLineIds] is non-empty, the book is a commentator opened from the
    // commentaries pane: the VM positions the new tab at the line this commentator links to
    // for those base lines (e.g. clicking "רשב״א" on Eruvin 33 opens the Rashba at daf 33),
    // falling back to the beginning of the book when no link is found.
    data class OpenBookByIdInNewTab(
        val bookId: Long,
        val baseLineIds: List<Long> = emptyList(),
    ) : BookContentEvent

    data object ToggleCommentaries : BookContentEvent

    data object ToggleTargum : BookContentEvent

    data object ToggleShnayimMikra : BookContentEvent

    data object ToggleSources : BookContentEvent

    /** Shows or hides the pane of the places that refer to the selected line (its REFERENCE links). */
    data object ToggleReferences : BookContentEvent

    /** Shows or hides the book-details pane (in every tab: one setting). */
    data object ToggleBookDetails : BookContentEvent

    data object CycleDiacritics : BookContentEvent

    data class ContentScrolled(
        val bookId: Long,
        val anchorId: Long,
        val anchorIndex: Int,
        val scrollIndex: Int,
        val scrollOffset: Int,
    ) : BookContentEvent

    /**
     * Emitted when the content-aware scrollbar drag lands on a line that isn't currently
     * loaded in the pager window. Triggers a pager rebuild anchored on the target line.
     */
    data class ContentScrollToLineIndex(
        val lineIndex: Int,
    ) : BookContentEvent

    data object NavigateToPreviousLine : BookContentEvent

    data object NavigateToNextLine : BookContentEvent

    // Commentaries events
    data class CommentariesTabSelected(
        val index: Int,
    ) : BookContentEvent

    data class CommentariesScrolled(
        val index: Int,
        val offset: Int,
    ) : BookContentEvent

    data class CommentatorsListScrolled(
        val index: Int,
        val offset: Int,
    ) : BookContentEvent

    data class CommentaryColumnScrolled(
        val commentatorId: Long,
        val index: Int,
        val offset: Int,
        val persist: Boolean = false,
    ) : BookContentEvent

    data class CommentariesPageChanged(
        val page: Int,
    ) : BookContentEvent

    /** The commentators the commentaries pane shows on its current page (none once it goes). */
    data class CommentariesVisibleChanged(
        val commentatorIds: Set<Long>,
    ) : BookContentEvent

    data object FlushCommentariesState : BookContentEvent

    data object ToggleCommentatorsList : BookContentEvent

    data class OpenCommentaryTarget(
        val bookId: Long,
        val lineId: Long?,
    ) : BookContentEvent

    // Opens an author's page in a new tab
    data class OpenAuthor(
        val authorId: Long,
    ) : BookContentEvent

    data class SelectedCommentatorsChanged(
        val lineId: Long,
        val selectedIds: Set<Long>,
    ) : BookContentEvent

    // Targum events
    data class SelectedTargumSourcesChanged(
        val lineId: Long,
        val selectedIds: Set<Long>,
    ) : BookContentEvent

    // Scroll events
    data class ParagraphScrolled(
        val position: Int,
    ) : BookContentEvent

    data class ChapterScrolled(
        val position: Int,
    ) : BookContentEvent

    data class ChapterSelected(
        val index: Int,
    ) : BookContentEvent

    // State management
    data object SaveState : BookContentEvent
}
