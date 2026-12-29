package me.bubblespark.tidilo.data.keywordmodel

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Test

class KeywordModelCheckTest {
    /** Its percentage is the score, because a is 0 and b is 1. */
    private val model = KeywordModel(1, KeywordModelFile(0, ""), KeywordModelFile(0, ""), 0.0, 1.0, 256, emptyList(),
        KeywordModelCheck("Foo and Bar on a Baz box", "", listOf("Foo", "Bar", "Baz")))

    private fun confidence(vararg marks: Pair<IntRange, Double>) =
        model.confidence(marks.map { (place, score) -> KeywordMark(place.first, place.last + 1, score, "product") })

    @Test fun theLowestOfTheWordsCounts() {
        assertEquals(0.91, confidence(0..2 to 0.99, 8..10 to 0.91, 17..19 to 0.95), 1e-9)
    }

    @Test fun aLongerMarkCoversItsWord() {
        assertEquals(0.95, confidence(0..2 to 0.99, 8..10 to 0.98, 17..23 to 0.95), 1e-9)
        assertEquals(0.97, confidence(0..10 to 0.97, 17..19 to 0.98), 1e-9)
    }

    @Test fun aWordWithoutAMarkOrWithHalfOfOneCountsAsZero() {
        assertEquals(0.0, confidence(), 0.0)
        assertEquals(0.0, confidence(0..2 to 0.99, 8..10 to 0.99), 0.0)
        assertEquals(0.0, confidence(0..2 to 0.99, 8..10 to 0.99, 17..18 to 0.99), 0.0)
        assertEquals(0.0, confidence(0..2 to 0.99, 8..10 to 0.99, 18..23 to 0.99), 0.0)
    }

    @Test fun theWantedModelReadsTheTextOfTheReferenceData() {
        val cases = JSONArray(javaClass.getResource("/keyword-model/marks.json")!!.readText())
        val case = (0 until cases.length()).map(cases::getJSONObject).single { it.getString("id") == "self-check" }
        val check = WANTED_KEYWORD_MODEL.check
        assertEquals(case.getString("title"), check.title)
        assertEquals(case.getString("description"), check.description)
        assertEquals(case.getJSONArray("kept").let { all -> (0 until all.length()).map(all::getString) }, check.words)

        val marks = case.getJSONArray("marks").let { all -> (0 until all.length()).map(all::getJSONArray) }
            .map { KeywordMark(it.getInt(0), it.getInt(1), it.getDouble(2), it.getString(3)) }
        assertEquals(0.9678, WANTED_KEYWORD_MODEL.confidence(marks), 0.00005)
    }
}
