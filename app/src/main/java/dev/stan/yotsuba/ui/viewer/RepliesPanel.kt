package dev.stan.yotsuba.ui.viewer

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.stan.yotsuba.R
import dev.stan.yotsuba.ui.components.BackButton
import dev.stan.yotsuba.ui.thread.BodyTap
import dev.stan.yotsuba.ui.thread.PostActions
import dev.stan.yotsuba.ui.thread.PostDisplay
import dev.stan.yotsuba.ui.thread.PostItem
import dev.stan.yotsuba.ui.thread.PostUiState

/**
 * A post and everything that answers it, directly or not. Tapping a reply opens its own
 * answers; tapping its picture takes the viewer there.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun RepliesPanel(
    postNo: Long,
    thread: ViewerThread,
    fullPictures: Boolean,
    onOpen: (Long) -> Unit,
    onMedia: (Long) -> Unit,
    onLink: (BodyTap) -> Unit,
    onBack: () -> Unit,
) {
    val replies = remember(thread, postNo) { thread.graph.descendantsOf(postNo) }
    var revealed by remember { mutableStateOf(emptyMap<Long, Set<Int>>()) }
    val display = remember(thread.board, fullPictures) { PostDisplay(board = thread.board, fullPictures = fullPictures) }
    val actions = remember(onOpen, onMedia, onLink) {
        PostActions(
            onBodyTap = { post, tap ->
                when (tap) {
                    is BodyTap.Spoiler -> revealed = revealed + (post.no to revealed[post.no].orEmpty() + tap.id)
                    is BodyTap.Quote -> onOpen(tap.postNo)
                    else -> onLink(tap)
                }
            },
            onMediaTap = { onMedia(it.no) },
            onReplyTap = onOpen,
            onTap = { onOpen(it.no) },
        )
    }
    Scaffold(
        topBar = {
            TopAppBar(
                navigationIcon = { BackButton(onBack) },
                title = {
                    Column {
                        Text(">>$postNo", style = MaterialTheme.typography.titleMedium)
                        Text(
                            pluralStringResource(R.plurals.replies, replies.size, replies.size),
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(top = padding.calculateTopPadding(), bottom = padding.calculateBottomPadding() + 16.dp),
            modifier = Modifier.fillMaxSize(),
        ) {
            items(listOfNotNull(thread.byNo[postNo]) + replies, key = { it.no }) { post ->
                PostItem(
                    post = post,
                    ui = PostUiState(
                        revealedSpoilerIds = revealed[post.no].orEmpty(),
                        imageSpoilerRevealed = true,
                        backlinks = thread.backlinks[post.no].orEmpty(),
                    ),
                    display = display,
                    actions = if (post.no == postNo) actions.copy(onTap = null) else actions,
                )
                HorizontalDivider(thickness = Dp.Hairline, color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}
