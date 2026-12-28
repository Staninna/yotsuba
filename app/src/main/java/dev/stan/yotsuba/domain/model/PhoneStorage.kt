package dev.stan.yotsuba.domain.model

/** A vault file as the choice of what stays on the phone sees it. */
data class StoredFile(
    val id: String,
    val ext: String,
    val sizeBytes: Long,
    val savedAt: Long,
    /** When it was last opened; null when it never was, or was sent away since. */
    val usedAt: Long?,
    /** What the user said about this one file; null leaves it to the settings. */
    val keep: Boolean?,
    val uploaded: Boolean,
    val onPhone: Boolean,
    /** Not here on purpose, and its preview is. */
    val away: Boolean,
)

/** What the settings say about which files stay. */
data class PhoneStorage(val mode: KeepOnPhone, val days: Int, val megabytes: Int, val pictures: Boolean) {

    /**
     * The files of [all] that belong on this phone. The rest may go, as Nextcloud has them.
     * Some stay whatever the mode is: those that are nowhere else, those the user asked to
     * keep, and those opened just now, which may still be on screen.
     */
    fun staying(all: List<StoredFile>, now: Long): Set<String> {
        val (fixed, others) = all.partition { file ->
            !file.uploaded || file.keep == true || file.usedAt.orZero() > now - JUST_NOW ||
                (pictures && file.keep == null && !isVideoExt(file.ext))
        }
        val free = others.filter { it.keep == null }
        val chosen = when (mode) {
            KeepOnPhone.EVERYTHING -> free
            KeepOnPhone.RECENT -> free.filter { it.lastUse > now - days * DAY }
            KeepOnPhone.AS_LITTLE -> emptyList()
            KeepOnPhone.UP_TO_SIZE -> {
                var room = megabytes * MEGABYTE - fixed.sumOf { it.sizeBytes }
                // One that does not fit is passed over; an older, smaller one may still.
                free.sortedByDescending { it.lastUse }.filter { file ->
                    (file.sizeBytes <= room).also { fits -> if (fits) room -= file.sizeBytes }
                }
            }
        }
        return (fixed + chosen).mapTo(HashSet()) { it.id }
    }

    private val StoredFile.lastUse: Long get() = maxOf(savedAt, usedAt.orZero())

    private fun Long?.orZero() = this ?: 0

    private companion object {
        const val JUST_NOW = 3_600_000L
        const val DAY = 86_400_000L
        const val MEGABYTE = 1024L * 1024
    }
}

val Settings.phoneStorage: PhoneStorage get() = PhoneStorage(keepOnPhone, keepDays, keepMegabytes, keepPictures)
