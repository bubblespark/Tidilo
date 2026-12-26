package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performSemanticsAction
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.screens.settings.BackgroundSettingsScreen
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class BackgroundSettingsScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()

    private fun row(label: Int) = composeRule.onNode(isSelectable() and hasText(composeRule.activity.getString(label)))

    /** Clicks through semantics: scrolling the row into view needs a running clock. */
    private fun choose(label: Int) {
        row(label).assertIsEnabled().performSemanticsAction(SemanticsActions.OnClick)
        step()
        row(label).assertIsSelected()
    }

    @Test fun choicesApplyAtOnce_andColorsNeedAMotion() {
        val motion = AppConfig.backgroundMotion.value
        val palette = AppConfig.backgroundPalette.value
        // The preview moves for half a minute after a choice; the test steps time instead of waiting for it.
        composeRule.mainClock.autoAdvance = false
        try {
            AppConfig.setBackgroundMotion(BackgroundMotion.NONE)
            AppConfig.setBackgroundPalette(BackgroundPalette.CARDS)
            composeRule.setContent {
                TidiloTheme(blurEnabled = false, dynamicColor = false) { BackgroundSettingsScreen(onNavigateBack = {}) }
            }
            step()
            row(R.string.background_motion_none).assertIsSelected()
            row(R.string.background_palette_forest).assertIsNotEnabled()

            // The preview compiles the shader of the chosen motion. One that does not compile crashes the app at every start.
            for (choice in BackgroundMotion.entries - BackgroundMotion.NONE) {
                choose(choice.labelRes)
                assertEquals(choice, AppConfig.backgroundMotion.value)
            }

            choose(R.string.background_palette_forest)
            assertEquals(BackgroundPalette.FOREST, AppConfig.backgroundPalette.value)

            choose(R.string.background_palette_random)
            assertEquals(BackgroundPalette.RANDOM, AppConfig.backgroundPalette.value)
        } finally {
            AppConfig.setBackgroundMotion(motion)
            AppConfig.setBackgroundPalette(palette)
        }
    }

    private fun step() = composeRule.mainClock.advanceTimeBy(500)
}
