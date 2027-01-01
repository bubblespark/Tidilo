package me.bubblespark.tidilo.ui.screens.library

import org.junit.Assert.assertEquals
import org.junit.Test

class AnimatedChipGroupTest {
    private fun check(shown: String, current: String, expected: String) =
        assertEquals("$shown to $current", expected.map(Char::toString), mergeLeaving(shown.map(Char::toString), current.map(Char::toString)))

    @Test fun addedNamesKeepTheOrderOfTheCurrentOnes() {
        check("ab", "abc", "abc")
        check("", "a", "a")
    }

    @Test fun aLeavingNameStaysBehindTheOneItFollowed() {
        check("abc", "ac", "abc")
        check("abcd", "ad", "abcd")
        check("ab", "b", "ab")
        check("a", "", "a")
        check("abc", "ca", "cab")
    }
}
