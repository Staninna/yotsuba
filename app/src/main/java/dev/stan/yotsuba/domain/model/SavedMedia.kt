package dev.stan.yotsuba.domain.model

/** Where a file someone asked to keep stands. */
enum class SaveState { QUEUED, DOWNLOADING, SAVED, FAILED }

/** One file in the vault. The file itself is named after [id], on the phone and on the server. */
data class SavedMedia(
    val id: String,
    /** The CDN or archive URL it came from; null for a file that never had one. */
    val sourceUrl: String?,
    val board: String,
    val threadNo: Long,
    val postNo: Long?,
    val subject: String?,
    /** The poster's own file name, without the extension. */
    val filename: String,
    val ext: String,
    val width: Int,
    val height: Int,
    val sizeBytes: Long,
    val thumbnailUrl: String?,
    val savedAt: Long,
    val durationMs: Long?,
    /** Whether the video carries an audio track; null for images and unprobed videos. */
    val hasAudio: Boolean?,
    /** External audio track of a sound post. */
    val soundUrl: String?,
    val spoiler: Boolean,
    val onPhone: Boolean,
    /** When Nextcloud took the file; null while it is only here. */
    val uploadedAt: Long?,
    /** When it was thrown away; the trash keeps it for [TRASH_DAYS]. */
    val trashedAt: Long?,
    /** Why the last download failed; null while there is nothing to report. */
    val error: String?,
    /** The user's word on this one file: always on this phone, or not here. Null follows the settings. */
    val keep: Boolean? = null,
    /** Not on this phone on purpose. A file that still has to come back is neither here nor away. */
    val away: Boolean = false,
) {
    val isVideo: Boolean get() = isVideoExt(ext)
    val displayName: String get() = "$filename$ext"

    /** Plays with sound: its own track, or a sound post's. Unprobed counts as silent. */
    val hasSound: Boolean get() = soundUrl != null || hasAudio == true

    /** Nextcloud has it and this phone does not. */
    val onlyInCloud: Boolean get() = !onPhone && uploadedAt != null

    /** Saved from a real thread, so there is a conversation to open. */
    val hasThread: Boolean get() = !board.startsWith("_") && threadNo > 0

    companion object {
        const val TRASH_DAYS = 7
        const val TRASH_MILLIS = TRASH_DAYS * 86_400_000L

        /** 2.x's bucket for files without a thread. */
        const val UNSORTED_BOARD = "_unsorted"

        /** 2.x's bucket for files imported from the phone. */
        const val LOCAL_BOARD = "_local"
    }
}

/** A thread whose text is kept on the phone. */
data class KeptThread(
    val board: String,
    val threadNo: Long,
    val title: String,
    val postCount: Int,
    val takenAt: Long,
)

/** What the vault grid is narrowed to; the empty filter shows everything. */
data class VaultFilter(
    val kind: MediaKind? = null,
    val board: String? = null,
    /** `threadKey(board, no)`. */
    val thread: String? = null,
    /** Only what opens without Nextcloud. */
    val onPhone: Boolean = false,
) {
    val isEmpty: Boolean get() = kind == null && board == null && thread == null && !onPhone

    fun matches(m: SavedMedia): Boolean =
        (kind == null || kind.matches(m)) &&
            (!onPhone || m.onPhone) &&
            (board == null || m.board == board) &&
            (thread == null || threadKey(m.board, m.threadNo) == thread)
}

/** The files [filter] lets through whose name, thread or numbers hold every word of [query]. */
fun List<SavedMedia>.narrowed(filter: VaultFilter, query: String?): List<SavedMedia> {
    val words = query.orEmpty().trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    if (filter.isEmpty && words.isEmpty()) return this
    return filter { m ->
        filter.matches(m) && words.all { word ->
            m.displayName.contains(word, ignoreCase = true) || m.subject?.contains(word, ignoreCase = true) == true ||
                "/${m.board}/${m.threadNo}".contains(word, ignoreCase = true) || m.postNo?.toString()?.contains(word) == true
        }
    }
}

enum class MediaKind {
    IMAGES, VIDEOS, SOUND;

    fun matches(m: SavedMedia): Boolean = when (this) {
        IMAGES -> !m.isVideo
        VIDEOS -> m.isVideo
        SOUND -> m.hasSound
    }
}

/** A post the vault search found in a saved thread. */
data class PostHit(
    val board: String,
    val threadNo: Long,
    val postNo: Long,
    /** The thread's title, for the row's second line. */
    val threadTitle: String,
    val name: String?,
    /** The matching part of the text, with the match itself wrapped in [MARK_START] and [MARK_END]. */
    val snippet: String,
) {
    companion object {
        const val MARK_START = '\u0001'
        const val MARK_END = '\u0002'
    }
}
