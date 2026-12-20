package me.bubblespark.tidilo.data.db

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LegacyEntitySpellingsTest {
    @Test fun binaryLexicalTieUsesUtf8OrderForSupplementarySpellings() {
        assertTrue(compareBinarySpellings("\uFF21", "\uD835\uDC00") < 0)
        assertTrue(compareBinarySpellings("\uD835\uDC00", "\uFF21") > 0)
        assertEquals(0, compareBinarySpellings("\uD835\uDC00", "\uD835\uDC00"))
    }
}
