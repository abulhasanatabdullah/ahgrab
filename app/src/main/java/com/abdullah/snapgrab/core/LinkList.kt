package com.abdullah.snapgrab.core

/**
 * Picks the links out of pasted or shared text that may hold several of them, one per
 * line or mixed with words.
 *
 * Only a text with two or more different links is treated as a list; with one link every
 * caller keeps doing what it did before.
 */
object LinkList {

    data class Found(
        /** The different links, in the order they appear, at most [PlaylistSupport.MAX_ENTRIES]. */
        val links: List<String>,
        /** True when the text had more different links than [links] holds. */
        val truncated: Boolean,
        /** How many links the text had, repeats included. */
        val occurrences: Int,
    ) {
        val isList: Boolean get() = links.size >= 2
    }

    // A link also ends where the next one starts after a comma or the like, so
    // "https://a,https://b" is two links while "?next=https://b" stays one.
    private val LINK = Regex(
        """https?://(?:(?![,;|।]https?://)[^\s<>"'“”‘’])+""",
        RegexOption.IGNORE_CASE,
    )

    private val BRACKETS = mapOf(')' to '(', ']' to '[', '}' to '{')

    private const val PUNCTUATION = ".,;:!?|*…।"

    fun find(text: String): Found {
        val seen = HashSet<String>()
        val links = mutableListOf<String>()
        var occurrences = 0
        for (match in LINK.findAll(text)) {
            val link = trimEnd(match.value)
            if (!LinkCheck.isDownloadable(link)) continue
            occurrences++
            // The same video under two addresses (youtu.be and a watch link) is one.
            val key = DownloadKey.normalize(link).ifBlank { link }
            if (seen.add(key)) links += link
        }
        return Found(
            links = links.take(PlaylistSupport.MAX_ENTRIES),
            truncated = links.size > PlaylistSupport.MAX_ENTRIES,
            occurrences = occurrences,
        )
    }

    /** Drops the punctuation of the sentence around a link, keeping brackets it opened itself. */
    private fun trimEnd(raw: String): String {
        var link = raw
        while (link.isNotEmpty()) {
            val last = link.last()
            val opener = BRACKETS[last]
            val drop = when {
                last in PUNCTUATION -> true
                opener != null -> link.count { it == last } > link.count { it == opener }
                else -> false
            }
            if (!drop) break
            link = link.dropLast(1)
        }
        return link
    }
}
