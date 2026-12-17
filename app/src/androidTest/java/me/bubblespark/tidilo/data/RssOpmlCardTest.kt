package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.rss.OpmlFailure
import me.bubblespark.tidilo.data.rss.OpmlPreview
import me.bubblespark.tidilo.data.rss.OpmlResult
import me.bubblespark.tidilo.data.rss.OpmlState
import me.bubblespark.tidilo.data.rss.RssSettings
import me.bubblespark.tidilo.parser.OpmlFeed
import me.bubblespark.tidilo.ui.screens.settings.RssOpmlCard
import me.bubblespark.tidilo.ui.screens.settings.RssOpmlFirstFetchDialog
import me.bubblespark.tidilo.ui.screens.settings.RssOpmlPreviewSheet
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsContent
import me.bubblespark.tidilo.ui.screens.settings.StorageLoad
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** The OPML card, preview sheet, and first-fetch question of RSS Settings. */
class RssOpmlCardTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val activity get() = composeRule.activity
    private fun string(id: Int, vararg args: Any) = activity.getString(id, *args)
    private fun plural(id: Int, count: Int) = activity.resources.getQuantityString(id, count, count)
    private fun feed(n: Int) = OpmlFeed("https://opml-card.example/$n", "https://opml-card.example/$n", "Feed $n")
    private val liveRegion = SemanticsMatcher.keyIsDefined(SemanticsProperties.LiveRegion)

    @Composable
    private fun Themed(content: @Composable () -> Unit) =
        TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false, content = content)

    @Composable
    private fun Card(state: OpmlState, hasFeeds: Boolean = true, onRetry: () -> Unit = {}) = RssOpmlCard(
        state = state, notice = null, hasFeeds = hasFeeds, busy = false,
        onAdd = {}, onSave = {}, onCancel = {}, onRetry = onRetry, onClose = {}, onDismissNotice = {}
    )

    @Test fun card_showsBothActions_saveDisabledWithoutFeeds() {
        var hasFeeds by mutableStateOf(false)
        composeRule.setContent {
            Themed {
                RssSettingsContent(StorageLoad.Ready(emptyList()), RssSettings(), false, null, true,
                    onBack = {}, onRetry = {}, onSettings = {}, onFeed = { _, _ -> }, onDelete = {},
                    onFetch = {}, onDismissError = {}, opmlCard = { Card(OpmlState.Idle, hasFeeds) }, onAddFromOpml = {})
            }
        }
        val add = string(R.string.rss_opml_add)
        // The empty state at the top offers it too.
        composeRule.revealRssRow(hasText(string(R.string.rss_first_feed_title)))
        composeRule.onAllNodes(hasText(add)).onFirst().assertIsEnabled()
        composeRule.revealRssRow(hasText(string(R.string.rss_opml_save)))
        composeRule.onAllNodes(hasText(add)).onLast().assertIsEnabled()
        composeRule.onNodeWithText(string(R.string.rss_opml_save)).assertIsNotEnabled()
        hasFeeds = true
        composeRule.onNodeWithText(string(R.string.rss_opml_save)).assertIsEnabled()
    }

    @Test fun preview_showsGroupsAndAddCount() {
        val preview = OpmlPreview("feeds.opml", listOf(feed(1), feed(2), feed(3)), listOf(feed(4)),
            listOf(OpmlFeed(null, "ftp://opml-card.example/x", "Broken")), selected = setOf(feed(1).url!!, feed(2).url!!))
        val toggled = mutableListOf<String>()
        composeRule.setContent { Themed { RssOpmlPreviewSheet(preview, { toggled += it }, {}, {}, {}) } }
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_group_new, 3)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_group_subscribed, 1)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_group_invalid, 1)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_add_count, 2)).assertIsEnabled()
        composeRule.onNodeWithText("Feed 3").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Feed 4").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Broken").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Feed 3").performClick()
        composeRule.runOnIdle { assertEquals(listOf(feed(3).url!!), toggled) }
    }

    @Test fun running_showsProgressThenStopping() {
        var state by mutableStateOf<OpmlState>(OpmlState.Running(5, 12, feed(6)))
        composeRule.setContent { Themed { Card(state) } }
        composeRule.onNodeWithText(string(R.string.rss_opml_progress, 5, 12)).assert(liveRegion)
        composeRule.onNodeWithText("Feed 6").assertExists()
        composeRule.onNodeWithText(string(R.string.rss_cancel)).assertExists()
        state = OpmlState.Running(5, 12, feed(6), stopping = true)
        composeRule.onNodeWithText(string(R.string.rss_opml_stopping)).assert(liveRegion)
        composeRule.onNodeWithText(string(R.string.rss_cancel)).assertDoesNotExist()
    }

    @Test fun finished_listsFailuresAndRetries() {
        var retried = 0
        val result = OpmlResult(added = 3, addedFetching = 3, failed = listOf(OpmlFailure(feed(1), "HTTP 404")),
            notAttempted = listOf(feed(2)))
        composeRule.setContent { Themed { Card(OpmlState.Finished(result), onRetry = { retried++ }) } }
        composeRule.onNodeWithText(string(R.string.rss_opml_result_title)).assert(liveRegion)
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_result_added, 3)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_result_failed, 1)).assertExists()
        composeRule.onNodeWithText("HTTP 404").assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_result_not_attempted, 1)).assertExists()
        composeRule.onNodeWithText("Feed 2").assertExists()
        composeRule.onNodeWithText(string(R.string.common_close)).assertExists()
        composeRule.onNodeWithText(string(R.string.rss_opml_retry)).performClick()
        composeRule.runOnIdle { assertEquals(1, retried) }
    }

    @Test fun firstFetchDialog_notesDailyOff() {
        var later = 0
        var dailyOff by mutableStateOf(true)
        composeRule.setContent { Themed { RssOpmlFirstFetchDialog(dailyOff, onLater = { later++ }, onFetchNow = {}) } }
        composeRule.onNodeWithText(string(R.string.rss_opml_first_fetch_daily_off)).assertExists()
        composeRule.onNodeWithText(string(R.string.rss_fetch_now)).assertExists()
        dailyOff = false
        composeRule.onNodeWithText(string(R.string.rss_opml_first_fetch_daily_off)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.rss_later)).performClick()
        composeRule.runOnIdle { assertEquals(1, later) }
    }
}
