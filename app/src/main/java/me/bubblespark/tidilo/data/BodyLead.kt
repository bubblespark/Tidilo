package me.bubblespark.tidilo.data

import java.text.BreakIterator
import java.util.Locale

/** Longest body lead stored as the description of a page that declares none. */
const val BODY_LEAD_MAX_CHARS = 200
private const val BODY_LEAD_MAX_SENTENCES = 2
private const val ELLIPSIS = "…"

/**
 * Returns the first one or two whole sentences of [body] that fit in [BODY_LEAD_MAX_CHARS].
 * A first sentence that does not fit is cut at a word boundary and ends with an ellipsis.
 */
fun bodyLead(body: String): String {
    val text = body.trim()
    if (text.isEmpty()) return ""
    val sentences = BreakIterator.getSentenceInstance(Locale.ROOT).apply { setText(text) }
    var end = 0
    repeat(BODY_LEAD_MAX_SENTENCES) {
        val next = sentences.next()
        if (next == BreakIterator.DONE || text.substring(0, next).trimEnd().length > BODY_LEAD_MAX_CHARS) {
            return if (end > 0) text.substring(0, end).trimEnd() else cutAtWord(text)
        }
        end = next
    }
    return text.substring(0, end).trimEnd()
}

private fun cutAtWord(text: String): String {
    val limit = BODY_LEAD_MAX_CHARS - ELLIPSIS.length
    val words = BreakIterator.getWordInstance(Locale.ROOT).apply { setText(text) }
    val boundary = words.preceding(limit + 1).takeIf { it > 0 } ?: limit
    return text.substring(0, boundary).trimEnd() + ELLIPSIS
}
