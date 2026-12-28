package dev.stan.yotsuba.ui.viewer

import androidx.annotation.OptIn
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.media3.common.C
import androidx.media3.common.MediaItem as ExoMediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.Tracks
import androidx.media3.common.VideoSize
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import dev.stan.yotsuba.data.media.VideoCache
import java.io.File
import kotlinx.coroutines.delay

/** How often the seek bar re-reads the position while it is visible and moving. */
private const val POSITION_POLL_MS = 250L

/**
 * What a video page reads off its player, plus the few moves its controls make. The position
 * is polled, not pushed: [readPosition] refreshes it.
 */
@Stable
internal class VideoPlayback(val player: ExoPlayer, private val sound: ExoPlayer?, aspect: Float) {
    var isPlaying by mutableStateOf(false)
    var positionMs by mutableLongStateOf(0L)
    var durationMs by mutableLongStateOf(0L)
    var firstFrame by mutableStateOf(false)
    var buffering by mutableStateOf(true)
    var failed by mutableStateOf(false)

    /** Assumed until the tracks arrive, so the mute button does not flicker. */
    var hasAudio by mutableStateOf(true)

    /** A sound post always has something to mute, whatever the video's own tracks say. */
    val canMute: Boolean get() = hasAudio || sound != null
    var aspect by mutableFloatStateOf(aspect)

    fun readPosition() {
        positionMs = player.currentPosition.coerceAtLeast(0)
        durationMs = player.duration.coerceAtLeast(0)
    }

    /** The bar shows [ms] at once rather than waiting for the next poll. */
    fun seekTo(ms: Long) {
        positionMs = ms
        player.seekTo(ms)
    }

    /**
     * An edge double-tap, -1 back or +1 forward. The step depends on the duration, which is
     * unknown until the player is ready, so it is worked out per tap. Returns the jump.
     */
    fun seekBy(direction: Int, behaviour: ViewerBehaviour): Long {
        val duration = player.duration
        val step = behaviour.seekStepMillis(duration) * direction
        seekTo((player.currentPosition + step).coerceIn(0L, if (duration > 0) duration else Long.MAX_VALUE))
        return step
    }

    fun retry(play: Boolean) {
        failed = false
        buffering = true
        player.prepare()
        player.playWhenReady = play
    }
}

/** Owns the page's player and, for a sound post, the one playing its audio. */
@OptIn(UnstableApi::class)
@Composable
internal fun rememberVideoPlayback(
    page: ViewerPage,
    playing: Boolean,
    muted: Boolean,
    /** Play once and say so through [onEnded] instead of looping. */
    once: Boolean,
    onEnded: () -> Unit,
    /** Whether anything shows the position right now. */
    positionShown: Boolean,
): VideoPlayback {
    val context = LocalContext.current
    // One player per file, not per address: a save landing mid-play swaps the web address for
    // the vault's copy, and a new player there would start the video over.
    val player = remember(page.id) {
        ExoPlayer.Builder(context)
            .setMediaSourceFactory(DefaultMediaSourceFactory(VideoCache.playbackFactory(context)))
            .build()
    }
    val sound = rememberSoundPlayer(page.soundUrl)
    val playback = remember(player, sound) {
        VideoPlayback(player, sound, if (page.width > 0 && page.height > 0) page.width.toFloat() / page.height else 16f / 9f)
    }
    val uri = page.source?.let { if (it is File) it.toURI().toString() else it.toString() }
    LaunchedEffect(player, uri) {
        if (uri == null) return@LaunchedEffect
        playback.failed = false
        player.setMediaItem(ExoMediaItem.fromUri(uri), player.currentPosition.coerceAtLeast(0))
        player.prepare()
    }
    DisposableEffect(player, sound) {
        val listener = sound?.followVisual(player)
        onDispose { listener?.let(player::removeListener) }
    }
    LaunchedEffect(player, playing) { player.playWhenReady = playing }
    LaunchedEffect(player, sound, muted) {
        val volume = if (muted) 0f else 1f
        player.volume = volume
        sound?.volume = volume
    }
    LaunchedEffect(player, sound, once) {
        val mode = if (once) Player.REPEAT_MODE_OFF else Player.REPEAT_MODE_ONE
        player.repeatMode = mode
        sound?.repeatMode = mode
    }
    PauseWhenStopped(player, shouldPlay = playing)

    // One read on entry keeps a paused bar accurate; the poll runs only while it can be seen moving.
    LaunchedEffect(playback, playback.isPlaying, positionShown) {
        playback.readPosition()
        while (playback.isPlaying && positionShown) {
            delay(POSITION_POLL_MS)
            playback.readPosition()
        }
    }

    val onEndedNow by rememberUpdatedState(onEnded)
    DisposableEffect(player, playback) {
        val listener = object : Player.Listener {
            override fun onPlaybackStateChanged(state: Int) {
                playback.buffering = state == Player.STATE_BUFFERING
                if (state == Player.STATE_READY) playback.readPosition()
                if (state == Player.STATE_ENDED) onEndedNow()
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                playback.isPlaying = isPlaying
            }

            override fun onPlayerError(error: PlaybackException) {
                playback.failed = true
                playback.buffering = false
            }

            override fun onVideoSizeChanged(size: VideoSize) {
                if (size.width > 0 && size.height > 0) playback.aspect = size.width * size.pixelWidthHeightRatio / size.height
            }

            override fun onRenderedFirstFrame() {
                playback.firstFrame = true
            }

            override fun onTracksChanged(tracks: Tracks) {
                tracks.hasAudio()?.let { playback.hasAudio = it }
            }
        }
        player.addListener(listener)
        player.currentTracks.hasAudio()?.let { playback.hasAudio = it }
        playback.isPlaying = player.isPlaying
        onDispose { player.removeListener(listener) }
    }
    DisposableEffect(player) { onDispose { player.release() } }
    return playback
}

/** Null while the player has not read any tracks, which is not the same as having no audio. */
private fun Tracks.hasAudio(): Boolean? = if (groups.isEmpty()) null else groups.any { it.type == C.TRACK_TYPE_AUDIO }
