package dev.stan.yotsuba.data.net

import dev.stan.yotsuba.data.BoardCategories
import dev.stan.yotsuba.data.net.dto.BoardDto
import dev.stan.yotsuba.data.net.dto.FoolFuukaPostDto
import dev.stan.yotsuba.data.net.dto.FoolFuukaThreadDto
import dev.stan.yotsuba.data.net.dto.PostDto
import dev.stan.yotsuba.data.net.dto.ThreadDto
import dev.stan.yotsuba.domain.model.ArchiveSource
import dev.stan.yotsuba.domain.model.Board
import dev.stan.yotsuba.domain.model.CatalogThread
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.PostAnnotation
import dev.stan.yotsuba.domain.model.PostGraph
import dev.stan.yotsuba.domain.model.PostMedia
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.ThreadPost
import dev.stan.yotsuba.domain.text.PostHtmlParser
import dev.stan.yotsuba.domain.text.SoundPost
import dev.stan.yotsuba.domain.text.Urls
import dev.stan.yotsuba.domain.text.archiveCommentToHtml

fun BoardDto.toDomain(): Board = Board(
    code = board,
    title = title,
    description = PostHtmlParser.parse(meta_description).plainText,
    worksafe = ws_board == 1,
    category = BoardCategories.categoryOf(board),
    userIds = user_ids == 1,
    countryFlags = country_flags == 1,
    boardFlags = board_flags.isNotEmpty(),
    spoilers = spoilers == 1,
    webmAudio = webm_audio == 1,
    codeTags = code_tags == 1,
    mathTags = math_tags == 1,
    sjisTags = sjis_tags == 1,
    textOnly = text_only == 1,
    maxComment = max_comment_chars,
    maxFileBytes = max_filesize,
    maxVideoBytes = max_webm_filesize,
    subjectNeeded = require_subject == 1,
)

fun PostDto.toCatalogThread(board: String): CatalogThread {
    val excerpt = PostHtmlParser.parse(com)
    return CatalogThread(
        board = board,
        no = no,
        subject = plainSubject(),
        excerpt = excerpt,
        createdAt = time,
        thumbnailUrl = tim?.let { Urls.thumbnail(board, it) },
        replyCount = replies ?: 0,
        imageCount = images ?: 0,
        lastModified = last_modified ?: time,
        sticky = sticky == 1,
        closed = closed == 1,
        lastReplyNos = last_replies.orEmpty().map { it.no },
        // 4chan marks a quote into another thread up as a cross-thread link even on the same
        // board, so same-thread quotelinks can only point inside this thread and are skipped.
        quotedThreadNos = (listOf(excerpt) + last_replies.orEmpty().map { PostHtmlParser.parse(it.com) })
            .flatMap { it.segments }
            .mapNotNull { (it.annotation as? PostAnnotation.QuotelinkCrossThread)?.takeIf { q -> q.board == board }?.threadNo }
            .filterTo(mutableSetOf()) { it != no },
    )
}

fun ThreadDto.toThreadDetails(board: String, no: Long): ThreadDetails {
    val op = posts.firstOrNull()
    return buildThreadDetails(
        board, no, posts.map { it.toThreadPost(board) },
        archived = op?.archived == 1,
        closed = op?.closed == 1,
        sticky = op?.sticky == 1,
    )
}

fun PostDto.toThreadPost(board: String): ThreadPost {
    val body = PostHtmlParser.parse(com)
    return ThreadPost(
        board = board,
        no = no,
        isOp = resto == 0L,
        name = name ?: "Anonymous",
        tripcode = trip,
        capcode = capcode,
        posterId = id,
        countryCode = country,
        countryName = country_name ?: flag_name,
        timeSeconds = time,
        subject = plainSubject(),
        body = body,
        media = toPostMedia(board),
        quotedPostNos = body.quotedPostNos,
    )
}

private fun PostDto.plainSubject(): String? = sub?.let { PostHtmlParser.parse(it).plainText.ifBlank { null } }

fun PostDto.toPostMedia(board: String): PostMedia? {
    if (filedeleted == 1) return PostMedia.Deleted(displayName = "${filename ?: "deleted"}${ext ?: ""}")
    val t = tim ?: return null
    val e = ext ?: return null
    val sound = SoundPost.parse(filename ?: t.toString())
    return PostMedia.Present(
        MediaItem(
            postNo = no,
            filename = sound.name,
            ext = e,
            soundUrl = sound.url,
            sizeBytes = fsize ?: 0,
            width = w ?: 0,
            height = h ?: 0,
            thumbnailUrl = Urls.thumbnail(board, t),
            fullUrl = Urls.fullMedia(board, t, e),
            spoiler = spoiler == 1,
            md5 = md5,
        ),
    )
}

/**
 * An archived thread in the app's own shape. The archive's raw [FoolFuukaPostDto.comment]
 * is re-marked-up as 4chan HTML before parsing, so quotelinks and greentext come out as
 * the same annotations a live post gets.
 */
fun FoolFuukaThreadDto.toThreadDetails(board: String, source: ArchiveSource): ThreadDetails =
    buildThreadDetails(board, op.num, posts.map { it.toThreadPost(board) }, archived = true).copy(archive = source)

fun FoolFuukaPostDto.toThreadPost(board: String): ThreadPost {
    val body = PostHtmlParser.parse(archiveCommentToHtml(comment))
    return ThreadPost(
        board = board,
        no = num,
        isOp = op == 1,
        name = name?.ifBlank { null } ?: "Anonymous",
        tripcode = trip?.ifBlank { null },
        capcode = capcode?.takeUnless { it.isBlank() || it == "N" },
        posterId = poster_hash?.ifBlank { null },
        countryCode = poster_country?.ifBlank { null },
        countryName = poster_country_name?.ifBlank { null },
        timeSeconds = timestamp,
        subject = title?.ifBlank { null },
        body = body,
        media = toPostMedia(),
        quotedPostNos = body.quotedPostNos,
    )
}

private fun FoolFuukaPostDto.toPostMedia(): PostMedia? {
    val m = media ?: return null
    val name = m.media_filename?.ifBlank { null } ?: return null
    val full = m.media_link?.ifBlank { null } ?: m.remote_media_link?.ifBlank { null }
    val thumb = m.thumb_link?.ifBlank { null }
    if (full == null || thumb == null || m.banned == 1) return PostMedia.Deleted(displayName = name)
    val dot = name.lastIndexOf('.')
    val sound = SoundPost.parse(if (dot > 0) name.substring(0, dot) else name)
    return PostMedia.Present(
        MediaItem(
            postNo = num,
            filename = sound.name,
            ext = if (dot > 0) name.substring(dot) else "",
            soundUrl = sound.url,
            sizeBytes = m.media_size,
            width = m.media_w,
            height = m.media_h,
            thumbnailUrl = thumb,
            fullUrl = full,
            spoiler = m.spoiler == 1,
        ),
    )
}

fun buildThreadDetails(
    board: String,
    threadNo: Long,
    posts: List<ThreadPost>,
    archived: Boolean = false,
    closed: Boolean = false,
    sticky: Boolean = false,
): ThreadDetails = ThreadDetails(
    board = board,
    threadNo = threadNo,
    posts = posts,
    archived = archived,
    closed = closed,
    backlinks = PostGraph.backlinksOf(posts),
    sticky = sticky,
)
