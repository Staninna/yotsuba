package dev.stan.yotsuba.data.cloud

/** A vault file as the database knows it. */
data class LocalObject(val id: String, val uploaded: Boolean, val sizeBytes: Long, val onPhone: Boolean)

/** What a comparison of the phone's list with the server's asks for. */
data class SyncPlan(
    /** Deleted for good after the backup this phone was restored from. */
    val gone: List<String>,
    /** Marked uploaded, but the server does not have them, or only part of them. */
    val uploadAgain: List<String>,
    /** On the server already, though the phone never heard so. */
    val confirmUploaded: List<String>,
    /** On the server and unknown here: a restore, or an import into an existing vault. */
    val adopt: List<String>,
    val threadsToUploadAgain: List<String>,
    val threadsToAdopt: List<String>,
)

/**
 * Whether an object of [remoteSize] bytes, or null when there is none, can hold all of a file
 * of [fileSize]. Encryption only ever adds bytes, so a smaller one is a broken upload. What is
 * in front of the file takes room too, so this is not enough to delete the phone's copy on.
 */
fun isWhole(remoteSize: Long?, fileSize: Long): Boolean = remoteSize != null && remoteSize > fileSize

/**
 * Compares both sides. [deleting] holds the paths still queued for deletion: an object in
 * there is on its way out, so it is neither missing nor new. [restored] says that the phone's
 * list is the older of the two, as after a backup. What the server no longer has was then
 * deleted in between, unless the file itself is here to prove otherwise.
 */
fun planSync(
    media: List<LocalObject>,
    remoteMedia: Map<String, Long>,
    threadIds: Set<String>,
    remoteThreads: Set<String>,
    deleting: Set<String>,
    restored: Boolean,
): SyncPlan {
    val known = media.mapTo(HashSet()) { it.id }
    fun LocalObject.isComplete() = isWhole(remoteMedia[id], sizeBytes)
    // A server with none of the phone's files holds another vault, and says nothing about them.
    val sameVault = media.any { it.uploaded && it.id in remoteMedia }
    val (gone, lost) = media.filter { it.uploaded && !it.isComplete() }
        .partition { restored && sameVault && !it.onPhone && it.id !in remoteMedia }
    return SyncPlan(
        gone = gone.map { it.id },
        uploadAgain = lost.map { it.id },
        confirmUploaded = media.filter { !it.uploaded && it.isComplete() }.map { it.id },
        adopt = remoteMedia.keys.filter { it !in known && "${RemoteFolder.MEDIA}/$it" !in deleting },
        threadsToUploadAgain = (threadIds - remoteThreads).toList(),
        threadsToAdopt = remoteThreads.filter { it !in threadIds && "${RemoteFolder.THREADS}/$it" !in deleting },
    )
}
