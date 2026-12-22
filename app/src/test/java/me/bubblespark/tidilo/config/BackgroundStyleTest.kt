package me.bubblespark.tidilo.config

import org.junit.Assert.assertEquals
import org.junit.Test

class BackgroundStyleTest {

    @Test
    fun storedCodesStayTheSame() {
        assertEquals(listOf("none", "aurora", "liquid", "water", "stardust", "rays"), BackgroundMotion.entries.map { it.code })
        assertEquals(listOf("cards", "random", "sunset", "deep_sea", "forest", "polar"), BackgroundPalette.entries.map { it.code })
    }

    @Test
    fun fromCode_ignoresCase() {
        assertEquals(BackgroundMotion.AURORA, BackgroundMotion.fromCode("Aurora"))
        assertEquals(BackgroundPalette.DEEP_SEA, BackgroundPalette.fromCode("DEEP_SEA"))
    }

    @Test
    fun fromCode_fallsBack_forUnknownOrMissingCode() {
        for (code in listOf(null, "", "unknown")) {
            assertEquals(BackgroundMotion.NONE, BackgroundMotion.fromCode(code))
            assertEquals(BackgroundPalette.CARDS, BackgroundPalette.fromCode(code))
        }
    }

    @Test
    fun appConfig_defaultsToTheCurrentBackground_andFollowsSetters() {
        assertEquals(BackgroundMotion.NONE, AppConfig.backgroundMotion.value)
        assertEquals(BackgroundPalette.CARDS, AppConfig.backgroundPalette.value)
        try {
            AppConfig.setBackgroundMotion(BackgroundMotion.AURORA)
            AppConfig.setBackgroundPalette(BackgroundPalette.FOREST)
            assertEquals(BackgroundMotion.AURORA, AppConfig.backgroundMotion.value)
            assertEquals(BackgroundPalette.FOREST, AppConfig.backgroundPalette.value)
        } finally {
            AppConfig.setBackgroundMotion(BackgroundMotion.NONE)
            AppConfig.setBackgroundPalette(BackgroundPalette.CARDS)
        }
    }
}
