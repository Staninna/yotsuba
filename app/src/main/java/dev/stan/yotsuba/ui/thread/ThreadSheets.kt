package dev.stan.yotsuba.ui.thread

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.Reply
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.ContentCopy
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ExpandLess
import androidx.compose.material.icons.rounded.ExpandMore
import androidx.compose.material.icons.rounded.FilterList
import androidx.compose.material.icons.rounded.FormatQuote
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PersonOff
import androidx.compose.material.icons.rounded.Share
import androidx.compose.material.icons.rounded.Tag
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularWavyProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.ModalBottomSheetProperties
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.stan.yotsuba.R
import dev.stan.yotsuba.data.net.LinkPreview
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.NetworkError
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.text.TimeFormat
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.ui.components.FilledTonalButton
import dev.stan.yotsuba.ui.components.IconButton
import dev.stan.yotsuba.ui.components.LocalApp
import dev.stan.yotsuba.ui.components.MediaLabel
import dev.stan.yotsuba.ui.components.Message
import dev.stan.yotsuba.ui.components.NoMatches
import dev.stan.yotsuba.ui.components.SearchField
import dev.stan.yotsuba.ui.components.Sheet
import dev.stan.yotsuba.ui.components.SheetRow
import dev.stan.yotsuba.ui.components.SheetTitle
import dev.stan.yotsuba.ui.components.Thumbnail
import dev.stan.yotsuba.ui.components.Toggle
import dev.stan.yotsuba.ui.components.VideoMarks
import dev.stan.yotsuba.ui.components.connectedShapes
import dev.stan.yotsuba.ui.components.errorText

/** What can be done with one post. */
@Composable
fun PostSheet(
    post: ThreadPost,
    mine: Boolean,
    canFilterById: Boolean,
    /** Null where nobody can reply any more. */
    onReply: ((withText: Boolean) -> Unit)?,
    onCopy: (String) -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    onMine: (Boolean) -> Unit,
    onFilterById: () -> Unit,
    onDismiss: () -> Unit,
) = Sheet(onDismiss) { close ->
    SheetTitle(">>${post.no}")
    if (onReply != null) {
        SheetRow(Icons.AutoMirrored.Rounded.Reply, stringResource(R.string.reply)) { close { onReply(false) } }
        if (post.body.plainText.isNotBlank()) {
            SheetRow(Icons.Rounded.FormatQuote, stringResource(R.string.reply_with_quote)) { close { onReply(true) } }
        }
    }
    SheetRow(Icons.Rounded.Tag, stringResource(R.string.copy_number)) { close { onCopy(post.no.toString()) } }
    if (post.body.plainText.isNotBlank()) {
        SheetRow(Icons.Rounded.ContentCopy, stringResource(R.string.copy_text)) { close { onCopy(post.body.plainText) } }
    }
    SheetRow(Icons.Rounded.Share, stringResource(R.string.share_post_link)) { close(onShare) }
    post.presentMedia?.let { media ->
        SheetRow(Icons.Rounded.Download, stringResource(R.string.save_to_vault)) { close(onSave) }
        SheetRow(Icons.Rounded.Link, stringResource(R.string.copy_file_url)) { close { onCopy(media.fullUrl) } }
    }
    SheetRow(
        if (mine) Icons.Rounded.PersonOff else Icons.Rounded.Person,
        stringResource(if (mine) R.string.not_mine else R.string.mark_as_mine),
    ) { close { onMine(!mine) } }
    if (canFilterById && post.posterId != null) {
        SheetRow(Icons.Rounded.FilterList, stringResource(R.string.only_this_id)) { close(onFilterById) }
    }
}

/**
 * A small thread around one post: what it quotes above, folded until asked for, then the
 * post, then what quotes it as a tree. Tapping another post moves the sheet to it, and back
 * returns. A post from another thread says where it came from and opens that thread.
 *
 * The sheet does not dismiss itself on back: the caller pops one post at a time.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun QuotePreview(
    preview: PreviewSheet,
    onDismiss: () -> Unit,
    onBack: () -> Unit,
    onGoTo: (Long) -> Unit,
    onOpenThread: (board: String, threadNo: Long, postNo: Long) -> Unit,
    onFocus: (Long) -> Unit,
    onToggleFold: (Long) -> Unit,
    post: @Composable (ThreadPost) -> Unit,
) {
    // Every focused post keeps its own scroll position while it is on the path. A ghost is
    // keyed with its thread: two boards can have the same number.
    val states = rememberSaveableStateHolder()
    val key = preview.ghost?.let { "${it.board}/${it.threadNo}/${preview.focusNo}" } ?: preview.focusNo.toString()
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        properties = ModalBottomSheetProperties(shouldDismissOnBackPress = false),
    ) {
        states.SaveableStateProvider(key) {
            Column(Modifier.fillMaxHeight(0.7f)) {
                PreviewHeader(
                    preview,
                    onBack = onBack,
                    onGoTo = {
                        val ghost = preview.ghost
                        if (ghost == null) onGoTo(preview.focusNo) else onOpenThread(ghost.board, ghost.threadNo, preview.focusNo)
                    },
                    onDismiss = onDismiss,
                )
                HorizontalDivider()
                when (preview) {
                    is PreviewSheet.Loading -> PreviewLoading()
                    is PreviewSheet.Missing -> Text(
                        if (preview.error == NetworkError.NotFound) stringResource(R.string.post_not_found) else errorText(preview.error),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(24.dp).align(Alignment.CenterHorizontally),
                    )
                    is PreviewSheet.Post -> PreviewTree(preview, onFocus, onToggleFold, post)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun PreviewLoading() = Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
    CircularWavyProgressIndicator()
}

@Composable
private fun PreviewTree(
    preview: PreviewSheet.Post,
    onFocus: (Long) -> Unit,
    onToggleFold: (Long) -> Unit,
    post: @Composable (ThreadPost) -> Unit,
) {
    var parentsShown by rememberSaveable { mutableStateOf(false) }
    LazyColumn(state = rememberLazyListState(), modifier = Modifier.fillMaxWidth(), contentPadding = PaddingValues(bottom = 24.dp)) {
        if (preview.parents.isNotEmpty()) {
            item(key = "parents") {
                FoldRow(
                    pluralStringResource(R.plurals.replying_to, preview.parents.size, preview.parents.size),
                    open = parentsShown,
                    onToggle = { parentsShown = !parentsShown },
                )
            }
            if (parentsShown) {
                items(preview.parents, key = { "parent-${it.no}" }) { parent ->
                    Box(Modifier.clickable { onFocus(parent.no) }) { post(parent) }
                }
            }
        }
        item(key = "focus") { post(preview.focus) }
        if (preview.replies.isNotEmpty()) {
            item(key = "replies") {
                Text(
                    pluralStringResource(R.plurals.replies, preview.replies.size, preview.replies.size),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                )
            }
            items(preview.replies, key = { "reply-${it.post.no}" }) { node ->
                Column(Modifier.threadDepth(node.depth)) {
                    Box(Modifier.clickable { onFocus(node.post.no) }) { post(node.post) }
                    if (node.descendants > 0) {
                        FoldRow(
                            pluralStringResource(R.plurals.replies, node.descendants, node.descendants),
                            open = !node.folded,
                            onToggle = { onToggleFold(node.post.no) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewHeader(preview: PreviewSheet, onBack: () -> Unit, onGoTo: () -> Unit, onDismiss: () -> Unit) {
    val focus = (preview as? PreviewSheet.Post)?.focus
    val ghost = preview.ghost
    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        if (preview.canGoBack) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.back)) }
        } else {
            Spacer(Modifier.width(12.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(
                if (preview.canGoBack) preview.path.joinToString(" › ") { ">>$it" } else ">>${preview.focusNo}",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.StartEllipsis,
            )
            val line = if (ghost != null) ghostLine(ghost) else focus?.let { TimeFormat.relative(it.timeSeconds) }
            if (line != null) {
                Text(
                    line,
                    style = MaterialTheme.typography.labelSmall,
                    color = if (ghost != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        FilledTonalButton(onClick = onGoTo) {
            Text(stringResource(if (ghost == null) R.string.go_to_post else R.string.open_thread))
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Rounded.Close, stringResource(R.string.close)) }
    }
}

/** Where the post lives, and which copy of that thread it was read from. */
@Composable
private fun ghostLine(ghost: Ghost): String {
    val from = "/${ghost.board}/${ghost.threadNo}"
    return when (val source = ghost.source) {
        null, GhostSource.Live -> from
        GhostSource.Saved -> "$from · ${stringResource(R.string.saved_copy)}"
        is GhostSource.Archived -> "$from · ${source.archive.label}"
    }
}

@Composable
private fun FoldRow(label: String, open: Boolean, onToggle: () -> Unit) = Row(
    verticalAlignment = Alignment.CenterVertically,
    modifier = Modifier
        .fillMaxWidth()
        .toggleable(open, role = Role.Button) { onToggle() }
        .padding(horizontal = 12.dp, vertical = 8.dp),
) {
    Text(
        label,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.weight(1f),
    )
    Icon(if (open) Icons.Rounded.ExpandLess else Icons.Rounded.ExpandMore, null, tint = MaterialTheme.colorScheme.primary)
}

/** Which of a thread's files the gallery shows. */
enum class GalleryFilter(val label: Int) {
    ALL(R.string.all),
    IMAGES(R.string.images),
    VIDEOS(R.string.videos),
    WITH_SOUND(R.string.with_sound),
    SILENT(R.string.silent),
    ;

    fun matches(item: MediaItem, boardAllowsAudio: Boolean): Boolean = when (this) {
        ALL -> true
        IMAGES -> !item.isVideo
        VIDEOS -> item.isVideo
        WITH_SOUND -> item.mayHaveSound(boardAllowsAudio)
        SILENT -> item.isVideo && !item.mayHaveSound(boardAllowsAudio)
    }
}

/** One cell: the first post carrying a file, and how many posts in the thread carry it. */
data class GalleryTile(val post: ThreadPost, val media: MediaItem, val copies: Int)

/**
 * The files of [posts] whose own name contains [query], in thread order, one per distinct
 * file: a repost (same MD5) folds into the first post that had it. A file without an MD5
 * stands alone.
 */
internal fun galleryTiles(
    posts: List<ThreadPost>,
    filter: GalleryFilter,
    boardAllowsAudio: Boolean,
    query: String = "",
): List<GalleryTile> =
    posts.mapNotNull { post -> post.presentMedia?.let { post to it } }
        .filter { (_, media) -> filter.matches(media, boardAllowsAudio) && media.displayName.contains(query.trim(), true) }
        .groupBy { (_, media) -> media.md5 ?: media.fullUrl }
        .values.map { copies -> GalleryTile(copies.first().first, copies.first().second, copies.size) }

/** Every file in the thread as a grid. [onSave] gets the posts on show, not the whole thread. */
@Composable
fun GallerySheet(
    posts: List<ThreadPost>,
    revealAll: Boolean,
    boardAllowsAudio: Boolean,
    onOpen: (ThreadPost) -> Unit,
    onSave: (List<ThreadPost>) -> Unit,
    onDismiss: () -> Unit,
) = Sheet(onDismiss) { close ->
    var filter by rememberSaveable { mutableStateOf(GalleryFilter.ALL) }
    var query by rememberSaveable { mutableStateOf("") }
    val tiles = remember(posts, filter, boardAllowsAudio, query) { galleryTiles(posts, filter, boardAllowsAudio, query) }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                pluralStringResource(R.plurals.files, tiles.size, tiles.size),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
            FilledTonalButton(onClick = { onSave(tiles.map { it.post }) }, enabled = tiles.isNotEmpty()) {
                Text(stringResource(R.string.save_all))
            }
        }
        SearchField(query, { query = it }, stringResource(R.string.search_filenames), Modifier.fillMaxWidth())
        Row(
            Modifier.horizontalScroll(rememberScrollState()).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
        ) {
            GalleryFilter.entries.forEachIndexed { index, option ->
                Toggle(
                    stringResource(option.label), option == filter, { filter = option }, Modifier.semantics { role = Role.RadioButton },
                    shapes = connectedShapes(index, GalleryFilter.entries.size),
                )
            }
        }
        when {
            tiles.isNotEmpty() -> LazyVerticalGrid(
                columns = GridCells.Adaptive(100.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
                verticalArrangement = Arrangement.spacedBy(2.dp),
                contentPadding = PaddingValues(bottom = 24.dp),
            ) {
                items(tiles, key = { it.post.no }) { (post, media, copies) ->
                    Box(Modifier.aspectRatio(1f).clickable { close { onOpen(post) } }) {
                        Thumbnail(media.thumbnailUrl, media.displayName, Modifier.fillMaxSize(), media.spoiler && !revealAll)
                        if (media.isVideo) VideoMarks(sound = media.soundUrl != null)
                        if (copies > 1) MediaLabel("×$copies", Modifier.align(Alignment.TopEnd))
                    }
                }
            }
            query.isNotBlank() -> NoMatches(query.trim(), Modifier.height(320.dp))
            else -> Message(Icons.Rounded.Image, stringResource(R.string.no_files), Modifier.height(320.dp))
        }
    }
}

/**
 * Asks before the app talks to a host the user never chose. Hence nothing is fetched here on
 * its own either: the preview is itself a visit, so it waits for a tap.
 */
@Composable
fun LinkDialog(url: String, onOpen: () -> Unit, onTrust: () -> Unit, onDismiss: () -> Unit) {
    var trust by rememberSaveable { mutableStateOf(false) }
    var previewing by rememberSaveable { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.open_link)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(url)
                if (previewing) {
                    PagePreview(url)
                } else {
                    TextButton(onClick = { previewing = true }, contentPadding = PaddingValues(0.dp)) {
                        Text(stringResource(R.string.link_preview))
                    }
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().toggleable(trust, role = Role.Checkbox) { trust = it },
                ) {
                    Checkbox(trust, onCheckedChange = null)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(R.string.link_trust, Urls.domainOf(url).orEmpty()))
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onDismiss(); if (trust) onTrust(); onOpen() }) { Text(stringResource(R.string.open)) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PagePreview(url: String) {
    val previews = LocalApp.current.linkPreview
    val preview by produceState<LinkPreview.Preview?>(null, url) { value = previews.fetch(url) }
    val page = preview
    val quiet = MaterialTheme.colorScheme.onSurfaceVariant
    Column {
        if (page == null || page.isEmpty) {
            Text(
                stringResource(if (page == null) R.string.loading else R.string.link_preview_none),
                style = MaterialTheme.typography.bodySmall,
                color = quiet,
            )
            return@Column
        }
        page.siteName?.let { Text(it, style = MaterialTheme.typography.labelSmall, color = quiet) }
        page.title?.let { Text(it, style = MaterialTheme.typography.titleSmall) }
        page.description?.let {
            Text(it, style = MaterialTheme.typography.bodySmall, color = quiet, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
    }
}
