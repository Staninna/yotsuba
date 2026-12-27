package dev.stan.yotsuba.ui.viewer

import androidx.compose.runtime.Immutable
import dev.stan.yotsuba.domain.model.SaveState
import dev.stan.yotsuba.domain.model.SavedMedia
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.text.FileSize
import java.io.File

/** One file in the viewer: a picture to zoom or a video to play. */
@Immutable
data class ViewerPage(
    /**
     * The file whatever happens to it: a save that lands while it plays swaps [url] for
     * [file], and the same ID keeps the player where it was.
     */
    val id: String,
    /** Ties the page to the thumbnail it was opened from. */
    val sharedKey: String,
    val isVideo: Boolean,
    /** The vault's copy, when it is on the phone. */
    val file: File?,
    /** Null for a file that never came from the web. */
    val url: String?,
    /** Drawn underneath until the real thing has loaded. */
    val thumbnail: Any?,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    /** The poster's own file name, without [ext]. */
    val name: String,
    val ext: String,
    val board: String,
    val threadNo: Long,
    val postNo: Long?,
    val soundUrl: String? = null,
    val save: SaveState? = null,
    /** Set in the vault's own viewer, where the file is deleted rather than saved. */
    val vaultId: String? = null,
) {
    /** What the picture or the player reads. */
    val source: Any? get() = file ?: url
}

fun ThreadPost.toPage(threadNo: Long, save: SaveState?, path: String?): ViewerPage? = presentMedia?.let { media ->
    ViewerPage(
        id = media.fullUrl,
        sharedKey = media.thumbnailUrl,
        isVideo = media.isVideo,
        file = path?.let(::File),
        url = media.fullUrl,
        thumbnail = media.thumbnailUrl,
        width = media.width,
        height = media.height,
        sizeBytes = media.sizeBytes,
        name = media.filename,
        ext = media.ext,
        board = board,
        threadNo = threadNo,
        postNo = no,
        soundUrl = media.soundUrl,
        save = save,
    )
}

/** [picture] is what the vault's tile shows. */
fun SavedMedia.toPage(file: File, picture: Any?) = ViewerPage(
    id = id,
    sharedKey = vaultKey(id),
    isVideo = isVideo,
    file = file.takeIf { onPhone },
    url = sourceUrl,
    thumbnail = picture,
    width = width,
    height = height,
    sizeBytes = sizeBytes,
    name = filename,
    ext = ext,
    board = board,
    threadNo = threadNo,
    postNo = postNo,
    soundUrl = soundUrl,
    vaultId = id,
)

/** The shared key of a vault tile. Its own, since the same file can be open in its thread too. */
fun vaultKey(id: String): String = "vault/$id"

/** "3 / 12 · 1.2 MB · 1920×1080", without what is unknown. */
internal fun viewerSubtitle(page: ViewerPage, index: Int, total: Int): String = listOfNotNull(
    "${index + 1} / $total",
    page.sizeBytes.takeIf { it > 0 }?.let(FileSize::format),
    if (page.width > 0 && page.height > 0) "${page.width}×${page.height}" else null,
).joinToString(" · ")
