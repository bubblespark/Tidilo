package me.bubblespark.tidilo.ui.navigation

import androidx.activity.ComponentActivity
import androidx.compose.ui.MotionDurationScale
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.ComposeUiTestConfig
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/**
 * Verifies Settings row navigation and Keywords / AI Analysis header Back guards in [TidiloNavGraph]
 * across mid-transition taps (`Lifecycle.State.STARTED`) and rapid double taps.
 */
class SettingsNavigationGuardTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>(
        // Device animation scale must not decide the outcome; the test steps virtual time itself.
        config = ComposeUiTestConfig(effectContext = object : MotionDurationScale { override val scaleFactor = 1f })
    )

    private lateinit var navController: NavHostController

    private fun string(id: Int): String = composeRule.activity.getString(id)

    private fun mountOnSettings() {
        composeRule.mainClock.autoAdvance = false
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                val controller = rememberNavController()
                navController = controller
                TidiloNavGraph(
                    navController = controller,
                    importViewModel = viewModel()
                )
            }
        }
        composeRule.mainClock.advanceTimeByFrame()
        composeRule.runOnUiThread {
            navController.navigate(Screen.Settings.route) { launchSingleTop = true }
        }
        settleToResumed(Screen.Settings.route)
    }

    private fun settleToResumed(expectedRoute: String) {
        repeat(40) {
            composeRule.mainClock.advanceTimeBy(100L)
            composeRule.mainClock.advanceTimeByFrame()
            var settled = false
            composeRule.runOnUiThread {
                val entry = navController.currentBackStackEntry
                settled = entry?.destination?.route == expectedRoute &&
                    entry.lifecycle.currentState == Lifecycle.State.RESUMED
            }
            if (settled) return
        }
        var actual: String? = null
        composeRule.runOnUiThread {
            val entry = navController.currentBackStackEntry
            actual = "${entry?.destination?.route} (${entry?.lifecycle?.currentState})"
        }
        throw AssertionError("Expected $expectedRoute to reach RESUMED, was $actual")
    }

    private fun rowNode(labelRes: Int): SemanticsNode = composeRule
        .onAllNodes(hasText(string(labelRes)) and hasClickAction())
        .fetchSemanticsNodes()
        .single()

    private fun invokeClick(node: SemanticsNode, times: Int = 1) {
        val click = requireNotNull(node.config[SemanticsActions.OnClick].action) {
            "Expected clickable semantics action"
        }
        composeRule.runOnUiThread {
            repeat(times) { assertTrue(click()) }
        }
        composeRule.mainClock.advanceTimeByFrame()
    }

    private fun assertRouteAndPrevious(expectedCurrent: String, expectedPrevious: String?) {
        var actualCurrent: String? = null
        var actualPrevious: String? = null
        composeRule.runOnUiThread {
            actualCurrent = navController.currentDestination?.route
            actualPrevious = navController.previousBackStackEntry?.destination?.route
        }
        assertEquals("Current route", expectedCurrent, actualCurrent)
        assertEquals("Previous route", expectedPrevious, actualPrevious)
    }

    private fun assertCurrentState(expectedRoute: String, expectedState: Lifecycle.State) {
        var actualRoute: String? = null
        var actualState: Lifecycle.State? = null
        composeRule.runOnUiThread {
            val entry = navController.currentBackStackEntry
            actualRoute = entry?.destination?.route
            actualState = entry?.lifecycle?.currentState
        }
        assertEquals("Current route", expectedRoute, actualRoute)
        assertEquals("Current lifecycle state for $expectedRoute", expectedState, actualState)
    }

    @Test
    fun settingsRowsOpenDuringReturnTransitionAndIgnoreDoubleTap() {
        mountOnSettings()

        // Cross-row rapid tap: only the first destination should open.
        val keywordsRow = rowNode(R.string.settings_keywords_title)
        val rssRow = rowNode(R.string.rss_title)
        composeRule.runOnUiThread {
            assertTrue(keywordsRow.config[SemanticsActions.OnClick].action?.invoke() == true)
            assertTrue(rssRow.config[SemanticsActions.OnClick].action?.invoke() == true)
        }
        composeRule.mainClock.advanceTimeByFrame()
        assertRouteAndPrevious(Screen.Keywords.route, Screen.Settings.route)
        composeRule.runOnUiThread { assertTrue(navController.popBackStack()) }
        settleToResumed(Screen.Settings.route)

        val rows = listOf(
            R.string.settings_ai_analysis_title to Screen.AiAnalysis.route,
            R.string.settings_private_title to Screen.PrivateContent.route,
            R.string.background_title to Screen.BackgroundSettings.route,
            R.string.rss_title to Screen.RssSettings.route,
            R.string.settings_keywords_title to Screen.Keywords.route,
            R.string.summary_title to Screen.Storage.route,
            R.string.backup_title to Screen.BackupRestore.route,
            R.string.changelog_title to Screen.Changelog.route,
            R.string.feedback_title to Screen.Feedback.route,
            R.string.licenses_title to Screen.Licenses.route,
            R.string.settings_debug_title to Screen.SettingsDebug.route
        )

        for ((labelRes, targetRoute) in rows) {
            // Double tap from settled Settings opens one screen only.
            invokeClick(rowNode(labelRes), times = 2)
            assertRouteAndPrevious(targetRoute, Screen.Settings.route)
            settleToResumed(targetRoute)

            // Pop back and tap while the return slide transition is still settling (STARTED < RESUMED).
            composeRule.runOnUiThread { assertTrue(navController.popBackStack()) }
            composeRule.mainClock.advanceTimeByFrame()
            composeRule.mainClock.advanceTimeBy(150L)
            composeRule.mainClock.advanceTimeByFrame()
            assertCurrentState(Screen.Settings.route, Lifecycle.State.STARTED)

            invokeClick(rowNode(labelRes))
            assertRouteAndPrevious(targetRoute, Screen.Settings.route)

            composeRule.runOnUiThread { assertTrue(navController.popBackStack()) }
            settleToResumed(Screen.Settings.route)
        }
    }

    @Test
    fun settingsAndChildHeaderBackWorksWhileSlidingInAndIgnoresDoubleTap() {
        mountOnSettings()
        val backLabel = string(R.string.common_back)
        val settingsBack = composeRule
            .onAllNodes(hasContentDescription(backLabel) and hasClickAction())
            .fetchSemanticsNodes()
            .single()
        val settingsBackId = settingsBack.id

        val targets = listOf(
            R.string.settings_keywords_title to Screen.Keywords.route,
            R.string.settings_ai_analysis_title to Screen.AiAnalysis.route,
            R.string.rss_title to Screen.RssSettings.route,
            R.string.summary_title to Screen.Storage.route,
            R.string.backup_title to Screen.BackupRestore.route,
            R.string.settings_private_title to Screen.PrivateContent.route,
            R.string.background_title to Screen.BackgroundSettings.route,
            R.string.changelog_title to Screen.Changelog.route,
            R.string.feedback_title to Screen.Feedback.route,
            R.string.licenses_title to Screen.Licenses.route,
            R.string.settings_debug_title to Screen.SettingsDebug.route
        )

        for ((labelRes, targetRoute) in targets) {
            invokeClick(rowNode(labelRes))
            composeRule.mainClock.advanceTimeBy(150L)
            composeRule.mainClock.advanceTimeByFrame()
            assertCurrentState(targetRoute, Lifecycle.State.STARTED)

            val childBack = composeRule
                .onAllNodes(hasContentDescription(backLabel) and hasClickAction())
                .fetchSemanticsNodes()
                .single { it.id != settingsBackId }
            invokeClick(childBack, times = 2)

            // First tap pops the sliding-in child; second tap does not pop Settings to Discover.
            assertRouteAndPrevious(Screen.Settings.route, Screen.Discover.route)
            settleToResumed(Screen.Settings.route)
        }

        // Double-tapping Back in Settings opened from Discover leaves Discover on screen, not a blank one.
        val currentSettingsBack = composeRule
            .onAllNodes(hasContentDescription(backLabel) and hasClickAction())
            .fetchSemanticsNodes()
            .single()
        invokeClick(currentSettingsBack, times = 2)
        assertRouteAndPrevious(Screen.Discover.route, null)
    }
}
