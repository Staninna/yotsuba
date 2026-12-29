package dev.stan.yotsuba.ui.thread

import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import dev.stan.yotsuba.domain.model.PostAnnotation
import dev.stan.yotsuba.domain.model.PostSegment
import dev.stan.yotsuba.domain.model.PostStyle
import dev.stan.yotsuba.domain.model.PostText
import dev.stan.yotsuba.domain.text.withLinks
import dev.stan.yotsuba.ui.theme.LocalYotsubaColors
import dev.stan.yotsuba.ui.theme.YotsubaColors
import dev.stan.yotsuba.ui.theme.postTypography

/** What was touched in a post's text. */
sealed interface BodyTap {
    data class Quote(val postNo: Long) : BodyTap
    data class CrossThread(val board: String, val threadNo: Long, val postNo: Long?) : BodyTap

    /** A `>>123` 4chan pruned; a saved or archived copy may still have it. */
    data class Deadlink(val postNo: Long) : BodyTap
    data class Link(val url: String) : BodyTap
    data class Spoiler(val id: Int) : BodyTap
}

/** [onHold] gets the quote or link under the finger, or null for plain text. */
@Composable
fun PostBody(
    body: PostText,
    revealed: Set<Int>,
    revealAll: Boolean,
    onTap: (BodyTap) -> Unit,
    onHold: ((BodyTap?) -> Unit)?,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    quoteLabels: Map<Long, String> = emptyMap(),
) {
    val colors = LocalYotsubaColors.current
    val scheme = MaterialTheme.colorScheme
    // The listeners read the latest handler, so the text need not be rebuilt when it changes.
    val tapNow = rememberUpdatedState(onTap)
    val holdNow = rememberUpdatedState(onHold)
    val built = remember(body, revealed, revealAll, highlight, quoteLabels, colors, scheme) {
        build(body, revealed, revealAll, highlight, quoteLabels, colors, scheme) { tapNow.value(it) }
    }
    var layout by remember { mutableStateOf<TextLayoutResult?>(null) }
    Text(
        text = built.text,
        style = postTypography.bodyMedium,
        color = scheme.onSurface,
        onTextLayout = { layout = it },
        modifier = if (onHold == null) modifier else modifier.pointerInput(built) {
            detectTapGestures(onLongPress = { at ->
                val offset = layout?.getOffsetForPosition(at)
                holdNow.value?.invoke(built.taps.firstOrNull { offset != null && offset in it.first }?.second)
            })
        },
    )
}

private class BuiltBody(val text: AnnotatedString, val taps: List<Pair<IntRange, BodyTap>>)

private fun build(
    body: PostText,
    revealed: Set<Int>,
    revealAll: Boolean,
    highlight: String?,
    quoteLabels: Map<Long, String>,
    colors: YotsubaColors,
    scheme: ColorScheme,
    onTap: (BodyTap) -> Unit,
): BuiltBody {
    val taps = mutableListOf<Pair<IntRange, BodyTap>>()
    val text = buildAnnotatedString {
        body.withLinks().segments.forEach { seg ->
            val hidden = seg.spoilerId != null && !revealAll && seg.spoilerId !in revealed
            val style = styleOf(seg, hidden, colors, scheme)
            val label = (seg.annotation as? PostAnnotation.QuotelinkSameThread)?.takeUnless { hidden }?.let { quoteLabels[it.postNo] }
            val shown = if (label == null) seg.text else "${seg.text} ($label)"
            val tap = tapOf(seg, hidden)
            if (tap == null) {
                withStyle(style) { append(shown) }
            } else {
                taps += (length until length + shown.length) to tap
                withLink(LinkAnnotation.Clickable(shown, TextLinkStyles(style)) { onTap(tap) }) { append(shown) }
            }
        }
    }
    val style = SpanStyle(color = scheme.onTertiaryContainer, background = scheme.tertiaryContainer)
    val marked = if (highlight.isNullOrBlank()) text else mark(text, highlight, style)
    return BuiltBody(marked, taps)
}

private fun tapOf(seg: PostSegment, hidden: Boolean): BodyTap? {
    // A hidden spoiler opens first, also when it wraps a link.
    if (hidden) return seg.spoilerId?.let { BodyTap.Spoiler(it) }
    return when (val a = seg.annotation) {
        is PostAnnotation.QuotelinkSameThread -> BodyTap.Quote(a.postNo)
        is PostAnnotation.QuotelinkCrossThread -> BodyTap.CrossThread(a.board, a.threadNo, a.postNo)
        is PostAnnotation.Link -> BodyTap.Link(a.url)
        is PostAnnotation.Deadlink -> a.postNo?.let { BodyTap.Deadlink(it) }
        is PostAnnotation.Spoiler, null -> null
    }
}

private fun styleOf(seg: PostSegment, hidden: Boolean, colors: YotsubaColors, scheme: ColorScheme): SpanStyle {
    if (hidden) return SpanStyle(color = colors.spoiler, background = colors.spoiler)
    val mono = seg.styles.any { it == PostStyle.CODE || it == PostStyle.SJIS || it == PostStyle.MATH }
    val color = when {
        seg.annotation is PostAnnotation.QuotelinkSameThread || seg.annotation is PostAnnotation.QuotelinkCrossThread -> colors.quotelink
        seg.annotation is PostAnnotation.Link -> scheme.primary
        PostStyle.DEADLINK in seg.styles -> colors.dead
        PostStyle.GREENTEXT in seg.styles -> colors.greentext
        else -> Color.Unspecified
    }
    return SpanStyle(
        color = color,
        fontWeight = if (PostStyle.BOLD in seg.styles) FontWeight.Bold else null,
        fontStyle = if (PostStyle.ITALIC in seg.styles) FontStyle.Italic else null,
        fontFamily = if (mono) FontFamily.Monospace else null,
        background = if (mono || seg.spoilerId != null) scheme.surfaceContainerHighest else Color.Unspecified,
        textDecoration = when {
            PostStyle.DEADLINK in seg.styles -> TextDecoration.LineThrough
            PostStyle.UNDERLINE in seg.styles || seg.annotation is PostAnnotation.Link -> TextDecoration.Underline
            else -> null
        },
    )
}

/** Paints every occurrence of [query], ignoring case. */
private fun mark(source: AnnotatedString, query: String, style: SpanStyle): AnnotatedString {
    val builder = AnnotatedString.Builder(source)
    var at = source.text.indexOf(query, ignoreCase = true)
    while (at >= 0) {
        builder.addStyle(style, at, at + query.length)
        at = source.text.indexOf(query, at + query.length, ignoreCase = true)
    }
    return builder.toAnnotatedString()
}
