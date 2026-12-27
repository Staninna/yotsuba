package dev.stan.yotsuba.domain.text

/**
 * What a typed query means to the full-text index: every word must occur, each as the start
 * of a word, so "think" finds "thinkpads". Quotes, minus signs and the index's own operators
 * are only text here. Null when there is nothing to look for.
 */
fun searchExpression(query: String): String? =
    query.split(SEPARATORS).filter { it.isNotEmpty() }.takeIf { it.isNotEmpty() }?.joinToString(" ") { "\"$it*\"" }

/** Everything the index itself splits words on: whatever is not a letter or a digit. */
private val SEPARATORS = Regex("""[^\p{L}\p{N}\p{M}]+""")
