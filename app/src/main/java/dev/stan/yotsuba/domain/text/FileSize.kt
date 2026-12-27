package dev.stan.yotsuba.domain.text

object FileSize {
    private const val KB = 1024.0
    private const val MB = KB * 1024
    private const val GB = MB * 1024

    fun format(bytes: Long): String = when {
        bytes < KB -> "$bytes B"
        bytes < MB -> "%.0f KB".format(bytes / KB)
        bytes < GB -> "%.1f MB".format(bytes / MB)
        else -> "%.1f GB".format(bytes / GB)
    }
}
