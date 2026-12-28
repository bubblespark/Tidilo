package me.bubblespark.tidilo.data.keywordmodel

import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Splitting text that is already normalized. Normalizing needs Android; see `KeywordTaggerTest`. */
class KeywordTokenizerTest {
    @get:Rule val folder = TemporaryFolder()

    private fun plain(text: String) = NormalizedText(text, IntArray(text.length) { it }, IntArray(text.length) { it + 1 })

    /** The first piece has the id 4. */
    private fun encode(title: NormalizedText, description: String = "", maxPieces: Int = 256, vocabulary: List<String>): KeywordPieces {
        val file = folder.newFile().apply { writeText(vocabulary.joinToString("\n", postfix = "\n") { it.replace(' ', '\t') }) }
        return KeywordVocabulary(file).encode(title, plain(description), title.text.length + 1, maxPieces)
    }

    private fun KeywordPieces.ranges() = from.zip(to)

    @Test fun theHighestSumWinsOverTheLongestPiece() {
        val pieces = encode(plain("abc"), vocabulary = listOf("▁ab -5", "c -3", "▁a -1", "bc -1"))

        assertEquals(listOf<Long>(1, 6, 7, 2, 2), pieces.ids.toList())
        assertEquals(listOf(-1 to -1, 0 to 1, 1 to 3, -1 to -1, -1 to -1), pieces.ranges())
    }

    @Test fun ofEqualSumsThePieceThatStartsFirstStays() {
        val pieces = encode(plain("abc"), vocabulary = listOf("▁ab -2", "c -2", "▁a -2", "bc -2"))

        assertEquals(listOf<Long>(1, 6, 7, 2, 2), pieces.ids.toList())
    }

    @Test fun unknownCharactersSideBySideAreOnePiece() {
        val pieces = encode(plain("a\uD83C\uDFAE?b"), vocabulary = listOf("▁a -1", "b -1"))

        assertEquals(listOf<Long>(1, 4, 3, 5, 2, 2), pieces.ids.toList())
        assertEquals(1 to 4, pieces.ranges()[2])
    }

    @Test fun spacesBelongToNoRange() {
        val pieces = encode(plain("a b a"), vocabulary = listOf("▁ -1", "▁a -1", "b -1"))

        assertEquals(listOf<Long>(1, 5, 4, 6, 5, 2, 2), pieces.ids.toList())
        assertEquals(listOf(0 to 1, -1 to -1, 2 to 3, 4 to 5), pieces.ranges().subList(1, 5))
    }

    @Test fun rangesPointAtTheOriginalText() {
        // "ab" came from five units, and the description starts behind the line break.
        val title = NormalizedText("ab", intArrayOf(1, 3), intArrayOf(3, 5))
        val file = folder.newFile().apply { writeText("▁ab\t-1\n") }

        val pieces = KeywordVocabulary(file).encode(title, plain("ab"), 6, 256)

        assertEquals(listOf(1 to 5, 6 to 8), pieces.ranges().filter { it.first >= 0 })
    }

    @Test fun textBehindTheLimitChangesNothing() {
        // One unknown piece reaches over the limit, so its range would show every character that is read behind it.
        val start = "a" + "?".repeat(9_999)
        val (first, second) = listOf("?".repeat(50) + " a", "a".repeat(1_000)).map { behind ->
            encode(plain("a"), readablePart(start + behind), vocabulary = listOf("▁a -1", "a -1"))
        }

        assertEquals(first.ids.toList(), second.ids.toList())
        assertEquals(first.ranges(), second.ranges())
        assertEquals(listOf(0 to 1, -1 to -1, 2 to 3, 3 to 10_002, -1 to -1), first.ranges().drop(1))
    }

    @Test fun emptyTextHasNoPieceAndLongTextIsCut() {
        val vocabulary = listOf("▁a -1")

        assertEquals(listOf<Long>(1, 2, 2), encode(plain(""), vocabulary = vocabulary).ids.toList())
        assertEquals(listOf<Long>(1, 4, 4), encode(plain("a a a"), "a", maxPieces = 3, vocabulary = vocabulary).ids.toList())
    }
}
