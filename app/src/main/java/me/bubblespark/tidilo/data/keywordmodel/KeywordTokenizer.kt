package me.bubblespark.tidilo.data.keywordmodel

import android.icu.lang.UCharacter
import android.icu.text.Normalizer2
import java.io.File

/** [from] and [to] hold, for each UTF-16 unit of [text], the range of the original text it came from. */
internal class NormalizedText(val text: String, val from: IntArray, val to: IntArray)

/** The input of the model. A piece covers [from] to [to] of title + "\n" + description; both are -1 for a piece without text. */
internal class KeywordPieces(val ids: LongArray, val from: IntArray, val to: IntArray)

/** Asked before the types that are dropped, because some of these are control characters. */
internal fun isKeywordSpace(char: Int) = char in 0x09..0x0D || char in 0x1C..0x20 || char == 0x85 || Character.isSpaceChar(char)

// Half-width sound marks have no combining class, but become one character with the letter before them.
private fun joinsTheCharacterBefore(char: Int) =
    char == 0xFF9E || char == 0xFF9F || (char > 0x2FF && UCharacter.getCombiningClass(char) != 0)

private fun isDropped(char: Int) = when (Character.getType(char).toByte()) {
    Character.CONTROL, Character.FORMAT, Character.PRIVATE_USE, Character.UNASSIGNED, Character.SURROGATE -> true
    else -> false
}

// A feed can hold a description of a million characters, which would take seconds. The model reads about 1,000 of them.
private const val MAX_TEXT_LENGTH = 10_000

/** The part of a title or a description that is read at all. */
internal fun readablePart(text: String) = text.take(MAX_TEXT_LENGTH)

/** The form of a text that the vocabulary was made for. Runs on Android only. */
internal fun normalizeForKeywords(text: String): NormalizedText {
    val original = readablePart(text)
    val nfkc = Normalizer2.getNFKCInstance()
    val result = StringBuilder(original.length)
    val from = ArrayList<Int>(original.length)
    val to = ArrayList<Int>(original.length)
    var start = 0
    while (start < original.length) {
        var end = start + Character.charCount(original.codePointAt(start))
        while (end < original.length && joinsTheCharacterBefore(original.codePointAt(end))) {
            end += Character.charCount(original.codePointAt(end))
        }
        nfkc.normalize(original.substring(start, end)).codePoints().forEach { char ->
            val isSpace = isKeywordSpace(char)
            val skipped = if (isSpace) result.isEmpty() || result.last() == ' ' else isDropped(char)
            if (skipped) return@forEach
            result.appendCodePoint(if (isSpace) ' '.code else char)
            while (from.size < result.length) {
                from += start
                to += end
            }
        }
        start = end
    }
    val normalized = result.removeSuffix(" ").toString()
    return NormalizedText(normalized, IntArray(normalized.length) { from[it] }, IntArray(normalized.length) { to[it] })
}

/** Splits text into the pieces that the model of the same folder knows by their line in [file]. */
internal class KeywordVocabulary(file: File) {
    private class Piece(val id: Int, val score: Double)

    private val pieces = HashMap<String, Piece>()

    init {
        file.useLines { lines ->
            lines.forEachIndexed { line, text ->
                pieces[text.substringBefore('\t')] = Piece(FIRST_PIECE + line, text.substringAfter('\t').toDouble())
            }
        }
    }

    private val longest = pieces.keys.maxOf { it.length }
    private val unknownScore = pieces.values.minOf { it.score } - 10

    /** Positions of the description are counted from [descriptionStart]. */
    fun encode(title: NormalizedText, description: NormalizedText, descriptionStart: Int, maxPieces: Int): KeywordPieces {
        val ids = mutableListOf(START)
        val from = mutableListOf(-1)
        val to = mutableListOf(-1)
        for ((text, offset) in listOf(title to 0, description to descriptionStart)) {
            split(text.text) { id, start, end ->
                val first = (start until end).firstOrNull { text.text[it] != ' ' }
                ids += id
                from += if (first == null) -1 else offset + text.from[first]
                to += if (first == null) -1 else offset + text.to[end - 1]
            }
            ids += SEPARATOR
            from += -1
            to += -1
        }
        val size = minOf(maxPieces, ids.size)
        return KeywordPieces(LongArray(size) { ids[it].toLong() }, IntArray(size) { from[it] }, IntArray(size) { to[it] })
    }

    /** The split with the highest sum of scores (Viterbi). Of equal sums, the piece that starts first stays. */
    private fun split(normalized: String, add: (id: Int, start: Int, end: Int) -> Unit) {
        if (normalized.isEmpty()) return
        val text = SPACE + normalized.replace(' ', SPACE)
        val best = DoubleArray(text.length + 1) { Double.NEGATIVE_INFINITY }
        val id = IntArray(text.length + 1)
        val back = IntArray(text.length + 1)
        best[0] = 0.0
        for (start in text.indices) {
            if (best[start] == Double.NEGATIVE_INFINITY) continue // Between the two halves of one character.
            val next = start + Character.charCount(text.codePointAt(start))
            fun reach(end: Int, score: Double, piece: Int) {
                if (best[start] + score > best[end]) {
                    best[end] = best[start] + score
                    id[end] = piece
                    back[end] = start
                }
            }
            for (end in next..minOf(text.length, start + longest)) {
                pieces[text.substring(start, end)]?.let { reach(end, it.score, it.id) }
            }
            if (text.substring(start, next) !in pieces) reach(next, unknownScore, UNKNOWN)
        }
        val ends = ArrayList<Int>()
        var end = text.length
        while (end > 0) {
            // Unknown characters side by side are one piece.
            if (ends.isEmpty() || id[end] != UNKNOWN || id[ends.last()] != UNKNOWN) ends += end
            end = back[end]
        }
        var start = 0
        // Without the sign that was put in front.
        for (e in ends.asReversed()) {
            add(id[e], maxOf(start - 1, 0), e - 1)
            start = e
        }
    }

    private companion object {
        const val START = 1
        const val SEPARATOR = 2
        const val UNKNOWN = 3
        const val FIRST_PIECE = 4
        const val SPACE = '\u2581'
    }
}
