package me.bubblespark.tidilo.ui

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** Japanese texts that stay in English must be listed here on purpose. */
class JapaneseStringsTest {
    private val entry = Regex("<(?:string name=\"([^\"]+)\"[^>]*|item quantity=\"[a-z]+\")>(.*?)</(?:string|item)>", RegexOption.DOT_MATCHES_ALL)

    private fun texts(folder: String): List<Pair<String, String>> {
        val file = listOf("src", "app/src").map { File("$it/main/res/$folder/strings.xml") }.first { it.exists() }
        return entry.findAll(file.readText()).map { it.groupValues[1] to it.groupValues[2] }.toList()
    }

    @Test
    fun onlyNamesAndSymbolsStayInEnglish() {
        val japanese = Regex("[\\u3040-\\u30ff\\u4e00-\\u9fff]")
        assertEquals(
            setOf(
                "app_name", "settings_ai_analysis_aicore", "title_generate_content_request", "settings_generate_content_title",
                "common_ok", "import_dialog_placeholder", "rss_title", "rss_feed_count", "rss_opml_title", "rss_opml_progress",
                "search_match_url", "bookmark_remaining_entity_tags_compact", "tagging_progress", "keyword_model_progress", "keyword_run_finished_both",
                "debug_android_os", "debug_android_os_value", "debug_api_level"
            ),
            texts("values-ja").filter { (_, text) -> !japanese.containsMatchIn(text) }.map { it.first }.toSet()
        )
    }

    @Test
    fun screensAndFeaturesUseTheirJapaneseNames() {
        val english = Regex("\\b(Library|Search|Settings|Storage|Private|Discover|Collections?)\\b")
        assertEquals(emptyList<String>(), texts("values-ja").map { it.second }.filter { english.containsMatchIn(it.replace(NON_ASCII, " ")) })
    }

    @Test
    fun trashHasOneSpelling() {
        assertEquals(emptyList<String>(), texts("values-ja").map { it.second }.filter { "ごみ箱" in it })
    }

    private companion object {
        /** Japanese letters count as word characters in `\b`, so a name next to them would be missed. */
        val NON_ASCII = Regex("[^\\x00-\\x7f]")
    }
}
