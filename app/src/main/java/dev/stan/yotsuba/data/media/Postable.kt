package dev.stan.yotsuba.data.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ImageDecoder
import android.media.ExifInterface
import dev.stan.yotsuba.domain.model.isPdf
import dev.stan.yotsuba.domain.model.isPostable
import dev.stan.yotsuba.domain.model.isVideoExt
import java.io.File
import java.io.IOException

/** What 4chan takes as it is. Anything else that is a picture becomes a JPEG. */
private val TAKEN = setOf(".jpg", ".jpeg", ".png")

/** What a camera or an editor writes into a picture, and what a stranger should not get. */
private val TRACES = listOf(
    ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_SOFTWARE, ExifInterface.TAG_DATETIME,
    ExifInterface.TAG_DATETIME_ORIGINAL, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_ARTIST,
)

/** Large enough to read a page of text, and a 50 megapixel photo still fits in memory. */
private const val LONGEST_EDGE = 4096

/**
 * Rewrites [file] in place when 4chan would refuse it, or when a photo says which camera took it
 * and when. Returns the extension it goes by now. Videos and gifs are left alone.
 */
fun makePostable(file: File, ext: String, limit: (ext: String) -> Long): String {
    if (!isPostable(ext)) throw IOException("4chan does not take $ext")
    if (isVideoExt(ext) || isPdf(ext) || ext == ".gif") return ext
    val max = limit(ext)
    val fits = max <= 0 || file.length() <= max
    if (ext in TAKEN && fits && !hasTraces(file)) return ext
    val picture = ImageDecoder.decodeBitmap(ImageDecoder.createSource(file)) { decoder, info, _ ->
        val scale = LONGEST_EDGE.toFloat() / maxOf(info.size.width, info.size.height)
        if (scale < 1) decoder.setTargetSize((info.size.width * scale).toInt(), (info.size.height * scale).toInt())
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
    }
    writeJpeg(picture, file, limit(".jpg"))
    return ".jpg"
}

private fun hasTraces(file: File): Boolean =
    runCatching { ExifInterface(file.path) }.getOrNull()?.let { exif -> TRACES.any { exif.getAttribute(it) != null } } == true

/** Smaller each time until it is within [max]. */
private fun writeJpeg(picture: Bitmap, to: File, max: Long) {
    var scale = 1f
    do {
        val width = (picture.width * scale).toInt().coerceAtLeast(1)
        val height = (picture.height * scale).toInt().coerceAtLeast(1)
        // Drawn on white: a JPEG has no transparency, and would show black for it.
        val page = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(page).apply {
            drawColor(Color.WHITE)
            drawBitmap(Bitmap.createScaledBitmap(picture, width, height, true), 0f, 0f, null)
        }
        to.outputStream().use { page.compress(Bitmap.CompressFormat.JPEG, 90, it) }
        scale *= 0.8f
    } while (max in 1..<to.length() && scale > 0.1f)
}
