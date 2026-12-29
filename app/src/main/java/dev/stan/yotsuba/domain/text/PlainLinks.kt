package dev.stan.yotsuba.domain.text

import dev.stan.yotsuba.domain.model.PostAnnotation
import dev.stan.yotsuba.domain.model.PostSegment
import dev.stan.yotsuba.domain.model.PostText

/** What [PostHtmlParser] makes of the `<wbr>` that 4chan puts in every long word. */
private const val BREAK = '\u200B'

/** One in twenty is written without `https://`. Then it needs a known ending and a path, or `and/or` is a link. */
private val ADDRESS = Regex(
    """(?:https?://|(?<![\w@./\u200B-])(?:[a-z0-9-]+\.)+(?:com|org|net|io|be|gg|tv|moe)/)[^\s\u00A0<>"“”]+""",
    RegexOption.IGNORE_CASE,
)

/**
 * 4chan sends a web address as plain text, and its own page makes the link. So does this, when a
 * post is drawn: a thread that was saved without links has them too.
 */
fun PostText.withLinks(): PostText =
    if (segments.none { '/' in it.text }) this else PostText(segments.flatMap { it.withLinks() })

private fun PostSegment.withLinks(): List<PostSegment> {
    if (annotation != null && annotation !is PostAnnotation.Spoiler) return listOf(this)
    val parts = mutableListOf<PostSegment>()
    var at = 0
    fun plainTo(end: Int) {
        if (end > at) parts += copy(text = text.substring(at, end))
    }
    ADDRESS.findAll(text).forEach { match ->
        val address = match.value.withoutTail()
        if (address.endsWith("//")) return@forEach
        plainTo(match.range.first)
        val url = address.filterNot { it == BREAK }
        parts += copy(text = address, annotation = PostAnnotation.Link(if (url.substringBefore('/').endsWith(':')) url else "https://$url"))
        at = match.range.first + address.length
    }
    plainTo(text.length)
    return parts
}

/** Without the end of the sentence the address is in. A bracket stays when the address opened it. */
private fun String.withoutTail(): String {
    var end = length
    while (end > 0) {
        val opened = when (this[end - 1]) {
            BREAK, '.', ',', ';', ':', '!', '?', '\'' -> null
            ')' -> '('
            ']' -> '['
            else -> break
        }
        val part = substring(0, end)
        if (opened != null && part.count { it == opened } >= part.count { it == part.last() }) break
        end--
    }
    return substring(0, end)
}
