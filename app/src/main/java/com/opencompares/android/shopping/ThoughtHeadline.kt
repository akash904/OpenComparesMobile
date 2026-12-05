package com.opencompares.android.shopping

/**
 * The few words to show for what the agent is thinking about, from the summary of its reasoning
 * so far. Each part of a summary starts with a bold title ("**Comparing butter packs**") and
 * then a paragraph; the newest finished title is shown, else the start of the newest paragraph.
 */
object ThoughtHeadline {

    private val TITLE = Regex("""\*\*([^*\n]{3,80})\*\*""")

    fun of(summary: String): String? {
        TITLE.findAll(summary).lastOrNull()?.let { return it.groupValues[1].trim().trimEnd('.', ':') }
        val last = summary.split("\n\n").map { it.trim() }.lastOrNull { it.isNotEmpty() } ?: return null
        // Without a title, the paragraph's first sentence once it has one, cut at a word.
        val sentence = last.substringBefore(". ").takeIf { it.length >= MIN_CHARS } ?: return null
        return shortName(sentence.replace("*", ""), MAX_CHARS)
    }

    /** Fewer characters than this is a sentence still coming in. */
    private const val MIN_CHARS = 12

    private const val MAX_CHARS = 70
}
