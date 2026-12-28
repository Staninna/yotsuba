package dev.stan.yotsuba.domain.model

data class Board(
    val code: String,
    val title: String,
    val description: String,
    val worksafe: Boolean,
    val category: BoardCategory,
    // Capability flags (D21). Declared data that drives rendering directly.
    val userIds: Boolean,
    val countryFlags: Boolean,
    val boardFlags: Boolean,
    val spoilers: Boolean,
    val webmAudio: Boolean,
    val codeTags: Boolean,
    val mathTags: Boolean,
    val sjisTags: Boolean,
    val textOnly: Boolean,
    // What it takes from someone who posts. A zero is a limit 4chan did not mention.
    val maxComment: Int = 0,
    val maxFileBytes: Long = 0,
    val maxVideoBytes: Long = 0,
    /** For a new thread. */
    val subjectNeeded: Boolean = false,
) {
    fun maxBytes(ext: String): Long = if (isVideoExt(ext)) maxVideoBytes else maxFileBytes
}

enum class BoardCategory(val label: String) {
    JAPANESE_CULTURE("Japanese Culture"),
    VIDEO_GAMES("Video Games"),
    INTERESTS("Interests"),
    CREATIVE("Creative"),
    OTHER("Other"),
    MISC("Misc"),
    ADULT("Adult"),
}
