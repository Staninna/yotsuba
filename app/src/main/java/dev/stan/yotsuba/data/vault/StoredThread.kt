package dev.stan.yotsuba.data.vault

import dev.stan.yotsuba.data.net.buildThreadDetails
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.PostMedia
import dev.stan.yotsuba.domain.model.PostText
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.ThreadPost
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * A whole thread as text, the way the vault keeps it and the server gets it. The post shape
 * is the one 2.x wrote into `posts.json`, so an old folder reads with the same classes.
 */
@Serializable
data class StoredThread(
    val board: String,
    val threadNo: Long,
    val posts: List<StoredPost> = emptyList(),
    val archived: Boolean = false,
    val closed: Boolean = false,
    /** When the newest of [posts] was read, epoch millis; 0 in a 2.x file. */
    val takenAt: Long = 0,
) {
    val title: String
        get() {
            val op = posts.firstOrNull { it.isOp } ?: posts.firstOrNull()
            val text = op?.subject?.ifBlank { null } ?: op?.body?.plainText?.lineSequence()?.firstOrNull { it.isNotBlank() }
            return text?.take(MAX_TITLE)?.trim() ?: "/$board/$threadNo"
        }

    /**
     * This copy with [newer] laid over it. Posts 4chan has deleted since stay, which is half
     * the point of keeping a copy; a post in both takes the newer reading, unless that one
     * lost its file.
     */
    fun mergedWith(newer: StoredThread): StoredThread {
        val byNo = posts.associateByTo(LinkedHashMap()) { it.no }
        newer.posts.forEach { post ->
            val old = byNo[post.no]
            byNo[post.no] = if (post.file == null && old?.file != null) post.copy(file = old.file) else post
        }
        return newer.copy(
            posts = byNo.values.sortedBy { it.no },
            archived = archived || newer.archived,
            takenAt = maxOf(takenAt, newer.takenAt),
        )
    }

    fun toDetails(): ThreadDetails =
        buildThreadDetails(board, threadNo, posts.map { it.toThreadPost(board) }, archived = archived, closed = closed)
            .copy(offlineCopy = true)

    fun encode(): ByteArray = ByteArrayOutputStream().also { out ->
        GZIPOutputStream(out).use { it.write(json.encodeToString(this).encodeToByteArray()) }
    }.toByteArray()

    companion object {
        private const val MAX_TITLE = 120

        val json = Json { ignoreUnknownKeys = true }

        fun decode(gzip: ByteArray): StoredThread =
            json.decodeFromString(GZIPInputStream(ByteArrayInputStream(gzip)).use { it.readBytes().decodeToString() })

        fun of(details: ThreadDetails, takenAt: Long) = StoredThread(
            board = details.board,
            threadNo = details.threadNo,
            posts = details.posts.map { it.toStored() },
            archived = details.archived,
            closed = details.closed,
            takenAt = takenAt,
        )
    }
}

@Serializable
data class StoredPost(
    val no: Long,
    val isOp: Boolean = false,
    val name: String? = null,
    val tripcode: String? = null,
    val capcode: String? = null,
    val posterId: String? = null,
    val countryCode: String? = null,
    val countryName: String? = null,
    val timeSeconds: Long = 0,
    val subject: String? = null,
    /** Parsed segments, not raw markup, so greentext and quotelinks render as they did live. */
    val body: PostText = PostText.Empty,
    val quotedPostNos: List<Long> = emptyList(),
    /** The attachment this post carried, if any. Described here, stored elsewhere or not at all. */
    val file: StoredFile? = null,
)

@Serializable
data class StoredFile(
    val filename: String,
    val ext: String,
    val url: String,
    val thumbnailUrl: String,
    val width: Int = 0,
    val height: Int = 0,
    val sizeBytes: Long = 0,
    val spoiler: Boolean = false,
    val soundUrl: String? = null,
)

fun ThreadPost.toStored(): StoredPost = StoredPost(
    no = no,
    isOp = isOp,
    name = name,
    tripcode = tripcode,
    capcode = capcode,
    posterId = posterId,
    countryCode = countryCode,
    countryName = countryName,
    timeSeconds = timeSeconds,
    subject = subject,
    body = body,
    quotedPostNos = quotedPostNos,
    file = presentMedia?.let {
        StoredFile(
            filename = it.filename,
            ext = it.ext,
            url = it.fullUrl,
            thumbnailUrl = it.thumbnailUrl,
            width = it.width,
            height = it.height,
            sizeBytes = it.sizeBytes,
            spoiler = it.spoiler,
            soundUrl = it.soundUrl,
        )
    },
)

fun StoredPost.toThreadPost(board: String): ThreadPost = ThreadPost(
    board = board,
    no = no,
    isOp = isOp,
    name = name.orEmpty(),
    tripcode = tripcode,
    capcode = capcode,
    posterId = posterId,
    countryCode = countryCode,
    countryName = countryName,
    timeSeconds = timeSeconds,
    subject = subject,
    body = body,
    media = file?.let {
        PostMedia.Present(
            MediaItem(
                postNo = no,
                filename = it.filename,
                ext = it.ext,
                sizeBytes = it.sizeBytes,
                width = it.width,
                height = it.height,
                thumbnailUrl = it.thumbnailUrl,
                fullUrl = it.url,
                spoiler = it.spoiler,
                soundUrl = it.soundUrl,
            ),
        )
    },
    quotedPostNos = quotedPostNos,
)
