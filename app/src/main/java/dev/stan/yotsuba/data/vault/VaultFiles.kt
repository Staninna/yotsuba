package dev.stan.yotsuba.data.vault

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.ImageDecoder
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.os.ParcelFileDescriptor
import android.util.Log
import dev.stan.yotsuba.domain.model.isPdf
import dev.stan.yotsuba.domain.model.isVideoExt
import java.io.ByteArrayOutputStream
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

    /**
     * What the grid shows for a file it can't show itself: a video's first frame, a PDF's first
     * page, or a small version of a picture that is on the server only. Empty when none could be made. The name
     * is older than the pictures' own format; whoever reads one looks at the bytes.
     */
    fun still(id: String): File = File(stills, "$id.jpg")

    /**
     * Runs [write] against a temporary file and moves the result into place, so a file under
     * its final name is always complete. The temporary one has a name of its own: the sync and
     * the viewer may be fetching the same file. Returns what the file says about itself.
     */
    suspend fun store(id: String, ext: String, write: suspend (File) -> Unit): Probe {
        media.mkdirs()
        stills.mkdirs()
        val tmp = File.createTempFile("$id-", ".$PART", media)
        try {
            write(tmp)
            if (tmp.length() == 0L) throw IOException("empty file")
            val target = media(id, ext)
            if (!tmp.renameTo(target)) throw IOException("cannot move the file into the vault")
            if (isVideoExt(ext)) return probeVideo(target, still(id))
            if (isPdf(ext)) captureFirstPage(target, still(id))
            return imageBounds(target)
        } finally {
            tmp.delete()
        }
    }

    fun delete(id: String, ext: String) {
        media(id, ext).delete()
        still(id).delete()
    }

    /** A small picture of a file that is here, or null when nothing can make one. */
    fun preview(id: String, ext: String): ByteArray? {
        val still = still(id)
        return if (still.length() > 0) still.readBytes() else if (isVideoExt(ext)) null else shrink(media(id, ext))
    }

    /** Keeps [picture] for the grid. Null is kept too, as an empty file: trying again is no use. */
    fun storePreview(id: String, picture: ByteArray?) {
        stills.mkdirs()
        val tmp = File.createTempFile("$id-", ".$PART", stills)
        tmp.writeBytes(picture ?: ByteArray(0))
        if (!tmp.renameTo(still(id))) throw IOException("cannot keep the preview")
    }

    /** Deletes the file and leaves its preview. */
    fun letGo(id: String, ext: String) {
        if (!still(id).exists()) storePreview(id, preview(id, ext))
        media(id, ext).delete()
    }

    /** Removes what a process that died halfway through storing left behind before [before]. */
    fun deleteUnfinished(before: Long) = listOf(media, stills).forEach { folder ->
        folder.listFiles { file -> file.extension == PART && file.lastModified() < before }?.forEach { it.delete() }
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

private const val PREVIEW_EDGE = 384

/**
 * [picture] made small enough to keep one for every file there is. WebP, as a transparent
 * picture would otherwise turn black.
 */
private fun shrink(picture: File): ByteArray? = try {
    val small = ImageDecoder.decodeBitmap(ImageDecoder.createSource(picture)) { decoder, info, _ ->
        val scale = PREVIEW_EDGE.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) {
            decoder.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val bytes = ByteArrayOutputStream()
    small.compress(Bitmap.CompressFormat.WEBP_LOSSY, 75, bytes)
    small.recycle()
    bytes.toByteArray()
} catch (e: IOException) {
    Log.w("VaultFiles", "No preview of this picture", e)
    null
}

private const val STILL_EDGE = 512

/** Saves the first page of [pdf] as [still]. One with a password, or broken, still counts as saved. */
private fun captureFirstPage(pdf: File, still: File) {
    try {
        PdfRenderer(ParcelFileDescriptor.open(pdf, ParcelFileDescriptor.MODE_READ_ONLY)).use { document ->
            document.openPage(0).use { page ->
                val scale = STILL_EDGE.toFloat() / maxOf(page.width, page.height)
                val picture = Bitmap.createBitmap(
                    (page.width * scale).toInt().coerceAtLeast(1), (page.height * scale).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888,
                )
                // A page has no ground of its own.
                picture.eraseColor(Color.WHITE)
                page.render(picture, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                still.outputStream().use { picture.compress(Bitmap.CompressFormat.JPEG, 85, it) }
                picture.recycle()
            }
        }
    } catch (e: Exception) {
        Log.w("VaultFiles", "No still for this document", e)
    }
}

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
