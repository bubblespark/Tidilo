package me.bubblespark.tidilo.data.keywordmodel

import kotlin.math.ln
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordMarksTest {
    private val kinds = WANTED_KEYWORD_MODEL.kinds

    /** One piece of the text with the chances that the model gives it. */
    private class Piece(val text: String, val begins: Double, val goesOn: Double, val kind: Int = 0)

    private fun marks(text: String, vararg pieces: Piece): List<KeywordMark> {
        var at = 0
        val ranges = pieces.map { piece ->
            val start = text.indexOf(piece.text, at).also { check(it >= 0) }
            at = start + piece.text.length
            start to at
        }
        val logits = Array(pieces.size) { i ->
            FloatArray(29) { -30f }.also {
                val piece = pieces[i]
                it[0] = ln(1 - piece.begins - piece.goesOn).toFloat()
                it[1 + 2 * piece.kind] = ln(piece.begins).toFloat()
                it[2 + 2 * piece.kind] = ln(piece.goesOn).toFloat()
            }
        }
        val input = KeywordPieces(LongArray(pieces.size), IntArray(pieces.size) { ranges[it].first }, IntArray(pieces.size) { ranges[it].second })
        return readMarks(logits, input, text, kinds)
    }

    private fun List<KeywordMark>.texts(text: String) = map { text.substring(it.start, it.end) }

    @Test fun aLatinWordHasTheMeanOfItsPieces() {
        assertEquals(
            listOf(KeywordMark(0, 6, 0.7, "product")),
            marks("GitHub", Piece("Git", 0.8, 0.1), Piece("Hub", 0.3, 0.2))
        )
        // Without the word rule, "ニー" begins a name of its own.
        assertEquals(listOf("ソ", "ニー"), marks("ソニー", Piece("ソ", 0.8, 0.1), Piece("ニー", 0.6, 0.2)).texts("ソニー"))
        assertEquals(listOf("Tidilo²"), marks("Tidilo²", Piece("Tidilo", 0.8, 0.1), Piece("²", 0.6, 0.2)).texts("Tidilo²"))
    }

    @Test fun wordsGoOnOverASpaceButNotOverALineOrASign() {
        val parts = arrayOf(Piece("Foo", 0.8, 0.1), Piece("Bar", 0.1, 0.8))

        for (text in listOf("Foo Bar", "Foo \u3000 Bar")) assertEquals(listOf(text), marks(text, *parts).texts(text))
        for (text in listOf("Foo\nBar", "Foo, Bar")) assertEquals(listOf("Foo", "Bar"), marks(text, *parts).texts(text))
    }

    @Test fun aVersionNumberGoesOnWithTheName() {
        fun split(name: String, gap: String, number: String) =
            marks(name + gap + number, Piece(name, 0.8, 0.1), Piece(number, 0.5, 0.4)).texts(name + gap + number)

        for (number in listOf("4", "4.2b", "v4.2", "４")) assertEquals(listOf("Foo $number"), split("Foo", " ", number))
        for (other in listOf("V2", "1,2", "Bar")) assertEquals(listOf("Foo", other), split("Foo", " ", other))
        assertEquals(listOf("Foo", "4"), split("Foo", "  ", "4"))
        assertEquals(listOf("Foo", "4"), split("Foo", "\n", "4"))
    }

    @Test fun aWeakMarkIsTakenOnlyWhereNoStrongerOneLies() {
        // At a lower floor "Foo Bar" would be one mark; "Foo" is already taken.
        val text = "Foo Bar Baz Qux"
        val found = marks(text, Piece("Foo", 0.8, 0.1), Piece("Bar", 0.05, 0.1), Piece("Baz", 0.1, 0.05), Piece("Qux", 0.005, 0.005))

        assertEquals(listOf(KeywordMark(0, 3, 0.9, "product"), KeywordMark(8, 11, 0.15, "product")), found)
    }

    @Test fun onlyTheKindsOfTheModelBecomeMarks() {
        assertEquals(emptyList<KeywordMark>(), marks("Foo", Piece("Foo", 0.8, 0.1, kind = 5)))
        assertEquals("event", marks("Foo Bar", Piece("Foo", 0.3, 0.1), Piece("Bar", 0.1, 0.8, kind = 4)).single().kind)
    }

    @Test fun piecesOfOneCharacterAreOneWord() {
        val logits = Array(2) { FloatArray(29) { -30f }.also { it[1] = 0f } }

        val found = readMarks(logits, KeywordPieces(LongArray(2), intArrayOf(0, 0), intArrayOf(1, 1)), "㍿", kinds)

        assertEquals(listOf(KeywordMark(0, 1, 1.0, "product")), found)
    }

    /** "Ⅱ" became "II", and the second piece holds one half of it and the letter behind it. */
    @Test fun aPieceThatStartsInsideACharacterKeepsTheLettersBehindIt() {
        fun output(begins: Double, goesOn: Double) =
            FloatArray(29) { -30f }.also { it[0] = ln(1 - begins - goesOn).toFloat(); it[1] = ln(begins).toFloat(); it[2] = ln(goesOn).toFloat() }
        val logits = arrayOf(output(0.8, 0.1), output(0.1, 0.8), output(0.1, 0.8), output(0.1, 0.8))
        val pieces = KeywordPieces(LongArray(4), intArrayOf(0, 0, 2, 4), intArrayOf(1, 2, 3, 7))

        assertEquals(listOf(KeywordMark(0, 7, 0.9, "product")), readMarks(logits, pieces, "ⅡDX Foo", kinds))
    }

    /** A runtime that is badly wrong on a phone can give no number at all. */
    @Test fun aScoreThatIsNoNumberBecomesNoMark() {
        fun output(chance: Double) = FloatArray(29) { -30f }.also { it[0] = ln(1 - chance).toFloat(); it[1] = ln(chance).toFloat() }
        val pieces = KeywordPieces(LongArray(3), intArrayOf(0, 4, 8), intArrayOf(3, 7, 11))
        val broken = output(0.9).also { it[5] = Float.NaN }

        assertEquals(listOf(KeywordMark(0, 3, 0.9, "product"), KeywordMark(8, 11, 0.8, "product")),
            readMarks(arrayOf(output(0.9), broken, output(0.8)), pieces, "Foo Bar Baz", kinds))
        assertEquals(emptyList<KeywordMark>(), readMarks(Array(3) { broken }, pieces, "Foo Bar Baz", kinds))
    }

    @Test fun percentagesMatchTheReferenceData() {
        var compared = 0
        for (file in listOf("marks.json", "names.json")) {
            val cases = JSONArray(javaClass.getResource("/keyword-model/$file")!!.readText())
            for (i in 0 until cases.length()) {
                val names = cases.getJSONObject(i).getJSONArray("names")
                for (j in 0 until names.length()) {
                    val (name, score, percentage) = names.getJSONArray(j).let { Triple(it.getString(0), it.getDouble(1), it.getDouble(2)) }
                    assertEquals(name, percentage, WANTED_KEYWORD_MODEL.percentage(score), 0.000051)
                    compared++
                }
            }
        }
        assertTrue(compared > 0)
    }
}
