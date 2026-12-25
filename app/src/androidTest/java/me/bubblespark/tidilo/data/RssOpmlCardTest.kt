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
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.backup.BackupDestination
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.rss.OpmlRepository
import me.bubblespark.tidilo.data.rss.RssRepository
import me.bubblespark.tidilo.ui.screens.settings.OpmlNotice
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsScreen
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsViewModel
import org.junit.Assert.assertNull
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
        var notice by mutableStateOf<OpmlNotice?>(null)
        composeRule.setContent { Themed { RssOpmlPreviewSheet(preview, notice, { toggled += it }, {}, {}, {}) } }
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_group_new, 3)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_group_subscribed, 1)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_group_invalid, 1)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_add_count, 2)).assertIsEnabled()
        composeRule.onNodeWithText("Feed 3").assert(SemanticsMatcher.keyIsDefined(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Feed 4").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Broken").assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.ToggleableState))
        composeRule.onNodeWithText("Feed 3").performClick()
        composeRule.runOnIdle { assertEquals(listOf(feed(3).url!!), toggled) }
        // A refused Add is explained inside the sheet.
        notice = OpmlNotice.Offline
        composeRule.onNodeWithText(string(R.string.rss_opml_offline)).assert(liveRegion)
        notice = OpmlNotice.BackupRunning
        composeRule.onNodeWithText(string(R.string.rss_opml_backup_running)).assert(liveRegion)
    }

    @Test fun running_showsProgressThenStopping() {
        var state by mutableStateOf<OpmlState>(OpmlState.Running(5, 12, feed(6)))
        composeRule.setContent { Themed { Card(state) } }
        // Only the step is a live region; the count is read on focus.
        composeRule.onNodeWithText(string(R.string.rss_opml_adding)).assert(liveRegion)
        composeRule.onNodeWithText(string(R.string.rss_opml_progress, 5, 12)).assert(SemanticsMatcher.keyNotDefined(SemanticsProperties.LiveRegion))
        composeRule.onNodeWithText("Feed 6").assertExists()
        composeRule.onNodeWithText(string(R.string.rss_cancel)).assertExists()
        state = OpmlState.Running(5, 12, feed(6), stopping = true)
        composeRule.onNodeWithText(string(R.string.rss_opml_stopping)).assert(liveRegion)
        composeRule.onNodeWithText(string(R.string.rss_opml_progress, 5, 12)).assertExists()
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
        composeRule.onNodeWithText(string(R.string.notification_failure_not_found)).assertExists()
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_result_not_attempted, 1)).assertExists()
        composeRule.onNodeWithText("Feed 2").assertExists()
        composeRule.onNodeWithText(string(R.string.common_close)).assertExists()
        composeRule.onNodeWithText(string(R.string.rss_opml_retry)).performClick()
        composeRule.runOnIdle { assertEquals(1, retried) }
    }

    @Test fun firstFetchDialog_notesDailyOffAndBlockedFetch() {
        var later = 0
        var dailyOff by mutableStateOf(true)
        var status by mutableStateOf<String?>(null)
        composeRule.setContent {
            Themed { RssOpmlFirstFetchDialog(dailyOff, fetchEnabled = status == null, fetchStatus = status, onLater = { later++ }, onFetchNow = {}) }
        }
        composeRule.onNodeWithText(string(R.string.rss_opml_first_fetch_title)).assertExists()
        composeRule.onNodeWithText(string(R.string.rss_opml_first_fetch_daily_off)).assertExists()
        composeRule.onNodeWithText(string(R.string.rss_fetch_now)).assertIsEnabled()
        status = string(R.string.rss_opml_fetch_running)
        composeRule.onNodeWithText(string(R.string.rss_opml_fetch_running)).assertExists()
        composeRule.onNodeWithText(string(R.string.rss_fetch_now)).assertIsNotEnabled()
        dailyOff = false
        composeRule.onNodeWithText(string(R.string.rss_opml_first_fetch_daily_off)).assertDoesNotExist()
        composeRule.onNodeWithText(string(R.string.rss_later)).performClick()
        composeRule.runOnIdle { assertEquals(1, later) }
    }

    @Test fun savedNotice_withoutFileName_hasNoEmptyQuotes() {
        composeRule.setContent {
            Themed {
                RssOpmlCard(OpmlState.Idle, OpmlNotice.Saved(null, 3), hasFeeds = true, busy = false,
                    onAdd = {}, onSave = {}, onCancel = {}, onRetry = {}, onClose = {}, onDismissNotice = {})
            }
        }
        composeRule.onNodeWithText(plural(R.plurals.rss_opml_saved_unnamed, 3)).assertExists()
    }

    @Test fun firstFetchDialog_waitsForLoadedSettings(): Unit = runBlocking {
        val settingsLoaded = CompletableDeferred<Unit>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val db = Room.inMemoryDatabaseBuilder(activity, AppDatabase::class.java).build()
        try {
            val file = """<opml version="2.0"><head/><body><outline xmlUrl="https://opml-card.example/1"/></body></opml>"""
            val storage = object : BackupDestination {
                override fun displayName(target: String) = "feeds.opml"
                override fun isEmpty(target: String) = false
                override fun open(target: String): OutputStream = throw UnsupportedOperationException()
                override fun read(target: String): InputStream = file.byteInputStream()
                override fun delete(target: String) = Unit
            }
            val opml = OpmlRepository(scope, { _, _, onLocked -> onLocked() }, { emptySet() }, { emptyList() },
                { emptySet() }, storage, { false })
            opml.open("file")
            assertNull(opml.start())
            withTimeout(5_000) { opml.state.first { it is OpmlState.Finished } }
            val model = RssSettingsViewModel(activity.application, SavedStateHandle(),
                RssRepository(activity, db, scheduleChanged = {}, enqueueInitial = { _, _, _ -> }),
                networkStateOverride = { true to true }, initializeSettings = { settingsLoaded.await() }, opml = opml)
            composeRule.setContent {
                Themed { RssSettingsScreen(onNavigateBack = {}, model = model, isNotificationPermissionGranted = { true }) }
            }
            composeRule.waitForIdle()
            composeRule.onNodeWithText(string(R.string.rss_opml_first_fetch_title)).assertDoesNotExist()
            settingsLoaded.complete(Unit)
            composeRule.waitUntil(5_000) {
                composeRule.onAllNodes(hasText(string(R.string.rss_opml_first_fetch_title))).fetchSemanticsNodes().isNotEmpty()
            }
        } finally {
            scope.cancel()
            db.close()
        }
    }
}
