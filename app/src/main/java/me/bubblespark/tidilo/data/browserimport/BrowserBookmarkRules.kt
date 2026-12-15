package me.bubblespark.tidilo.data.browserimport

import java.text.BreakIterator

/** How a browser bookmark file becomes collections and dates in the Library. */
internal object BrowserBookmarkRules {
    private const val MAX_NAME_GRAPHEMES = 40
    private const val SEPARATOR = " › "

    /**
     * Distinct, valid collection titles for [paths], given in file order. A folder takes its own name; parents are prefixed
     * only while names collide, long names lose their start, and names that still collide get " (2)", " (3)".
     * [untitled] is the localized name of a folder without one.
     */
    fun collectionNames(paths: List<List<String>>, untitled: String): Map<List<String>, String> {
        val clean = paths.associateWith { path -> path.map { it.trim().ifEmpty { untitled } } }
        val depth = paths.associateWith { 1 }.toMutableMap()
        fun nameOf(path: List<String>) = clean.getValue(path).takeLast(depth.getValue(path)).joinToString(SEPARATOR)
        do {
            var raised = false
            paths.groupBy(::nameOf).values.filter { group -> group.map(clean::getValue).distinct().size > 1 }.flatten()
                .filter { depth.getValue(it) < it.size }
                .forEach { depth[it] = depth.getValue(it) + 1; raised = true }
        } while (raised)

        val used = mutableSetOf<String>()
        return paths.associateWith { path ->
            val full = nameOf(path)
            var name = shorten(full, MAX_NAME_GRAPHEMES)
            var copy = 1
            while (name in used) {
                val suffix = " (${++copy})"
                name = shorten(full, MAX_NAME_GRAPHEMES - suffix.length) + suffix
            }
            used += name
            name
        }
    }

    /**
     * `createdAt` of each bookmark in file order, from [addDates] in ms. A missing, non-positive, or future date becomes
     * [now] minus the position, so the file's first bookmark is the newest. Repeated dates step back 1 ms the same way.
     */
    fun createdAt(addDates: List<Long?>, now: Long): List<Long> {
        val seen = HashMap<Long, Int>()
        return addDates.mapIndexed { index, date ->
            if (date != null && date in 1..now) date - seen.merge(date, 1, Int::plus)!! + 1 else now - index
        }
    }

    /** [text], or "…" and its last graphemes when it has more than [max]. */
    private fun shorten(text: String, max: Int): String {
        val iterator = BreakIterator.getCharacterInstance().apply { setText(text) }
        val boundaries = generateSequence(iterator.first()) { iterator.next().takeIf { it != BreakIterator.DONE } }.toList()
        val graphemes = boundaries.size - 1
        return if (graphemes <= max) text else "…" + text.substring(boundaries[graphemes - (max - 1)])
    }
}
