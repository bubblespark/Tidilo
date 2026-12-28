package me.bubblespark.tidilo.data.keywordmodel

import kotlin.math.exp
import kotlin.math.roundToLong

/**
 * A name in title + "\n" + description, from [start] to [end] in UTF-16 units.
 *
 * [score] is the raw score of the model. [KeywordModel.percentage] turns it into the value that limits are compared with.
 */
internal data class KeywordMark(val start: Int, val end: Int, val score: Double, val kind: String)

private class Word(val start: Int, val end: Int, val kinds: DoubleArray, val beginsName: Boolean) {
    val score = kinds.sum()
}

private val floors = doubleArrayOf(0.3, 0.2, 0.1, 0.05, 0.02)

// Not \d, which knows full-width digits on Android only.
private val version = Regex("""v?\p{Nd}+(\.\p{Nd}+)*[a-z]?""")

// Accents count, full-width letters do not.
private fun isLatin(char: Char) =
    char.code < 0x250 && (char.isLetterOrDigit() || Character.getType(char).toByte() == Character.OTHER_NUMBER)

/**
 * Reads the output of the model: for each piece one value for "no name" and two for each kind, "begins" and "goes on".
 * Only the first kinds of the model are in [kinds]; the others become no mark.
 */
internal fun readMarks(logits: Array<FloatArray>, pieces: KeywordPieces, text: String, kinds: List<String>): List<KeywordMark> {
    val words = words(logits, pieces, text, kinds.size)
    val marks = mutableListOf<KeywordMark>()
    for (floor in floors) {
        marks += marksFrom(floor, words, text, kinds).filter { weak -> marks.none { weak.start < it.end && weak.end > it.start } }
    }
    return marks.sortedBy { it.start }
}

private class PieceGroup(val start: Int, var end: Int, val pieces: MutableList<Int>)

private fun words(logits: Array<FloatArray>, pieces: KeywordPieces, text: String, kinds: Int): List<Word> {
    val groups = mutableListOf<PieceGroup>()
    for (piece in pieces.ids.indices) {
        val start = pieces.from[piece]
        if (start < 0) continue
        val end = pieces.to[piece]
        val last = groups.lastOrNull()
        if (last != null && start < last.end) {
            // One character can become several, and the pieces can split between them.
            last.pieces += piece
            last.end = maxOf(last.end, end)
        } else if (last != null && start == last.end && isLatin(text[start - 1]) && isLatin(text[start])) {
            last.pieces += piece
            last.end = end
        } else {
            groups += PieceGroup(start, end, mutableListOf(piece))
        }
    }
    return groups.map { group ->
        val chances = group.pieces.map { softmax(logits[it]) }
        Word(
            start = group.start,
            end = group.end,
            kinds = DoubleArray(kinds) { kind -> chances.sumOf { it[1 + 2 * kind] + it[2 + 2 * kind] } / chances.size },
            beginsName = (0 until kinds).sumOf { chances[0][1 + 2 * it] } >= (0 until kinds).sumOf { chances[0][2 + 2 * it] }
        )
    }
}

private fun marksFrom(floor: Double, words: List<Word>, text: String, kinds: List<String>): List<KeywordMark> {
    val names = mutableListOf<MutableList<Word>>()
    var open = false
    for (word in words) {
        // This way round, so that a score that is not a number becomes no mark.
        if (!(word.score >= floor)) {
            open = false
            continue
        }
        val gap = if (open) text.substring(names.last().last().end, word.start) else ""
        val goesOn = open && gap.all { isKeywordSpace(it.code) } && '\n' !in gap &&
            (!word.beginsName || (gap.isEmpty() || gap == " ") && version.matches(text.substring(word.start, word.end)))
        if (goesOn) names.last() += word else names += mutableListOf(word)
        open = true
    }
    return names.map { name ->
        val kind = kinds.indices.maxBy { kind -> name.sumOf { it.kinds[kind] } }
        val score = name.sumOf { it.score } / name.size
        KeywordMark(name.first().start, name.last().end, (score * 10_000).roundToLong() / 10_000.0, kinds[kind])
    }
}

private fun softmax(logits: FloatArray): DoubleArray {
    val top = logits.max()
    val powers = DoubleArray(logits.size) { exp((logits[it] - top).toDouble()) }
    val sum = powers.sum()
    return DoubleArray(logits.size) { powers[it] / sum }
}
