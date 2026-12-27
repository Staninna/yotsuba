package dev.stan.yotsuba

import dev.stan.yotsuba.data.net.buildThreadDetails
import dev.stan.yotsuba.domain.model.MediaItem
import dev.stan.yotsuba.domain.model.PostMedia
import dev.stan.yotsuba.domain.model.PostSegment
import dev.stan.yotsuba.domain.model.PostText
import dev.stan.yotsuba.domain.model.ThreadDetails
import dev.stan.yotsuba.domain.model.ThreadPost

/** A post on /g/ answering [quotes]. */
fun post(no: Long, vararg quotes: Long, text: String = "post $no") = ThreadPost(
    board = "g", no = no, isOp = false, name = "Anonymous", tripcode = null,
    capcode = null, posterId = null, countryCode = null, countryName = null,
    timeSeconds = 0, subject = null, body = PostText(listOf(PostSegment(text))),
    media = null, quotedPostNos = quotes.toList(),
)

fun file(no: Long, name: String = "pic", ext: String = ".jpg", md5: String? = null) = MediaItem(
    postNo = no, filename = name, ext = ext, sizeBytes = 10, width = 100, height = 100,
    thumbnailUrl = "https://i.4cdn.org/g/${no}s.jpg", fullUrl = "https://i.4cdn.org/g/$no$ext",
    spoiler = false, md5 = md5,
)

fun ThreadPost.with(media: MediaItem) = copy(media = PostMedia.Present(media))

/** A thread of [posts], the first of which opened it. */
fun thread(vararg posts: ThreadPost): ThreadDetails =
    buildThreadDetails("g", posts.first().no, posts.mapIndexed { i, p -> p.copy(isOp = i == 0) })
