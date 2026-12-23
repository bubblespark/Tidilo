package me.bubblespark.tidilo.data

import android.content.Context
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.ui.screens.settings.NotificationSettingsDialog
import me.bubblespark.tidilo.ui.screens.settings.SettingsScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test

class NotificationSettingsDialogTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun action(text: Int) = composeRule.onNode(hasText(context.getString(text)) and hasClickAction())

    @Test fun rowOpensTheDialogWhoseSwitchPersistsAndKeepsItOpen() {
        val preferences = context.getSharedPreferences("tidilo_app_config_prefs", Context.MODE_PRIVATE)
        val hadKey = preferences.contains("share_animation_enabled")
        val old = AppConfig.shareAnimationEnabled.value
        try {
            AppConfig.setShareAnimationEnabled(true)
            composeRule.setContent {
                TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) { SettingsScreen({}, {}) }
            }
            action(R.string.settings_notification_title).performClick()
            val switch = composeRule.onNode(hasText(context.getString(R.string.settings_share_animation)) and
                SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))
            switch.performClick()
            switch.assertIsOff()
            assertFalse(preferences.getBoolean("share_animation_enabled", true))
        } finally {
            composeRule.runOnUiThread { AppConfig.setShareAnimationEnabled(old) }
            if (!hadKey) preferences.edit().remove("share_animation_enabled").commit()
        }
    }

    @Test fun buttonsReportTheirActionOnce() {
        var opened = 0
        var dismissed = 0
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                NotificationSettingsDialog(true, {}, { opened++ }, { dismissed++ })
            }
        }
        action(R.string.settings_notification_open_system).performClick()
        composeRule.waitForIdle()
        assertEquals(1 to 0, opened to dismissed)
        action(R.string.common_close).performClick()
        composeRule.waitForIdle()
        assertEquals(1 to 1, opened to dismissed)
    }
}
