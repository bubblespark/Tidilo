package me.bubblespark.tidilo.data.keywordmodel

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordNamesTest {
    private fun JSONArray.rows() = (0 until length()).map(::getJSONArray)

    @Test fun namesMatchTheReferenceData() {
        for (file in listOf("names.json", "marks.json")) {
            val cases = JSONArray(javaClass.getResource("/keyword-model/$file")!!.readText())
            assertTrue(cases.length() > 0)
            for (i in 0 until cases.length()) {
                val case = cases.getJSONObject(i)
                val marks = case.getJSONArray("marks").rows().map { KeywordMark(it.getInt(0), it.getInt(1), it.getDouble(2), it.getString(3)) }
                val expected = case.getJSONArray("names").rows()
                val label = "$file: ${case.optString("case", case.optString("id"))}"

                val names = WANTED_KEYWORD_MODEL.names(case.getString("title") + "\n" + case.getString("description"), marks)

                assertEquals(label, expected.map { it.getString(0) }, names.map { it.value })
                for ((row, name) in expected.zip(names)) assertEquals(label, row.getDouble(2), name.percentage, 0.000051)
            }
        }
    }
}
