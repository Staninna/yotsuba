package dev.stan.yotsuba.data.cloud

/** A vault file as the database knows it. */
data class LocalObject(val id: String, val uploaded: Boolean, val sizeBytes: Long)

/** What a comparison of the phone's list with the server's asks for. */
data class SyncPlan(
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
 * Compares both sides. [deleting] holds the paths still queued for deletion: an object in
 * there is on its way out, so it is neither missing nor new.
 */
fun planSync(
    media: List<LocalObject>,
    remoteMedia: Map<String, Long>,
    threadIds: Set<String>,
    remoteThreads: Set<String>,
    deleting: Set<String>,
): SyncPlan {
    val known = media.mapTo(HashSet()) { it.id }
    // Encryption only ever adds bytes, so an object smaller than its file is a broken upload.
    fun LocalObject.isComplete() = remoteMedia[id]?.let { it > sizeBytes } == true
    return SyncPlan(
        uploadAgain = media.filter { it.uploaded && !it.isComplete() }.map { it.id },
        confirmUploaded = media.filter { !it.uploaded && it.isComplete() }.map { it.id },
        adopt = remoteMedia.keys.filter { it !in known && "${RemoteFolder.MEDIA}/$it" !in deleting },
        threadsToUploadAgain = (threadIds - remoteThreads).toList(),
        threadsToAdopt = remoteThreads.filter { it !in threadIds && "${RemoteFolder.THREADS}/$it" !in deleting },
    )
}
