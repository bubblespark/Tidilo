package me.bubblespark.tidilo.ui.screens.settings

import android.accessibilityservice.AccessibilityService
import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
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
import androidx.compose.ui.unit.Density
import androidx.lifecycle.Lifecycle
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.backup.BrowserBookmarkOptions
import me.bubblespark.tidilo.data.backup.BrowserBookmarkPreview
import me.bubblespark.tidilo.data.backup.BrowserBookmarkResult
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
    private fun quantity(id: Int, quantity: Int) = composeRule.activity.resources.getQuantityString(id, quantity, quantity)
    private fun count(text: String) = composeRule.onAllNodes(hasText(text), useUnmergedTree = true).fetchSemanticsNodes().size
    private fun lockCount(key: String) =
        composeRule.onAllNodes(hasTestTag("restore_problem_lock_$key"), useUnmergedTree = true).fetchSemanticsNodes().size
    private fun onOption(id: Int) = composeRule.onNode(hasText(string(id)) and (isSelectable() or isToggleable()))
    private fun onButton(id: Int) = composeRule.onNode(hasText(string(id)) and hasClickAction())

    @Test fun optionsSurviveRecreationAndReachTheRestore() {
        val restoration = StateRestorationTester(composeRule)
        restoration.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                RestoreConfirmation("my-backup.json", RestorePreview(0, 3, 1, 1, 2, 1, reassignable = 1),
                    { confirmed += it }, { calls += "cancel" })
            }
        }
        composeRule.onNode(hasText("my-backup.json")).assertExists()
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
                RestoreConfirmation("backup.json", RestorePreview(null, 3, 1, 1, 3, 0, reassignable = 0),
                    { confirmed += it }, { calls += "cancel" })
            }
        }
        composeRule.onNode(hasText("backup.json")).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_history_title))).assertExists()
        assertEquals(0, count(string(R.string.restore_collections_only)))
        assertEquals(0, count(string(R.string.restore_without_private)))
        InstrumentationRegistry.getInstrumentation().uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK)
        composeRule.waitUntil(5_000) { calls.isNotEmpty() }
        assertEquals(listOf("cancel"), calls)
        assertEquals(emptyList<RestoreOptions>(), confirmed)
    }

    @Test fun confirmationShowsPrivacyNoticeProblemsAndHidesHistoryWhenNoNewBookmarks() {
        var preview by mutableStateOf(
            RestorePreview(0, 3, 1, 0, newBookmarks = 0, existingBookmarks = 3, reassignable = 0,
                includesPrivate = false, problems = 3)
        )
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                RestoreConfirmation("public-only.json", preview, { confirmed += it }, { calls += "cancel" })
            }
        }
        composeRule.onNode(hasText("public-only.json")).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_without_private))).assertExists()
        composeRule.onNode(hasText(quantity(R.plurals.restore_preview_problems, 3))).assertExists()
        assertEquals(0, count(string(R.string.restore_history_title)))

        preview = preview.copy(newBookmarks = 1, existingBookmarks = 2, includesPrivate = true, problems = 1)
        composeRule.waitForIdle()
        assertEquals(0, count(string(R.string.restore_without_private)))
        composeRule.onNode(hasText(quantity(R.plurals.restore_preview_problems, 1))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_history_title))).assertExists()
    }

    @Test fun longFileNameAtLargeFontKeepsConfirmationActionsVisible() {
        val longName = "tidilo-backup-" + "a".repeat(236) + ".json"
        composeRule.setContent {
            val base = LocalDensity.current
            CompositionLocalProvider(LocalDensity provides Density(base.density, fontScale = 2f)) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    RestoreConfirmation(longName, RestorePreview(0, 3, 1, 1, 2, 1, reassignable = 1),
                        { confirmed += it }, { calls += "cancel" })
                }
            }
        }
        composeRule.onNode(hasText(longName)).assertExists()
        onButton(R.string.common_cancel).assertIsDisplayed()
        onButton(R.string.restore_action).assertIsDisplayed()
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
            RestoreResultPage(result, showPrivate, onShown = { calls += "shown" }, onClose = { calls += "close" },
                onOpenRssSettings = { calls += "rss" })
        }
    }

    @Test fun resultListsWhatWasAdded() {
        showResult()
        composeRule.onNode(hasText(string(R.string.restore_done_title))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_counts, 5, 2))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection, "Reading", 4))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection_created, "Empty"))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection_created_added, "Fresh", 2))).assertExists()
        assertEquals(1, count(string(R.string.restore_daily_fetch_off)))
        onButton(R.string.restore_open_rss_settings).performClick()
        composeRule.runOnIdle { assertEquals(listOf("shown", "rss"), calls) }
        assertEquals(0, count(string(R.string.restore_problems_section)))

        result = result.copy(dailyFetchOff = false)
        composeRule.waitForIdle()
        assertEquals(0, count(string(R.string.restore_daily_fetch_off)))
        assertEquals(0, count(string(R.string.restore_open_rss_settings)))

        result = RestoreResult(0, 2, emptyList(), 0, false, emptyList())
        composeRule.waitForIdle()
        composeRule.onNode(hasText(string(R.string.restore_done_nothing_new_title))).assertExists()
        assertEquals(0, count(string(R.string.restore_done_title)))

        for (changed in listOf(
            result.copy(subscriptions = 1),
            result.copy(aliases = 1),
            result.copy(dismissals = 1),
            result.copy(mutes = 1),
            result.copy(privateDomains = 1)
        )) {
            result = changed
            composeRule.waitForIdle()
            composeRule.onNode(hasText(string(R.string.restore_done_title))).assertExists()
        }
        onButton(R.string.common_close).performClick()
        composeRule.runOnIdle { assertEquals("close", calls.last()) }
    }

    @Test fun maskedNamesAreRevealedOneByOneAndMaskedAgain() {
        fun problem(position: Int, name: String?, isPrivate: Boolean, url: String? = null) =
            RestoreProblem(RestoreItemKind.BOOKMARK, position, name, RestoreProblemReason.NO_URL, isPrivate, url = url)
        val longNoTitleUrl = "https://notitle.example/" + "a".repeat(220)
        result = RestoreResult(0, 0, emptyList(), 0, false, listOf(
            problem(1, "Secret one", true, url = "https://secret.example/1"),
            problem(2, "Secret two", true, url = "https://secret.example/2"),
            problem(3, "Open", false, url = "https://open.example/3"),
            problem(4, longNoTitleUrl, false, url = null),
            problem(5, null, false)
        ))
        showResult()
        val mask = string(R.string.restore_problem_masked)
        val reason = string(R.string.restore_reason_no_url)
        val fallback = string(R.string.restore_item_bookmark, 5)
        composeRule.waitForIdle()
        // Nothing hidden is in the tree, whichever rows are composed.
        fun assertRows(vararg labels: String) = labels.forEachIndexed { index, label ->
            val key = "BOOKMARK-${index + 1}"
            composeRule.onNode(hasScrollToNodeAction()).performScrollToKey(key)
            composeRule.onNode(hasTestTag("restore_problem_$key"))
                .assert(hasText(label)).assert(hasText(reason))
            for (secret in listOf("Secret one", "Secret two") - labels.toSet()) assertEquals(0, count(secret))
            if ("Secret one" !in labels) assertEquals(0, count("https://secret.example/1"))
            if ("Secret two" !in labels) assertEquals(0, count("https://secret.example/2"))
        }
        assertRows(mask, mask, "Open", longNoTitleUrl, fallback)

        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-1")
        assertEquals(1, lockCount("BOOKMARK-1"))
        val maskedNode = composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-1")).fetchSemanticsNode()
        assertEquals(null, maskedNode.config.getOrNull(SemanticsProperties.ContentDescription))
        assertEquals(listOf(mask, reason), maskedNode.config[SemanticsProperties.Text].map { it.text })

        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-3")
        assertEquals(0, lockCount("BOOKMARK-3"))
        composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-3")).assert(hasText("https://open.example/3"))
        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-4")
        assertEquals(1, count(longNoTitleUrl))

        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-1")
        composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-1")).performClick()
        assertEquals(0, lockCount("BOOKMARK-1"))
        composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-1")).assert(hasText("https://secret.example/1"))
        assertRows("Secret one", mask, "Open", longNoTitleUrl, fallback)

        composeRule.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
        composeRule.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
        assertRows(mask, mask, "Open", longNoTitleUrl, fallback)
        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-1")
        assertEquals(1, lockCount("BOOKMARK-1"))

        showPrivate = true
        assertRows("Secret one", "Secret two", "Open", longNoTitleUrl, fallback)
        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-1")
        assertEquals(0, lockCount("BOOKMARK-1"))
    }

    private val browserConfirmed = mutableListOf<BrowserBookmarkOptions>()

    private fun showBrowserConfirmation(preview: BrowserBookmarkPreview, restoration: StateRestorationTester? = null) {
        val content: @androidx.compose.runtime.Composable () -> Unit = {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                BrowserBookmarkConfirmation("bookmarks.html", preview, { browserConfirmed += it }, { calls += "cancel" })
            }
        }
        if (restoration != null) restoration.setContent(content) else composeRule.setContent(content)
    }

    @Test fun browserConfirmation_showsOptionsByRule() {
        var preview by mutableStateOf(BrowserBookmarkPreview(bookmarks = 3, folders = 0, newBookmarks = 3,
            existingBookmarks = 0, reassignable = 0, problems = 0))
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                BrowserBookmarkConfirmation("bookmarks.html", preview, { browserConfirmed += it }, { calls += "cancel" })
            }
        }
        composeRule.onNode(hasText("bookmarks.html")).assertExists()
        assertEquals(0, count(string(R.string.browser_bookmarks_folders_section)))
        assertEquals(0, count(string(R.string.browser_bookmarks_existing_section)))
        onOption(R.string.browser_bookmarks_fetch_title).performScrollTo().assertIsOn()

        preview = preview.copy(folders = 2, newBookmarks = 2, existingBookmarks = 1, reassignable = 1, problems = 2)
        composeRule.waitForIdle()
        composeRule.onNode(hasText(listOf(quantity(R.plurals.browser_bookmarks_count, 3),
            quantity(R.plurals.browser_bookmarks_folder_count, 2)).joinToString("\n"))).assertExists()
        composeRule.onNode(hasText(quantity(R.plurals.restore_preview_problems, 2))).assertExists()
        onOption(R.string.browser_bookmarks_folders_collections).performScrollTo().assertIsSelected()
        onOption(R.string.browser_bookmarks_existing_new_only).performScrollTo().assertIsSelected()

        onOption(R.string.browser_bookmarks_folders_none).performScrollTo().performClick()
        assertEquals(0, count(string(R.string.browser_bookmarks_existing_section)))

        preview = preview.copy(newBookmarks = 0, existingBookmarks = 3)
        composeRule.waitForIdle()
        assertEquals(0, count(string(R.string.browser_bookmarks_fetch_title)))
    }

    @Test fun browserConfirmation_keepsOptionsAcrossRecreationAndConfirmsThem() {
        val restoration = StateRestorationTester(composeRule)
        showBrowserConfirmation(BrowserBookmarkPreview(3, folders = 1, newBookmarks = 2, existingBookmarks = 1,
            reassignable = 1, problems = 0), restoration)
        onOption(R.string.browser_bookmarks_existing_reassign).performScrollTo().performClick()
        onOption(R.string.browser_bookmarks_fetch_title).performScrollTo().performClick()

        restoration.emulateSavedInstanceStateRestore()
        onOption(R.string.browser_bookmarks_existing_reassign).performScrollTo().assertIsSelected()
        onOption(R.string.browser_bookmarks_fetch_title).performScrollTo().assertIsOff()
        onButton(R.string.browser_bookmarks_confirm_action).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(BrowserBookmarkOptions(collections = true, reassign = true, fetchDetails = false)), browserConfirmed)
        }
    }

    @Test fun browserConfirmation_noCollectionsDropsTheReassignChoice() {
        showBrowserConfirmation(BrowserBookmarkPreview(3, folders = 1, newBookmarks = 2, existingBookmarks = 1,
            reassignable = 1, problems = 0))
        onOption(R.string.browser_bookmarks_existing_reassign).performScrollTo().performClick()
        onOption(R.string.browser_bookmarks_folders_none).performScrollTo().performClick()
        onButton(R.string.browser_bookmarks_confirm_action).performClick()
        composeRule.runOnIdle {
            assertEquals(listOf(BrowserBookmarkOptions(collections = false, reassign = false, fetchDetails = true)), browserConfirmed)
        }
    }

    @Test fun browserResult_showsFetchingLineCollectionsAndMaskedProblems() {
        var browserResult by mutableStateOf(BrowserBookmarkResult(3, 1, listOf(RestoredCollection("n", "News", 2, created = true)),
            listOf(RestoreProblem(RestoreItemKind.BOOKMARK, 1, "Secret", RestoreProblemReason.INVALID_URL, isPrivate = true,
                url = "https://secret.example:x/"), RestoreProblem(RestoreItemKind.BOOKMARK, 2, "Settings",
                RestoreProblemReason.NOT_WEB, isPrivate = false, url = "chrome://settings")), fetchingDetails = true))
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                BrowserBookmarkResultPage(browserResult, showPrivate = false, onShown = { calls += "shown" }, onClose = { calls += "close" })
            }
        }
        composeRule.onNode(hasText(string(R.string.browser_bookmarks_done_title))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_counts, 3, 1))).assertExists()
        composeRule.onNode(hasText(string(R.string.browser_bookmarks_done_fetching))).assertExists()
        composeRule.onNode(hasText(string(R.string.restore_done_collection_created_added, "News", 2))).assertExists()
        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-1")
        assertEquals(1, lockCount("BOOKMARK-1"))
        assertEquals(0, count("Secret"))
        composeRule.onNode(hasScrollToNodeAction()).performScrollToKey("BOOKMARK-2")
        composeRule.onNode(hasTestTag("restore_problem_BOOKMARK-2"))
            .assert(hasText("chrome://settings")).assert(hasText(string(R.string.restore_reason_not_web)))
        composeRule.runOnIdle { assertEquals(listOf("shown"), calls) }

        browserResult = BrowserBookmarkResult(0, 3, emptyList(), emptyList(), fetchingDetails = false)
        composeRule.waitForIdle()
        composeRule.onNode(hasText(string(R.string.browser_bookmarks_done_nothing_new_title))).assertExists()
        assertEquals(0, count(string(R.string.browser_bookmarks_done_fetching)))
    }
}
