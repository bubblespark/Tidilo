package me.bubblespark.tidilo.ui.screens.settings

import android.accessibilityservice.AccessibilityService
import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelectable
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToKey
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.backup.RestoreItemKind
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.backup.RestorePreview
import me.bubblespark.tidilo.data.backup.RestoreProblem
import me.bubblespark.tidilo.data.backup.RestoreProblemReason
import me.bubblespark.tidilo.data.backup.RestoreResult
import me.bubblespark.tidilo.data.backup.RestoredCollection
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class RestoreDialogsTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val confirmed = mutableListOf<RestoreOptions>()
    private val calls = mutableListOf<String>()

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)
    private fun count(text: String) = composeRule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size
    private fun onOption(id: Int) = composeRule.onNode(hasText(string(id)) and (isSelectable() or isToggleable()))
    private fun onButton(id: Int) = composeRule.onNode(hasText(string(id)) and hasClickAction())

    @Test fun optionsSurviveRecreationAndReachTheRestore() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                RestoreConfirmation(RestorePreview(0, 3, 1, 1, 2, 1, reassignable = 1), { confirmed += it }, { calls += "cancel" })
            }
        }
        composeRule.onNode(hasText(string(R.string.restore_new_and_existing, 2, 1))).assertExists()
        onOption(R.string.restore_history_title).performScrollTo().assertIsOn().performClick()
        onOption(R.string.restore_collections_only).performScrollTo().assertIsSelected()
        onOption(R.string.restore_collections_reassign).performScrollTo().performClick()

        restoration.emulateSavedInstanceStateRestore()
        onOption(R.string.restore_history_title).assertIsOff()
        onOption(R.string.restore_collections_reassign).assertIsSelected()
        onButton(R.string.restore_action).performClick()
        composeRule.runOnIdle { assertEquals(listOf(RestoreOptions(readingHistory = false, reassign = true)), confirmed) }
    }

    @Test fun collectionChoiceIsLeftOutWhenNothingWouldChangeAndBackCancels() {
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                RestoreConfirmation(RestorePreview(null, 3, 1, 1, 3, 0, reassignable = 0), { confirmed += it }, { calls += "cancel" })
            }
        }
        composeRule.onNode(hasText(string(R.string.restore_history_title))).assertExists()
        assertEquals(0, count(string(R.string.restore_collections_only)))
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        composeRule.waitUntil(5_000) { calls.isNotEmpty() }
        assertEquals(listOf("cancel"), calls)
        assertEquals(emptyList<RestoreOptions>(), confirmed)
    }

    private var result by mutableStateOf(
        RestoreResult(
            5, 2,
            listOf(
                RestoredCollection("c1", "Reading", 4, created = false),
                RestoredCollection("c2", "Empty", 0, created = true),
                RestoredCollection("c3", "Fresh", 2, created = true)
            ),
            1, true, emptyList()
        )
    )
    private var showPrivate by mutableStateOf(false)

    private fun showResult() = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) {
            RestoreResultPage(result, showPrivate, onShown = { calls += "shown" }, onClose = { calls += "close" })
        }
    }

    @Test fun resultListsWhatWasAdded() {
        showResult()
        composeRule.onNode(hasText(string(R.string.restore_done_counts, 5, 2))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection, "Reading", 4))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection_created, "Empty"))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection_created_added, "Fresh", 2))).assertExists()
        assertEquals(1, count(string(R.string.restore_daily_fetch_off)))
        assertEquals(0, count(string(R.string.restore_problems_section)))
        composeRule.runOnIdle { assertEquals(listOf("shown"), calls) }

        result = result.copy(dailyFetchOff = false)
        composeRule.waitForIdle()
        assertEquals(0, count(string(R.string.restore_daily_fetch_off)))
        onButton(R.string.common_close).performClick()
        composeRule.runOnIdle { assertEquals("close", calls.last()) }
    }

    @Test fun maskedNamesAreRevealedOneByOneAndMaskedAgain() {
        fun problem(position: Int, name: String?, isPrivate: Boolean) =
            RestoreProblem(RestoreItemKind.BOOKMARK, position, name, RestoreProblemReason.NO_URL, isPrivate)
        result = RestoreResult(0, 0, emptyList(), 0, false, listOf(problem(1, "Secret one", true), problem(2, "Secret two", true),
            problem(3, "Open", false), problem(4, null, false)))
        showResult()
        val mask = string(R.string.restore_problem_masked)
        val fallback = string(R.string.restore_item_bookmark, 4)
        composeRule.waitForIdle()
        // Nothing hidden is in the tree, whichever rows are composed.
        fun assertRows(vararg labels: String) = labels.forEachIndexed { index, label ->
            composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-${index + 1}")
            composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-${index + 1}"))
                .assert(hasText(label)).assert(hasText(string(R.string.restore_reason_no_url)))
            for (name in listOf("Secret one", "Secret two") - labels.toSet()) assertEquals(0, count(name))
        }
        assertRows(mask, mask, "Open", fallback)

        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-1")
        composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-1")).performClick()
        assertRows("Secret one", mask, "Open", fallback)

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertRows(mask, mask, "Open", fallback)

        showPrivate = true
        assertRows("Secret one", "Secret two", "Open", fallback)
    }
}
