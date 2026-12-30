package io.github.kdroidfilter.seforim.htmlparser

import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.BaselineShift
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.sp

/**
 * Builds an [InlineTextContent] for an image element. Platform-specific since decoding raw
 * image bytes into a Compose `ImageBitmap` requires platform APIs (Skia on JVM, etc.).
 */
typealias HtmlImageContentBuilder = (element: ParsedHtmlElement, id: String) -> InlineTextContent?

/**
 * Unified HTML -> AnnotatedString rendering used by BookContentView, LineCommentsView, and LineTargumView.
 * It relies on HtmlParser to produce ParsedHtmlElement and then applies consistent styling rules.
 *
 * @param showFootnotes If true, footnote content is displayed inline (smaller, gray, italic).
 *                      If false, footnote content is hidden.
 * @param footnoteMarkerColor Color for footnote markers (default: blue)
 * @param footnoteContentColor Color for footnote content (default: gray)
 *
 * TODO: Footnotes handling needs improvement. Current implementation hides markers because they're not clickable.
 *       Options to consider:
 *       1. Make footnote markers clickable to show content in a popup/tooltip
 *       2. Extract footnotes to separate books with links at database generation level
 *       See: https://github.com/kdroidFilter/SeforimApp - footnotes issue
 */
private val htmlParser = HtmlParser()

/**
 * A citation link is told by its color, underlined only under the pointer: Compose draws an underline at the font's
 * underline position, which can't be lowered and crosses the vowels below the letters.
 */
private fun refLinkStyles(color: Color) =
    TextLinkStyles(
        style = SpanStyle(color = color),
        hoveredStyle = SpanStyle(color = color, textDecoration = TextDecoration.Underline),
    )

/**
 * The text [buildAnnotatedFromHtml] produces with its defaults (footnote markers hidden, their
 * content shown, no images), without building any style: for matching text, not showing it.
 */
fun plainTextFromHtml(html: String): String =
    buildString {
        for (e in htmlParser.parse(html)) {
            when {
                e.isLineBreak -> append("\n")
                e.isImage || e.text.isBlank() -> Unit
                // A hidden marker leaves a space so its neighbours don't collapse
                e.isFootnoteMarker -> if (isNotEmpty() && !endsWith(" ")) append(" ")
                else -> append(e.text)
            }
        }
    }

/**
 * Tag of the string annotations [buildAnnotatedFromHtml] puts on each passage commentaries attach to: from one anchor
 * to the next. Read them with [commentAnchorsOf].
 */
const val COMMENT_SEGMENT_TAG: String = "comment-segment"

private const val ANCHOR_SEPARATOR = '\u001E'
private const val ORDER_SEPARATOR = '\u001F'

/** The anchors of a [COMMENT_SEGMENT_TAG] annotation's value. */
fun commentAnchorsOf(annotationValue: String): List<CommentAnchor> =
    annotationValue.split(ANCHOR_SEPARATOR).mapNotNull { anchor ->
        val commentator = anchor.substringBefore(ORDER_SEPARATOR)
        anchor.substringAfter(ORDER_SEPARATOR, "").toIntOrNull()?.let { CommentAnchor(commentator, it) }
    }

// Each passage runs from its anchors (several commentaries often share a spot) to the next ones. The anchors come in
// text order, so one pass groups them.
private fun AnnotatedString.Builder.addCommentSegments(anchors: List<Pair<Int, CommentAnchor>>) {
    val value = StringBuilder()
    var i = 0
    while (i < anchors.size) {
        val start = anchors[i].first
        value.setLength(0)
        while (i < anchors.size && anchors[i].first == start) {
            if (value.isNotEmpty()) value.append(ANCHOR_SEPARATOR)
            value.append(anchors[i].second.commentator).append(ORDER_SEPARATOR).append(anchors[i].second.order)
            i++
        }
        val end = if (i < anchors.size) anchors[i].first else length
        if (start < end) addStringAnnotation(COMMENT_SEGMENT_TAG, value.toString(), start, end)
    }
}

fun buildAnnotatedFromHtml(
    html: String,
    baseTextSize: Float,
    boldScale: Float = 1f,
    boldColor: Color? = null,
    showFootnoteMarkers: Boolean = false,
    showFootnoteContent: Boolean = true,
    footnoteMarkerColor: Color = Color(0xFF1976D2),
    footnoteContentColor: Color = Color.Unspecified,
    linkColor: Color = footnoteMarkerColor,
    inlineContent: MutableMap<String, InlineTextContent>? = null,
    imageContentBuilder: HtmlImageContentBuilder? = null,
    // The commentators whose anchors become passages ([COMMENT_SEGMENT_TAG]); none by default, which costs nothing
    anchorCommentators: Set<String> = emptySet(),
): AnnotatedString {
    val parsedElements = htmlParser.parse(html, anchorCommentators)

    // Optimization: we only add styles if necessary
    val headerSizes =
        floatArrayOf(
            baseTextSize * 1.6f, // h1
            baseTextSize * 1.45f, // h2
            baseTextSize * 1.35f, // h3
            baseTextSize * 1.25f, // h4
            baseTextSize, // h5
            baseTextSize, // h6
        )
    val defaultSize = baseTextSize
    val effectiveBoldScale = if (boldScale < 1f) 1f else boldScale

    val linkStyles by lazy { refLinkStyles(linkColor) }

    return buildAnnotatedString {
        var imageIndex = 0
        val anchors = mutableListOf<Pair<Int, CommentAnchor>>()
        parsedElements.forEach { e ->
            if (e.isLineBreak) {
                append("\n")
                return@forEach
            }

            if (e.isImage) {
                val sink = inlineContent
                val builder = imageContentBuilder
                if (sink != null && builder != null) {
                    val id = "img_${imageIndex++}"
                    val content = builder(e, id)
                    if (content != null) {
                        sink[id] = content
                        appendInlineContent(id, INLINE_IMAGE_PLACEHOLDER)
                    }
                }
                // Without a renderer we silently drop the image (current behaviour preserved for callers not wiring images).
                return@forEach
            }

            if (e.text.isBlank()) return@forEach

            // Skip footnote markers if showFootnoteMarkers is false
            if (e.isFootnoteMarker && !showFootnoteMarkers) {
                // Add space to prevent text from collapsing when marker is hidden
                if (length > 0 && !this.toAnnotatedString().text.endsWith(" ")) {
                    append(" ")
                }
                return@forEach
            }

            // Skip footnote content if showFootnoteContent is false
            if (e.isFootnoteContent && !showFootnoteContent) {
                return@forEach
            }

            val start = length
            append(e.text)
            val end = length
            e.anchors.forEach { (offset, anchor) -> anchors += start + offset to anchor }

            // Citation link, opened through LocalUriHandler. The surrounding spaces stay outside the link.
            e.href?.let { href ->
                val linkStart = start + (e.text.length - e.text.trimStart().length)
                val linkEnd = end - (e.text.length - e.text.trimEnd().length)
                if (linkStart < linkEnd) addLink(LinkAnnotation.Url(href, linkStyles), linkStart, linkEnd)
            }

            // Handle footnote marker styling (superscript, colored)
            if (e.isFootnoteMarker) {
                addStyle(
                    SpanStyle(
                        color = footnoteMarkerColor,
                        fontSize = (defaultSize * 0.7f).sp,
                        fontWeight = FontWeight.Bold,
                        baselineShift = BaselineShift.Superscript,
                    ),
                    start,
                    end,
                )
                // Add a thin space after footnote marker for visual separation
                append("\u2009") // Thin space character
                return@forEach
            }

            // Handle footnote content styling (smaller, italic, optionally colored)
            if (e.isFootnoteContent) {
                val footnoteStyle =
                    if (footnoteContentColor != Color.Unspecified) {
                        SpanStyle(
                            color = footnoteContentColor,
                            fontSize = (defaultSize * 0.75f).sp,
                            fontStyle = FontStyle.Italic,
                        )
                    } else {
                        SpanStyle(
                            fontSize = (defaultSize * 0.75f).sp,
                            fontStyle = FontStyle.Italic,
                        )
                    }
                addStyle(footnoteStyle, start, end)
                return@forEach
            }

            // Optimization: we only add styles if necessary
            if (e.isBold) {
                val boldStyle =
                    if (boldColor != null) {
                        SpanStyle(fontWeight = FontWeight.Bold, color = boldColor)
                    } else {
                        SpanStyle(fontWeight = FontWeight.Bold)
                    }
                addStyle(boldStyle, start, end)
            } else if (e.isHeader) {
                // Not the bold color: that one marks words of the text (a dibur hamatchil), not its headings
                addStyle(SpanStyle(fontWeight = FontWeight.Bold), start, end)
            }
            if (e.isItalic) {
                addStyle(SpanStyle(fontStyle = FontStyle.Italic), start, end)
            }

            // Optimized font size calculation
            val baseSize =
                when {
                    e.headerLevel != null && e.headerLevel in 1..6 -> {
                        headerSizes[e.headerLevel - 1]
                    }
                    e.isSmall -> defaultSize * 0.85f // Small text (הגה) is 85% of base size
                    else -> defaultSize
                }
            val fontSize =
                if (!e.isHeader && e.isBold) {
                    (baseSize * effectiveBoldScale).sp
                } else {
                    baseSize.sp
                }
            addStyle(SpanStyle(fontSize = fontSize), start, end)
        }
        if (anchors.isNotEmpty()) addCommentSegments(anchors)
    }
}
