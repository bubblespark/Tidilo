package me.bubblespark.tidilo.config

import org.junit.Assert.assertEquals
import org.junit.Test

class AppConfigThemeTest {

    @Test
    fun currentTheme_defaultsToDefault() {
        assertEquals(AppTheme.DEFAULT, AppConfig.currentTheme.value)
    }

    @Test
    fun setTheme_updatesStateFlow() {
        val original = AppConfig.currentTheme.value
        try {
            AppConfig.setTheme(AppTheme.MODERN)
            assertEquals(AppTheme.MODERN, AppConfig.currentTheme.value)
        } finally {
            AppConfig.setTheme(original)
        }
    }
}
