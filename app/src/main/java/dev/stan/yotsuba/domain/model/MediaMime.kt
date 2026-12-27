package dev.stan.yotsuba.domain.model

/** The MIME type for a file extension (with its dot); anything unfamiliar is a blob. */
fun mimeOf(ext: String): String = when (ext.lowercase()) {
    ".jpg", ".jpeg" -> "image/jpeg"
    ".png" -> "image/png"
    ".gif" -> "image/gif"
    ".webp" -> "image/webp"
    ".heic" -> "image/heic"
    ".avif" -> "image/avif"
    ".webm" -> "video/webm"
    ".mp4", ".m4v" -> "video/mp4"
    ".mov" -> "video/quicktime"
    ".mkv" -> "video/x-matroska"
    ".3gp" -> "video/3gpp"
    else -> "application/octet-stream"
}
