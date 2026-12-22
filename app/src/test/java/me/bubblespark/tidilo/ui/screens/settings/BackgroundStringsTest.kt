package me.bubblespark.tidilo.ui.screens.settings

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class BackgroundStringsTest {
    private val pattern = Regex("<string name=\"(background_[a-z_]+)\">([^<]+)</string>")

    private fun strings(folder: String): Map<String, String> {
        val file = listOf("src", "app/src").map { File("$it/main/res/$folder/strings.xml") }.first { it.exists() }
        return pattern.findAll(file.readText()).associate { it.groupValues[1] to it.groupValues[2] }
    }

    @Test
    fun everyBackgroundStringIsTranslated() {
        val english = strings("values")
        val japanese = strings("values-ja")
        assertTrue(english.size >= 17)
        assertEquals(english.keys, japanese.keys)
        for ((name, text) in japanese) if (name != "background_summary") assertTrue("$name is not translated", text != english[name])
    }
}
