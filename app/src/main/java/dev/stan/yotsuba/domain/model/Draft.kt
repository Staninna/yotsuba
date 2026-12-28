package dev.stan.yotsuba.domain.model

/** A reply, or a new thread when [threadNo] is [NEW_THREAD], as far as the user has written it. */
data class Draft(
    val board: String,
    val threadNo: Long,
    val name: String = "",
    /** 4chan's options field: `sage`, or nothing. */
    val options: String = "",
    val subject: String = "",
    val comment: String = "",
    val file: DraftFile? = null,
) {
    val isThread: Boolean get() = threadNo == NEW_THREAD

    /** A name alone is not something anyone wrote. */
    val isEmpty: Boolean get() = subject.isBlank() && comment.isBlank() && file == null

    companion object {
        const val NEW_THREAD = 0L
    }
}

/** The file that goes along: a copy at [path], sent as [name] with [ext], which has its dot. */
data class DraftFile(
    val path: String,
    val name: String,
    val ext: String,
    val sizeBytes: Long,
    val spoiler: Boolean = false,
)

/** 4chan takes two kinds of video. Any picture will do, as it becomes a JPEG when it has to. */
fun isPostable(ext: String): Boolean = !isVideoExt(ext) || ext.lowercase() in setOf(".webm", ".mp4")

/** There is a file to send, here or on Nextcloud. */
val SavedMedia.canBePosted: Boolean get() = (onPhone || onlyInCloud) && isPostable(ext)

/** Why 4chan would refuse a draft, known before it is sent. */
enum class DraftProblem { EMPTY, COMMENT_TOO_LONG, FILE_TOO_LARGE, FILE_NEEDED, SUBJECT_NEEDED }

fun Draft.problem(on: Board): DraftProblem? = when {
    isThread && !on.textOnly && file == null -> DraftProblem.FILE_NEEDED
    isThread && on.subjectNeeded && subject.isBlank() -> DraftProblem.SUBJECT_NEEDED
    comment.isBlank() && file == null -> DraftProblem.EMPTY
    on.maxComment > 0 && comment.postLength > on.maxComment -> DraftProblem.COMMENT_TOO_LONG
    file != null && on.maxBytes(file.ext) in 1..<file.sizeBytes -> DraftProblem.FILE_TOO_LARGE
    else -> null
}

/** As 4chan counts, in bytes: an accent is two and an emoji four. */
val String.postLength: Int get() = encodeToByteArray().size

/** Adds a quote of a post on a line of its own, with [text] quoted under it. Ends on a fresh line. */
fun String.quoting(postNo: Long, text: String? = null): String = buildString {
    append(this@quoting)
    if (isNotEmpty() && !endsWith('\n')) append('\n')
    append(">>").append(postNo).append('\n')
    text?.lineSequence()?.map { it.trim() }?.filter { it.isNotEmpty() }?.forEach { append('>').append(it).append('\n') }
}

/** 4chan's answer to a post. */
sealed interface PostAnswer {
    data class Posted(val threadNo: Long, val postNo: Long) : PostAnswer

    /** No, in 4chan's own words. */
    data class Refused(val reason: String) : PostAnswer

    /** Nothing that says yes or no came back, so the post may be there after all. */
    data class Unclear(val error: NetworkError?) : PostAnswer
}

/** What 4chan's captcha gave back once the user solved it. */
data class Captcha(val challenge: String, val response: String)
