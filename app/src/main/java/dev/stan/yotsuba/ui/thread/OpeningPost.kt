package dev.stan.yotsuba.ui.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.PostMedia
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.sharedMedia

/** The post a thread is about, as the head of its page: the picture from edge to edge, then a large title. */
@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun OpeningPost(post: ThreadPost, ui: PostUiState, display: PostDisplay, actions: PostActions, highlight: String? = null) = Column(
    Modifier
        .fillMaxWidth()
        .background(postColor(post, ui, display.highlightGets, card = false))
        .postGestures(post, actions)
        .padding(bottom = 16.dp),
    verticalArrangement = Arrangement.spacedBy(12.dp),
) {
    val media = post.media
    if (media is PostMedia.Present) HeadPicture(post, media.item, ui, display, actions)
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        post.subject?.takeIf { it.isNotBlank() }?.let {
            Text(it, style = MaterialTheme.typography.headlineSmallEmphasized, modifier = Modifier.semantics { heading() })
        }
        PostHeader(post, ui, display.board, actions)
        when (media) {
            is PostMedia.Present -> FileLine(media.item)
            is PostMedia.Deleted -> DeletedFile(media)
            null -> {}
        }
        PostWords(post, ui, display, actions, highlight)
    }
}

/** A tall picture gets a square, with room at its sides; a wide one a strip. */
private const val TALLEST = 1f
private const val WIDEST = 2.4f

/** Of 4chan's thumbnail, which has no pixels for more. */
private val SMALL_HEIGHT = 220.dp

/**
 * The whole picture on a blurred, larger version of itself, so any shape of picture fills the
 * width without losing a part of it.
 */
@Composable
private fun HeadPicture(post: ThreadPost, media: MediaItem, ui: PostUiState, display: PostDisplay, actions: PostActions) {
    val covered = media.covered(ui, display)
    val whole = media.showsWhole(ui, display)
    val frame = if (ui.imageExpanded) media.ratio else media.ratio.coerceIn(TALLEST, WIDEST)
    Box(
        Modifier
            .fillMaxWidth()
            .then(if (whole || covered) Modifier.aspectRatio(frame) else Modifier)
            .clip(RoundedCornerShape(bottomStart = 28.dp, bottomEnd = 28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHighest)
            .mediaGestures(post, actions),
        contentAlignment = Alignment.Center,
    ) {
        if (!covered) {
            AsyncImage(
                media.small(ui), null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().blur(32.dp).alpha(0.55f),
            )
        }
        Box(
            Modifier
                .then(if (whole || covered) Modifier.fillMaxSize() else Modifier.heightIn(max = SMALL_HEIGHT))
                .aspectRatio(media.ratio, matchHeightConstraintsFirst = media.ratio < frame || !whole)
                .then(if (display.shared) Modifier.sharedMedia(media.thumbnailUrl) else Modifier),
        ) {
            if (covered) {
                Thumbnail(null, media.description(), Modifier.fillMaxSize(), spoilered = true)
            } else {
                AsyncImage(media.small(ui), media.description(), Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                if (whole) FullPicture(media, ui)
            }
        }
        Box(Modifier.matchParentSize().padding(8.dp)) { PictureMarks(media, ui, covered) }
    }
}
