package me.bubblespark.tidilo.config

import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {

    @Test
    fun japaneseInAnyRegionIsJapaneseAndEverythingElseIsEnglish() {
        for (tag in listOf("ja", "ja-JP", "ja-US")) assertEquals(tag, AppLanguage.JAPANESE, languageOf(tag))
        for (tag in listOf("en", "en-GB", "fr-FR", "ar", "zh-Hans-CN", "")) assertEquals(tag, AppLanguage.ENGLISH, languageOf(tag))
    }

    @Test
    fun datesKeepTheRegionOfATranslatedLanguageAndAreEnglishOtherwise() {
        for (tag in listOf("ja-JP", "en-GB")) {
            assertEquals(Locale.forLanguageTag(tag), translatedLocale(Locale.forLanguageTag(tag)))
        }
        for (tag in listOf("fr-FR", "ar")) assertEquals(tag, Locale.ENGLISH, translatedLocale(Locale.forLanguageTag(tag)))
        assertEquals(Locale.ENGLISH, translatedLocale(null))
    }

    private fun languageOf(tag: String) = AppLanguage.of(Locale.forLanguageTag(tag))
}
