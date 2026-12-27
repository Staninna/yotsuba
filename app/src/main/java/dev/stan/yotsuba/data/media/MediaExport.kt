package dev.stan.yotsuba.data.media

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import dev.stan.yotsuba.domain.model.isVideoExt
import dev.stan.yotsuba.domain.model.mimeOf
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** A file and the name it should carry outside the app. */
data class Outgoing(val file: File, val name: String, val ext: String)

/** Hands files to other apps: through the share sheet, or into the phone's gallery. */
class MediaExport(private val context: Context) {

    private val shareDir = File(context.cacheDir, "share")

    /**
     * A share sheet intent for [files]. They are copied out under their real names first: the
     * vault's own names mean nothing to anyone, and another app gets no door into it.
     */
    suspend fun shareIntent(files: List<Outgoing>): Intent = withContext(Dispatchers.IO) {
        shareDir.deleteRecursively()
        shareDir.mkdirs()
        val uris = files.mapIndexed { index, out ->
            // One folder each, so two files of the same name do not meet.
            val copy = File(File(shareDir, "$index").apply { mkdirs() }, safeName(out.name + out.ext))
            out.file.copyTo(copy, overwrite = true)
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", copy)
        }
        val types = files.map { mimeOf(it.ext) }.distinct()
        val send = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris.single())
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList<Uri>(uris))
        }
        send.type = types.singleOrNull() ?: types.map { it.substringBefore('/') }.distinct().singleOrNull()?.let { "$it/*" } ?: "*/*"
        send.clipData = ClipData.newRawUri(null, uris.first()).apply { uris.drop(1).forEach { addItem(ClipData.Item(it)) } }
        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        Intent.createChooser(send, null)
    }

    /** Copies into `Pictures/Yotsuba` or `Movies/Yotsuba`; a row that could not be filled goes again. */
    suspend fun toGallery(files: List<Outgoing>) = withContext(Dispatchers.IO) { files.forEach(::toGallery) }

    private fun toGallery(out: Outgoing) {
        val video = isVideoExt(out.ext)
        val collection = if (video) {
            MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        } else {
            MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        }
        val folder = if (video) Environment.DIRECTORY_MOVIES else Environment.DIRECTORY_PICTURES
        val resolver = context.contentResolver
        val row = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, safeName(out.name + out.ext))
            put(MediaStore.MediaColumns.MIME_TYPE, mimeOf(out.ext))
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/Yotsuba")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        val uri = try {
            resolver.insert(collection, row)
        } catch (e: IllegalArgumentException) {
            // Neither a picture nor a video, by its extension.
            throw IOException("the gallery does not take ${out.ext}", e)
        } ?: throw IOException("the gallery refused the file")
        try {
            resolver.openOutputStream(uri)?.use { sink -> out.file.inputStream().use { it.copyTo(sink) } }
                ?: throw IOException("cannot write $uri")
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
        } catch (e: Exception) {
            resolver.delete(uri, null, null)
            throw e
        }
    }

    private fun safeName(name: String): String =
        name.replace(ILLEGAL, "_").trim().trimStart('.').takeLast(MAX_NAME).ifEmpty { "file" }

    private companion object {
        val ILLEGAL = Regex("""[\\/:*?"<>|\p{Cntrl}]""")
        const val MAX_NAME = 120
    }
}
