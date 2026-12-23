package me.bubblespark.tidilo.data

import android.content.Context
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.MainActivity
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.AppTheme
import org.junit.Rule
import org.junit.Test

/** Real `MainActivity` routes into the guide and from it to the features. */
class HowToNavigationTest {
    @get:Rule val composeRule = createEmptyComposeRule()
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val guide = hasTestTag("how_to_list")

    private fun withGuide(block: (ActivityScenario<MainActivity>, string: (Int) -> String) -> Unit) {
        val oldBlur = AppConfig.overlayBlurEnabled.value
        val oldTheme = AppConfig.currentTheme.value
        var scenario: ActivityScenario<MainActivity>? = null
        try {
            AppConfig.setOverlayBlurEnabled(false)
            AppConfig.setTheme(AppTheme.DEFAULT)
            scenario = ActivityScenario.launch(MainActivity::class.java)
            // The activity's resources follow the app's saved language rather than the device locale.
            var resources = context.resources
            scenario.onActivity { resources = it.resources }
            val string = { id: Int -> resources.getString(id) }
            composeRule.clickNode(composeRule.awaitNode(hasContentDescription(string(R.string.navigation_open))))
            composeRule.clickNode(composeRule.awaitNode(hasText(string(R.string.how_to_title))))
            composeRule.awaitNode(guide)
            block(scenario, string)
        } finally {
            try {
                scenario?.close()
            } finally {
                AppConfig.setOverlayBlurEnabled(oldBlur)
                AppConfig.setTheme(oldTheme)
            }
        }
    }

    private fun card(title: String): SemanticsNode {
        val matcher = hasText(title) and hasClickAction()
        composeRule.onNode(guide).performScrollToNode(matcher)
        return composeRule.onNode(matcher).fetchSemanticsNode()
    }

    private fun awaitGone(matcher: SemanticsMatcher) = composeRule.waitUntil(8_000) {
        composeRule.onAllNodes(matcher, useUnmergedTree = true).fetchSemanticsNodes().isEmpty()
    }

    private fun ActivityScenario<MainActivity>.back() = onActivity { it.onBackPressedDispatcher.onBackPressed() }

    @Test fun settingsCardOpensOnceAndBackReturnsThroughTheGuide() = withGuide { scenario, string ->
        val open = card(string(R.string.how_to_rss_title)).config[SemanticsActions.OnClick].action!!
        composeRule.runOnUiThread {
            repeat(2) { check(open()) }
        }
        val rssSettings = hasText(string(R.string.rss_schedule))
        composeRule.awaitNode(rssSettings)
        awaitGone(guide)
        scenario.back()
        composeRule.awaitNode(guide)
        awaitGone(rssSettings)
        scenario.back()
        awaitGone(guide)
        composeRule.awaitNode(hasContentDescription(string(R.string.navigation_open)))
    }

    @Test fun libraryCardLeavesTheGuideForGood() = withGuide { _, string ->
        composeRule.clickNode(card(string(R.string.how_to_group_title)))
        awaitGone(guide)
        composeRule.awaitNode(hasContentDescription(string(R.string.navigation_open)))
        // Discover comes back as its own page, not with the guide on top.
        composeRule.clickNode(composeRule.awaitNode(hasContentDescription(string(R.string.nav_discover)) or
            hasText(string(R.string.nav_discover))))
        composeRule.awaitNode(hasTestTag("discover_list"))
        composeRule.onNode(guide).assertDoesNotExist()
    }
}
