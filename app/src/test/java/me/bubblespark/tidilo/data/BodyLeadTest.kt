package me.bubblespark.tidilo.data

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BodyLeadTest {
    @Test fun takesTwoSentencesThatFit() {
        assertEquals("First one. Second one.", bodyLead("First one. Second one. Third one."))
    }

    @Test fun stopsBeforeASentenceThatWouldExceed200() {
        val first = "Short opening sentence."
        assertEquals(first, bodyLead("$first Word ${"word ".repeat(40).trim()}. Tail."))
    }

    @Test fun versionNumbersAndAbbreviationsDoNotEndASentence() {
        val body = "Android 14.0 ships e.g. new APIs for Node.js apps."
        assertEquals(body, bodyLead("$body X${"x".repeat(180)}."))
    }

    @Test fun japaneseSentencesSplitOnIdeographicFullStop() {
        assertEquals("これは最初の文です。次の文です。", bodyLead("これは最初の文です。次の文です。三つ目の文です。"))
    }

    @Test fun longFirstSentenceIsCutAtAWordBoundaryWithEllipsis() {
        val lead = bodyLead("alpha ".repeat(50).trim() + ". Next.")
        assertTrue(lead.length <= BODY_LEAD_MAX_CHARS)
        assertTrue(lead.endsWith("alpha…"))
    }

    @Test fun unbreakableFirstSentenceIsHardCut() {
        assertEquals("a".repeat(199) + "…", bodyLead("a".repeat(210)))
    }

    @Test fun blankBodyGivesEmpty() {
        assertEquals("", bodyLead("  "))
    }
}
