package dev.stan.yotsuba.ui.viewer

import androidx.annotation.OptIn
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeMute
import androidx.compose.material.icons.automirrored.rounded.VolumeOff
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.BrokenImage
import androidx.compose.material.icons.rounded.CloudOff
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Pause
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.VideocamOff
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.compose.PlayerSurface
import androidx.media3.ui.compose.SURFACE_TYPE_TEXTURE_VIEW
import coil3.compose.AsyncImage
import coil3.request.ImageRequest
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.cloud.CloudError
import dev.stan.yotsuba.domain.text.FileSize
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.ui.components.FilledTonalButton
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.message
import dev.stan.yotsuba.ui.components.sharedMedia
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import me.saket.telephoto.zoomable.DoubleClickToZoomListener
import me.saket.telephoto.zoomable.ZoomSpec
import me.saket.telephoto.zoomable.ZoomableState
import me.saket.telephoto.zoomable.coil3.ZoomableAsyncImage
import me.saket.telephoto.zoomable.rememberZoomableImageState
import me.saket.telephoto.zoomable.rememberZoomableState
import me.saket.telephoto.zoomable.zoomable

/** Telephoto's own 2x is too tight for the small print in a screenshot. */
private val zoom = ZoomSpec(maxZoomFactor = 5f)

/** Room the toolbar takes at the bottom of the screen, which the seek bar stays above. */
internal val TOOLBAR_SPACE = 84.dp

/**
 * A picture to zoom. The thumbnail sits underneath, so a swipe never lands on black, and is
 * what the opening and closing animation morphs.
 */
@Composable
internal fun ImagePage(
    page: ViewerPage,
    selected: Boolean,
    playing: Boolean,
    muted: Boolean,
    /** Data saver on a metered connection: the full picture waits for a tap. */
    holdBack: Boolean,
    bring: suspend (ViewerPage) -> CloudError?,
    onTap: () -> Unit,
    onHold: () -> Unit,
) {
    val context = LocalContext.current
    val state = rememberZoomableImageState(rememberZoomableState(zoomSpec = zoom))
    SoundTrack(page.soundUrl, playWhenReady = selected && playing, muted = muted)
    var asked by remember(page.id) { mutableStateOf(false) }
    val waiting = holdBack && !asked && page.file == null
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        AsyncImage(
            model = page.thumbnail,
            contentDescription = null,
            contentScale = ContentScale.Fit,
            modifier = Modifier.fitted(page).sharedMedia(page.sharedKey.takeIf { selected }),
        )
        when {
            page.inCloud -> FromCloud(page, selected, holdBack, bring, onTap)
            page.source == null -> NotHere(onTap)
            waiting -> Box(
                Modifier.fillMaxSize().combinedClickable(onClick = onTap, onLongClick = onHold),
                contentAlignment = Alignment.Center,
            ) { LoadButton(page) { asked = true } }
            else -> {
                var tries by remember(page.source) { mutableIntStateOf(0) }
                var failed by remember(page.source, tries) { mutableStateOf(false) }
                ZoomableAsyncImage(
                    model = remember(page.source, tries) {
                        ImageRequest.Builder(context).data(page.source).listener(onError = { _, _ -> failed = true }).build()
                    },
                    contentDescription = page.name + page.ext,
                    state = state,
                    onClick = { onTap() },
                    onLongClick = { onHold() },
                    modifier = Modifier.fillMaxSize(),
                )
                if (failed) Failed(stringResource(R.string.picture_failed), Icons.Rounded.BrokenImage) { tries++ }
            }
        }
    }
}

/** The page's own shape, so the morph ends exactly where the picture will be. */
private fun Modifier.fitted(page: ViewerPage): Modifier =
    if (page.width > 0 && page.height > 0) aspectRatio(page.width.toFloat() / page.height) else fillMaxSize()

@Composable
private fun LoadButton(page: ViewerPage, onClick: () -> Unit) = FilledTonalButton(onClick) {
    Icon(Icons.Rounded.Download, null, Modifier.padding(end = 8.dp).size(18.dp))
    Text(stringResource(R.string.load_size, FileSize.format(page.sizeBytes)))
}

/**
 * Over the preview of a file that only Nextcloud has: fetches it once the page is on screen.
 * The page changes by itself when the file is there, so all this has to show is the waiting
 * and what went wrong.
 */
@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun FromCloud(page: ViewerPage, selected: Boolean, holdBack: Boolean, bring: suspend (ViewerPage) -> CloudError?, onTap: () -> Unit) {
    var asked by remember(page.id) { mutableStateOf(false) }
    var tries by remember(page.id) { mutableIntStateOf(0) }
    var problem by remember(page.id) { mutableStateOf<CloudError?>(null) }
    val fetching = selected && (asked || !holdBack)
    LaunchedEffect(page.id, tries, fetching) {
        if (!fetching) return@LaunchedEffect
        problem = null
        problem = bring(page)
    }
    Box(Modifier.fillMaxSize().combinedClickable(onClick = onTap), contentAlignment = Alignment.Center) {
        val failed = problem
        when {
            failed != null -> Failed(stringResource(failed.message), Icons.Rounded.CloudOff) { tries++ }
            fetching -> ContainedLoadingIndicator(Modifier.size(64.dp))
            holdBack -> LoadButton(page) { asked = true }
        }
    }
}

/** What went wrong and a way to try again, readable over whatever preview is behind it. */
@Composable
private fun Failed(text: String, icon: ImageVector, onRetry: () -> Unit) = Column(
    Modifier.padding(32.dp).clip(RoundedCornerShape(28.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(24.dp),
    Arrangement.spacedBy(12.dp),
    Alignment.CenterHorizontally,
) {
    Icon(icon, null, tint = Color.White)
    Text(text, color = Color.White, textAlign = TextAlign.Center)
    FilledTonalButton(onRetry) { Text(stringResource(R.string.retry)) }
}

/** A vault file without an address to fetch it from. */
@Composable
private fun NotHere(onTap: () -> Unit) = Column(
    Modifier.fillMaxSize().combinedClickable(onClick = onTap).padding(32.dp),
    verticalArrangement = Arrangement.Center,
    horizontalAlignment = Alignment.CenterHorizontally,
) {
    Icon(Icons.Rounded.CloudOff, null, tint = Color.White)
    Text(stringResource(R.string.not_on_phone), color = Color.White, textAlign = TextAlign.Center)
}

/** Share of the width on either side where a double tap seeks rather than zooms. */
private const val EDGE = 0.3f
private const val SEEK_HINT_MS = 700L

/** A video that loops, or plays once while the feed advances by itself. It letterboxes, never crops. */
@OptIn(UnstableApi::class)
@kotlin.OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun VideoPage(
    page: ViewerPage,
    feed: MediaFeedState,
    selected: Boolean,
    behaviour: ViewerBehaviour,
    once: Boolean,
    holdBack: Boolean,
    bring: suspend (ViewerPage) -> CloudError?,
    onEnded: () -> Unit,
    onHold: () -> Unit,
    chrome: Boolean,
) {
    val playing = selected && feed.playbackOn
    val playback = rememberVideoPlayback(
        page = page,
        playing = playing,
        muted = ViewerChoices.muted,
        once = once,
        onEnded = { if (selected && once) onEnded() },
        positionShown = chrome && selected,
    )
    var width by remember { mutableIntStateOf(0) }
    // The last edge jump, shown for a moment; 0 while there is nothing to show.
    var jumped by remember { mutableLongStateOf(0L) }
    LaunchedEffect(jumped) {
        if (jumped != 0L) {
            delay(SEEK_HINT_MS)
            jumped = 0L
        }
    }
    val state = rememberZoomableState(zoomSpec = zoom)
    val doubleClick = remember(behaviour, width, playback) {
        val cycle = DoubleClickToZoomListener.cycle()
        if (behaviour.doubleTapSeek && width > 0) EdgeSeek(width, cycle) { jumped = playback.seekBy(it, behaviour) } else cycle
    }
    Box(Modifier.fillMaxSize().onSizeChanged { width = it.width }, contentAlignment = Alignment.Center) {
        Box(
            Modifier.matchParentSize().zoomable(
                state,
                onClick = { feed.toggleChrome() },
                onLongClick = { onHold() },
                onDoubleClick = doubleClick,
            ),
            contentAlignment = Alignment.Center,
        ) {
            // A texture, since the default surface does not draw scaled. It fades in over the
            // thumbnail, which stays for the way back.
            val alpha by animateFloatAsState(if (playback.firstFrame) 1f else 0f, label = "first frame")
            AsyncImage(
                model = page.thumbnail,
                contentDescription = null,
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .aspectRatio(playback.aspect)
                    .sharedMedia(page.sharedKey.takeIf { selected })
                    .zIndex(if (playback.firstFrame) -1f else 0f),
            )
            PlayerSurface(
                player = playback.player,
                surfaceType = SURFACE_TYPE_TEXTURE_VIEW,
                modifier = Modifier.aspectRatio(playback.aspect).graphicsLayer { this.alpha = alpha },
            )
        }
        if (jumped != 0L) {
            Text(
                seekLabel(jumped),
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
                modifier = Modifier.align(if (jumped > 0) Alignment.CenterEnd else Alignment.CenterStart).padding(horizontal = 48.dp),
            )
        }
        when {
            page.inCloud -> FromCloud(page, selected, holdBack, bring, feed::toggleChrome)
            page.source == null -> NotHere(feed::toggleChrome)
            playback.failed -> Failed(stringResource(R.string.video_failed), Icons.Rounded.VideocamOff) { playback.retry(playing) }
            // Only once playing has been asked for: a video that waits for a tap is not loading.
            playing && (!playback.firstFrame || playback.buffering) -> LoadingIndicator(Modifier.size(56.dp))
        }
        AnimatedVisibility(
            chrome && selected && page.source != null,
            enter = fadeIn(MaterialTheme.motionScheme.fastEffectsSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) { SeekBar(playback, feed) }
    }
}

@Composable
private fun SeekBar(playback: VideoPlayback, feed: MediaFeedState) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .navigationBarsPadding()
        .padding(start = 12.dp, end = 12.dp, bottom = TOOLBAR_SPACE)
        .fillMaxWidth()
        .clip(CircleShape)
        .background(Color.Black.copy(alpha = 0.6f))
        .notifyOnPress(feed::touchChrome)
        .padding(horizontal = 4.dp),
) {
    IconButton(onClick = { feed.playbackOn = !feed.playbackOn }) {
        Icon(
            if (playback.isPlaying) Icons.Rounded.Pause else Icons.Rounded.PlayArrow,
            stringResource(if (playback.isPlaying) R.string.media_pause else R.string.media_play),
            tint = Color.White,
        )
    }
    val duration = playback.durationMs
    // While a finger is down the bar shows where it is, and the one seek comes on release: a
    // seek per frame made the player decode a keyframe per pixel.
    var dragged by remember { mutableStateOf<Long?>(null) }
    val shown = dragged ?: playback.positionMs
    Text(TimeFormat.duration(shown), color = Color.White, style = MaterialTheme.typography.labelMedium)
    Slider(
        value = if (duration > 0) (shown.toFloat() / duration).coerceIn(0f, 1f) else 0f,
        onValueChange = {
            feed.scrubbing = true
            if (duration > 0) dragged = (it * duration).toLong()
        },
        onValueChangeFinished = {
            dragged?.let(playback::seekTo)
            dragged = null
            feed.scrubbing = false
        },
        colors = SliderDefaults.colors(inactiveTrackColor = Color.White.copy(alpha = 0.3f)),
        modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
    )
    Text(TimeFormat.duration(duration), color = Color.White, style = MaterialTheme.typography.labelMedium)
    // A silent video has nothing to unmute; the button says so instead of doing nothing.
    val muted = ViewerChoices.muted
    IconButton(onClick = { ViewerChoices.muted = !muted }, enabled = playback.canMute) {
        val (icon, label) = when {
            !playback.canMute -> Icons.AutoMirrored.Rounded.VolumeMute to R.string.no_sound
            muted -> Icons.AutoMirrored.Rounded.VolumeOff to R.string.unmute
            else -> Icons.AutoMirrored.Rounded.VolumeUp to R.string.mute
        }
        Icon(icon, stringResource(label), tint = Color.White.copy(alpha = if (playback.canMute) 1f else 0.4f))
    }
}

/** A double tap near either edge seeks; the middle keeps the zoom. */
private class EdgeSeek(private val width: Int, private val zoom: DoubleClickToZoomListener, private val onSeek: (Int) -> Unit) : DoubleClickToZoomListener {
    override suspend fun onDoubleClick(state: ZoomableState, centroid: Offset) = when {
        centroid.x < width * EDGE -> onSeek(-1)
        centroid.x > width * (1 - EDGE) -> onSeek(1)
        else -> zoom.onDoubleClick(state, centroid)
    }
}

/** "+10 s", or "+0.5 s" once a short clip has scaled the jump down. */
internal fun seekLabel(deltaMs: Long): String {
    val seconds = abs(deltaMs) / 1000f
    val amount = if (seconds >= 1f) seconds.roundToInt().toString() else ((seconds * 10).roundToInt() / 10f).toString()
    return (if (deltaMs > 0) "+" else "−") + amount + " s"
}
