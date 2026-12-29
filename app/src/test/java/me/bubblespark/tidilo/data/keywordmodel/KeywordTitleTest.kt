package me.bubblespark.tidilo.data.keywordmodel

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordTitleTest {
    @Test fun titlesMatchTheReferenceData() {
        val cases = JSONArray(javaClass.getResource("/keyword-model/titles.json")!!.readText())
        assertTrue(cases.length() > 0)
        for (i in 0 until cases.length()) {
            val case = cases.getJSONObject(i)
            val others = case.getJSONArray("otherTitles").let { all -> (0 until all.length()).map(all::getString) }
            assertEquals(case.getString("case"), case.getString("result"),
                titleForKeywords(case.getString("title"), case.getString("siteName"), others))
        }
    }

    /** A feed can send any length. */
    @Test fun aVeryLongTitleIsRead() {
        val long = "Fixing a chair ".repeat(20_000)
        assertEquals("A | $long", titleForKeywords("A | $long", "", listOf("B | Doors")))
        assertEquals("A", titleForKeywords("A | $long", "", listOf("B | $long")))
    }
}
