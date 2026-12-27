package dev.stan.yotsuba.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.DownloadDone
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.VisibilityOff
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.stan.yotsuba.R
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.ui.theme.LocalReduceMotion
import dev.stan.yotsuba.ui.theme.LocalYotsubaColors

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalSharedTransitionScope = compositionLocalOf<SharedTransitionScope?> { null }
val LocalAnimatedVisibilityScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * One end of a thumbnail-to-viewer transition; both ends carry the same [key]. Does nothing
 * outside the nav host or with motion turned off.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
@Composable
fun Modifier.sharedMedia(key: String?): Modifier {
    val shared = LocalSharedTransitionScope.current ?: return this
    val visibility = LocalAnimatedVisibilityScope.current ?: return this
    if (key == null || LocalReduceMotion.current) return this
    return with(shared) {
        sharedBounds(
            sharedContentState = rememberSharedContentState(key),
            animatedVisibilityScope = visibility,
            resizeMode = SharedTransitionScope.ResizeMode.scaleToBounds(ContentScale.Fit),
        )
    }
}

/** A cropped picture on a neutral ground, or a cover over it while it is spoilered. */
@Composable
fun Thumbnail(
    model: Any?,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    spoilered: Boolean = false,
    contentScale: ContentScale = ContentScale.Crop,
) {
    Box(modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest), contentAlignment = Alignment.Center) {
        if (spoilered) {
            Icon(
                Icons.Rounded.VisibilityOff,
                stringResource(R.string.spoiler_image),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        } else if (model != null) {
            AsyncImage(model, contentDescription, Modifier.fillMaxSize(), contentScale = contentScale)
        }
    }
}

private val scrim = Color.Black.copy(alpha = 0.6f)

/** What a tile says about a video: play, sound, length. */
@Composable
fun BoxScope.VideoMarks(durationMs: Long? = null, sound: Boolean = false, large: Boolean = false) {
    Icon(
        Icons.Rounded.PlayArrow, null, tint = Color.White,
        modifier = Modifier.align(Alignment.Center).background(scrim, CircleShape).padding(6.dp).size(if (large) 36.dp else 20.dp),
    )
    if (sound) {
        Icon(
            Icons.AutoMirrored.Rounded.VolumeUp, stringResource(R.string.has_sound), tint = Color.White,
            modifier = Modifier.align(Alignment.BottomStart).padding(4.dp).background(scrim, CircleShape).padding(3.dp).size(12.dp),
        )
    }
    if (durationMs != null) MediaLabel(TimeFormat.duration(durationMs), Modifier.align(Alignment.BottomEnd))
}

/** A few words on a dark pill over a picture. */
@Composable
fun MediaLabel(text: String, modifier: Modifier = Modifier) = Text(
    text,
    style = MaterialTheme.typography.labelSmall,
    color = Color.White,
    maxLines = 1,
    modifier = modifier.padding(4.dp).background(scrim, CircleShape).padding(horizontal = 6.dp, vertical = 1.dp),
)

/** Where a file stands on its way into the vault. */
@Composable
fun SaveMark(state: SaveState, modifier: Modifier = Modifier) {
    val colors = LocalYotsubaColors.current
    Box(modifier.padding(4.dp).background(scrim, CircleShape).padding(3.dp), contentAlignment = Alignment.Center) {
        val size = Modifier.size(14.dp)
        when (state) {
            SaveState.SAVED -> Icon(Icons.Rounded.DownloadDone, stringResource(R.string.saved), size, colors.saved)
            SaveState.QUEUED -> Icon(Icons.Rounded.Schedule, stringResource(R.string.save_queued), size, Color.White)
            SaveState.DOWNLOADING -> CircularProgressIndicator(size, color = Color.White, strokeWidth = 2.dp)
            SaveState.FAILED -> Icon(Icons.Rounded.ErrorOutline, stringResource(R.string.save_failed), size, colors.failed)
        }
    }
}
