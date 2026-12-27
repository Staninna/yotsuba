package dev.stan.yotsuba.data.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.Log
import dev.stan.yotsuba.domain.model.isVideoExt
import java.io.File
import java.io.IOException
import java.security.SecureRandom

/** What only the file itself can say about it. */
data class Probe(val width: Int?, val height: Int?, val durationMs: Long?, val hasAudio: Boolean?)

/**
 * The vault's folder in the app's private storage. No gallery, file manager or other app sees
 * it, so it needs no `.nomedia`. Names are random; what a file is lives in the database and,
 * encrypted, inside its server copy.
 */
class VaultFiles(private val root: File, private val probeVideo: (File, File) -> Probe = ::captureStill) {
    private val media = File(root, "media")
    private val stills = File(root, "stills")

    fun media(id: String, ext: String): File = File(media, id + ext.lowercase())

    /** A video's first frame, what the grid shows. */
    fun still(id: String): File = File(stills, "$id.jpg")

    /**
     * Runs [write] against a temporary file and moves the result into place, so a file under
     * its final name is always complete. Returns what the file says about itself.
     */
    suspend fun store(id: String, ext: String, write: suspend (File) -> Unit): Probe {
        media.mkdirs()
        stills.mkdirs()
        val tmp = File(media, "$id.$PART")
        try {
            write(tmp)
            if (tmp.length() == 0L) throw IOException("empty file")
            val target = media(id, ext)
            if (!tmp.renameTo(target)) throw IOException("cannot move the file into the vault")
            return if (isVideoExt(ext)) probeVideo(target, still(id)) else imageBounds(target)
        } finally {
            tmp.delete()
        }
    }

    fun delete(id: String, ext: String) {
        media(id, ext).delete()
        still(id).delete()
    }

    /** Removes what a process that died halfway through [store] left behind before [before]. */
    fun deleteUnfinished(before: Long) {
        media.listFiles { file -> file.extension == PART && file.lastModified() < before }?.forEach { it.delete() }
    }

    private fun imageBounds(file: File): Probe {
        val options = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        runCatching { BitmapFactory.decodeFile(file.path, options) }
        return Probe(options.outWidth.takeIf { it > 0 }, options.outHeight.takeIf { it > 0 }, null, null)
    }

    companion object {
        private const val PART = "part"
        private val random = SecureRandom()

        /** 32 random hex digits: a name that says nothing and never repeats. */
        fun newId(): String = ByteArray(16).also(random::nextBytes).joinToString("") { "%02x".format(it) }
    }
}

private const val STILL_EDGE = 512

/** Saves [video]'s first frame as [still]. A file no decoder can open still counts as saved. */
private fun captureStill(video: File, still: File): Probe {
    val retriever = MediaMetadataRetriever()
    return try {
        retriever.setDataSource(video.path)
        fun meta(key: Int) = retriever.extractMetadata(key)
        retriever.getScaledFrameAtTime(0, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, STILL_EDGE, STILL_EDGE)?.let { frame ->
            still.outputStream().use { frame.compress(Bitmap.CompressFormat.JPEG, 85, it) }
            frame.recycle()
        }
        Probe(
            width = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull(),
            height = meta(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull(),
            durationMs = meta(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull()?.takeIf { it > 0 },
            hasAudio = meta(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO) == "yes",
        )
    } catch (e: Exception) {
        Log.w("VaultFiles", "No still for this video", e)
        Probe(null, null, null, null)
    } finally {
        runCatching { retriever.release() }
    }
}
