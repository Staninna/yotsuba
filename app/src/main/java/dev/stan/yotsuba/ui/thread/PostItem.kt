package dev.stan.yotsuba.ui.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.PushPin
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.PostMedia
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.model.repeatingTail
import dev.stan.yotsuba.domain.text.FileSize
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.ui.components.MediaLabel
import dev.stan.yotsuba.ui.components.SaveMark
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.VideoMarks
import dev.stan.yotsuba.ui.components.sharedMedia
import dev.stan.yotsuba.ui.theme.LocalDarkTheme
import dev.stan.yotsuba.ui.theme.LocalTimestampStyle
import dev.stan.yotsuba.ui.theme.LocalYotsubaColors
import dev.stan.yotsuba.ui.theme.postTypography
import java.io.File

/**
 * Everything a post can be asked. Each handler takes the post, so one instance serves the
 * whole list and an unchanged post skips recomposition. A null handler makes that part inert.
 */
@Immutable
data class PostActions(
    val onBodyTap: (ThreadPost, BodyTap) -> Unit,
    /** A held quote or link; null for a hold on plain text. */
    val onBodyHold: ((ThreadPost, BodyTap?) -> Unit)? = null,
    val onMediaTap: (ThreadPost) -> Unit = {},
    val onMediaHold: ((ThreadPost) -> Unit)? = null,
    /** The post number of a reply was tapped, or held. */
    val onReplyTap: ((Long) -> Unit)? = null,
    val onReplyHold: ((Long) -> Unit)? = null,
    val onNumberTap: ((ThreadPost) -> Unit)? = null,
    val onPosterIdTap: ((ThreadPost) -> Unit)? = null,
    val onHold: ((ThreadPost) -> Unit)? = null,
    /** Tap anywhere that is not a control of its own. */
    val onTap: ((ThreadPost) -> Unit)? = null,
)

/** The same for every post on screen. */
@Immutable
data class PostDisplay(
    val board: Board? = null,
    val revealAll: Boolean = false,
    /** Show whole pictures rather than 4chan's small thumbnails. */
    val fullPictures: Boolean = false,
    val highlightGets: Boolean = false,
    val quoteLabels: Map<Long, String> = emptyMap(),
    /**
     * Only the thread's own list morphs its pictures into the viewer. A preview showing the
     * same post would claim the same key twice.
     */
    val shared: Boolean = false,
)

/** What a finger or a screen reader can do with a post as a whole. */
@Composable
internal fun Modifier.postGestures(post: ThreadPost, actions: PostActions): Modifier {
    val onHold = actions.onHold
    val onTap = actions.onTap
    val moreLabel = stringResource(R.string.post_actions)
    val gestures = if (onHold == null && onTap == null) Modifier else Modifier.pointerInput(post, onHold, onTap) {
        detectTapGestures(
            onTap = onTap?.let { tap -> { tap(post) } },
            onLongPress = onHold?.let { hold -> { hold(post) } },
        )
    }
    // A long press is out of reach for a screen reader, so it is an action as well.
    val spoken = if (onHold == null) Modifier else Modifier.semantics {
        customActions = listOf(CustomAccessibilityAction(moreLabel) { onHold(post); true })
    }
    return this.then(gestures).then(spoken)
}

private val CardShape = RoundedCornerShape(20.dp)

/** One post: a line of who and when, the picture, the words, who answered. A [card] lies on the page, others are flat. */
@Composable
fun PostItem(
    post: ThreadPost,
    ui: PostUiState,
    display: PostDisplay,
    actions: PostActions,
    modifier: Modifier = Modifier,
    highlight: String? = null,
    card: Boolean = false,
) {
    Column(
        modifier
            .fillMaxWidth()
            .then(if (card) Modifier.padding(horizontal = 8.dp, vertical = 3.dp) else Modifier)
            .background(postColor(post, ui, display.highlightGets, card), if (card) CardShape else RectangleShape)
            .postGestures(post, actions)
            .then(if (ui.faded) Modifier.alpha(0.4f) else Modifier)
            .padding(horizontal = if (card) 14.dp else 12.dp, vertical = if (card) 12.dp else 8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        PostHeader(post, ui, display.board, actions)
        post.subject?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = postTypography.titleMedium, fontWeight = FontWeight.SemiBold)
        }
        when (val media = post.media) {
            is PostMedia.Present -> PostPicture(post, media.item, ui, display, actions)
            is PostMedia.Deleted -> DeletedFile(media)
            null -> {}
        }
        PostWords(post, ui, display, actions, highlight)
    }
}

@Composable
internal fun DeletedFile(media: PostMedia.Deleted) = Text(
    stringResource(R.string.file_deleted, media.displayName),
    style = postTypography.labelMedium,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
)

/** What was said, and the numbers of who answered. */
@Composable
internal fun PostWords(post: ThreadPost, ui: PostUiState, display: PostDisplay, actions: PostActions, highlight: String?) {
    if (post.body.segments.isNotEmpty()) {
        PostBody(
            body = post.body,
            revealed = ui.revealedSpoilerIds,
            revealAll = display.revealAll,
            onTap = { actions.onBodyTap(post, it) },
            onHold = actions.onBodyHold?.let { hold -> { tap -> hold(post, tap) } },
            highlight = highlight,
            quoteLabels = display.quoteLabels,
        )
    }
    if (ui.backlinks.isNotEmpty() && actions.onReplyTap != null) Replies(ui.backlinks, actions.onReplyTap, actions.onReplyHold)
}

@Composable
internal fun postColor(post: ThreadPost, ui: PostUiState, highlightGets: Boolean, card: Boolean): Color {
    val scheme = MaterialTheme.colorScheme
    val repeats = if (highlightGets) repeatingTail(post.no) else 1
    val ground = if (card) scheme.surfaceContainerLow else scheme.surface
    return when {
        // A tint and not the container color, which is light in some dark themes: a post has
        // links, names and quotes in colors of their own that have to stay readable on it.
        ui.highlighted -> scheme.tertiary.copy(alpha = 0.25f).compositeOver(ground)
        repeats >= 2 -> scheme.tertiary.copy(alpha = (0.08f * (repeats - 1)).coerceAtMost(0.4f)).compositeOver(ground)
        else -> ground
    }
}

@Composable
internal fun PostHeader(post: ThreadPost, ui: PostUiState, board: Board?, actions: PostActions) {
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PostAuthor(post, ui, board, actions, Modifier.weight(1f))
        Text(
            post.no.toString(),
            style = postTypography.labelMedium,
            color = quiet,
            maxLines = 1,
            modifier = actions.onNumberTap?.let { tap -> Modifier.clickable { tap(post) } } ?: Modifier,
        )
    }
}

/** Who and when. The name gives way when it does not all fit. */
@Composable
private fun PostAuthor(post: ThreadPost, ui: PostUiState, board: Board?, actions: PostActions, modifier: Modifier) {
    Row(modifier, Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
        if (ui.sticky) Icon(Icons.Rounded.PushPin, stringResource(R.string.sticky), Modifier.size(14.dp), MaterialTheme.colorScheme.primary)
        if (ui.closed) Icon(Icons.Rounded.Lock, stringResource(R.string.closed), Modifier.size(14.dp), MaterialTheme.colorScheme.error)
        // Nearly everyone is Anonymous; saying so on every post only costs room.
        val name = listOfNotNull(post.name.takeIf { it != "Anonymous" || post.capcode != null }, post.tripcode).joinToString(" ")
        if (name.isNotEmpty()) {
            Text(
                name,
                style = postTypography.labelMedium,
                fontWeight = FontWeight.SemiBold,
                color = if (post.capcode != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                maxLines = 1,
                softWrap = false,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false),
            )
        }
        post.capcode?.let { Text("## $it", style = postTypography.labelMedium, color = MaterialTheme.colorScheme.error) }
        if (board?.userIds == true && post.posterId != null) PosterId(post, post.posterId, ui.posterIdCount, actions.onPosterIdTap)
        if ((board?.countryFlags == true || board?.boardFlags == true) && post.countryCode != null) {
            Text(
                flagEmoji(post.countryCode),
                modifier = Modifier.semantics { contentDescription = post.countryName ?: post.countryCode },
            )
        }
        val stamp = LocalTimestampStyle.current
        Text(
            TimeFormat.post(post.timeSeconds, stamp.mode, stamp.zone),
            style = postTypography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
        )
    }
}

/** The poster's ID in a colour of its own, with how often it posted. */
@Composable
private fun PosterId(post: ThreadPost, id: String, count: Int, onTap: ((ThreadPost) -> Unit)?) {
    val dark = LocalDarkTheme.current
    Text(
        if (count > 1) "$id ($count)" else id,
        style = postTypography.labelSmall,
        color = if (dark) Color.White else Color.Black,
        maxLines = 1,
        modifier = Modifier
            .clip(CircleShape)
            .background(posterIdColor(id, dark))
            .then(if (onTap != null) Modifier.clickable { onTap(post) } else Modifier)
            .padding(horizontal = 8.dp, vertical = 1.dp),
    )
}

fun posterIdColor(id: String, dark: Boolean): Color {
    val hue = (id.hashCode().toUInt() % 360u).toFloat()
    return Color.hsv(hue, if (dark) 0.45f else 0.35f, if (dark) 0.45f else 0.85f)
}

/** ISO country code to its flag: two regional indicator letters. */
fun flagEmoji(iso: String): String =
    iso.uppercase().filter { it in 'A'..'Z' }.map { 0x1F1E6 + (it - 'A') }
        .joinToString("") { String(Character.toChars(it)) }
        .ifEmpty { "🏳" }

private val MAX_HEIGHT = 420.dp
private val EXPANDED_HEIGHT = 2_000.dp
private val THUMBNAIL_HEIGHT = 170.dp

/** Larger pictures wait for a tap, whatever the connection. */
private const val FULL_PICTURE_BYTES = 8L * 1024 * 1024

/**
 * The attachment, in its own proportions so the list never jumps when bytes arrive. A still
 * picture is shown whole when the connection allows it; videos and gifs show 4chan's
 * thumbnail, which has too few pixels to be drawn any larger.
 */
@Composable
private fun PostPicture(post: ThreadPost, media: MediaItem, ui: PostUiState, display: PostDisplay, actions: PostActions) {
    val whole = media.showsWhole(ui, display)
    val height = when {
        ui.imageExpanded -> EXPANDED_HEIGHT
        whole -> MAX_HEIGHT
        else -> THUMBNAIL_HEIGHT
    }
    val ratio = media.ratio
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            Modifier
                .widthIn(max = if (ratio < 5f) height * ratio else height)
                .heightIn(max = height)
                .aspectRatio(ratio)
                .then(if (display.shared) Modifier.sharedMedia(media.thumbnailUrl) else Modifier)
                .clip(RoundedCornerShape(12.dp))
                .mediaGestures(post, actions),
        ) {
            // The preview of a file that is on Nextcloud outlives 4chan's thumbnail.
            Thumbnail(media.small(ui), media.description(), Modifier.fillMaxSize(), media.covered(ui, display), ContentScale.Fit)
            if (whole) FullPicture(media, ui)
            PictureMarks(media, ui, media.covered(ui, display))
        }
        FileLine(media)
    }
}

/** Behind its cover until someone asks. */
internal fun MediaItem.covered(ui: PostUiState, display: PostDisplay): Boolean =
    spoiler && !display.revealAll && !ui.imageSpoilerRevealed

/** The picture itself rather than a small version of it. */
internal fun MediaItem.showsWhole(ui: PostUiState, display: PostDisplay): Boolean {
    val cheap = display.fullPictures && sizeBytes <= FULL_PICTURE_BYTES
    return !isAnimated && !covered(ui, display) && (cheap || ui.copy?.path != null || ui.imageExpanded)
}

internal val MediaItem.ratio: Float
    get() = if (width > 0 && height > 0) (width.toFloat() / height).coerceIn(0.2f, 5f) else 1f

internal fun MediaItem.small(ui: PostUiState): Any? = ui.copy?.preview?.let(::File) ?: thumbnailUrl

@Composable
internal fun MediaItem.description(): String = stringResource(R.string.media_description, displayName, width, height)

@Composable
internal fun Modifier.mediaGestures(post: ThreadPost, actions: PostActions): Modifier {
    val saveLabel = stringResource(R.string.save_to_vault)
    val onHold = actions.onMediaHold
    return this
        .combinedClickable(
            onClick = { actions.onMediaTap(post) },
            onLongClick = onHold?.let { hold -> { hold(post) } },
        )
        .then(
            if (onHold == null) Modifier else Modifier.semantics {
                customActions = listOf(CustomAccessibilityAction(saveLabel) { onHold(post); true })
            },
        )
}

@Composable
internal fun FullPicture(media: MediaItem, ui: PostUiState) = AsyncImage(
    model = remember(ui.copy?.path, media.fullUrl) { ui.copy?.path?.let(::File) ?: media.fullUrl },
    contentDescription = null,
    contentScale = ContentScale.Fit,
    modifier = Modifier.fillMaxSize(),
)

@Composable
internal fun BoxScope.PictureMarks(media: MediaItem, ui: PostUiState, covered: Boolean) {
    when {
        covered -> {}
        media.isVideo -> VideoMarks(sound = media.soundUrl != null)
        media.isAnimated -> MediaLabel("GIF", Modifier.align(Alignment.BottomStart))
        media.soundUrl != null -> MediaLabel(stringResource(R.string.sound_post), Modifier.align(Alignment.BottomStart))
    }
    ui.save?.let { SaveMark(it, Modifier.align(Alignment.TopEnd)) }
}

@Composable
internal fun FileLine(media: MediaItem) = Text(
    listOfNotNull(
        media.displayName,
        FileSize.format(media.sizeBytes),
        // 4chan calls a PDF one pixel wide.
        "${media.width}×${media.height}".takeIf { media.width > 1 },
    ).joinToString(" · "),
    style = postTypography.labelSmall,
    color = MaterialTheme.colorScheme.onSurfaceVariant,
    maxLines = 1,
    overflow = TextOverflow.MiddleEllipsis,
)

/** The numbers of the posts that answer this one; each is a quote link. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Replies(replies: List<Long>, onTap: (Long) -> Unit, onHold: ((Long) -> Unit)?) {
    val label = pluralStringResource(R.plurals.replies, replies.size, replies.size)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Icon(
            Icons.AutoMirrored.Rounded.Reply, label, Modifier.size(14.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        replies.forEach { no ->
            Text(
                ">>$no",
                style = postTypography.labelMedium,
                color = LocalYotsubaColors.current.quotelink,
                modifier = Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .combinedClickable(onClick = { onTap(no) }, onLongClick = onHold?.let { hold -> { hold(no) } })
                    .padding(vertical = 2.dp),
            )
        }
    }
}
