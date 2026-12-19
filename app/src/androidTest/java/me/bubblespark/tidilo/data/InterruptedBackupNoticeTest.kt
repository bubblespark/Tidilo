package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.compose.LocalLifecycleOwner
import java.util.concurrent.CountDownLatch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.TidiloApp
import me.bubblespark.tidilo.data.backup.BackupMarker
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.HeldBackup
import me.bubblespark.tidilo.data.backup.RunKind
import me.bubblespark.tidilo.ui.screens.settings.InterruptedBackupDialog
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** Startup notice for an interrupted backup, restore, or browser-bookmarks run. */
class InterruptedBackupNoticeTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private var notification by mutableStateOf<String?>(null)

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)
    private fun text(id: Int, vararg args: Any) = hasText(string(id, *args))
    private fun await(matcher: SemanticsMatcher) =
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun click(matcher: SemanticsMatcher) {
        await(matcher and hasClickAction())
        composeRule.onAllNodes(matcher and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private val back get() = hasContentDescription(string(R.string.common_back))
    private val openBackupRestore get() = text(R.string.backup_open_backup_restore)

    private fun launchApp(backup: HeldBackup) = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) {
            TidiloApp(
                notificationRoute = notification,
                onNotificationConsumed = { notification = null },
                backupRepository = backup.repository
            )
        }
    }

    private fun assertDialogHasTalkBackAnnouncement(title: String, body: String) {
        composeRule.onNode(hasText(title) and hasAnyAncestor(isDialog())).assertExists()
        composeRule.onNode(hasText(body) and hasAnyAncestor(isDialog())).assertExists()
        val paneNodes = composeRule.onAllNodes(
            SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle) and hasAnyAncestor(isDialog()),
            useUnmergedTree = true
        ).fetchSemanticsNodes()
        assertTrue(
            "Expected a non-empty dialog PaneTitle for TalkBack announcement",
            paneNodes.any { it.config[SemanticsProperties.PaneTitle].isNotBlank() }
        )
    }

    @Test fun openActionNavigatesToBackupRestoreWithoutRepeatingNotice() =
        HeldBackup(BackupMarker(BackupMarker.BACKUP, "tidilo-backup.json")).use { backup ->
            launchApp(backup)
            await(text(R.string.backup_interrupted_title))
            assertDialogHasTalkBackAnnouncement(
                string(R.string.backup_interrupted_title),
                string(R.string.backup_interrupted_body, "tidilo-backup.json")
            )
            composeRule.waitUntil(5_000) { backup.marker == null }

            click(openBackupRestore)
            await(text(R.string.backup_action))
            composeRule.runOnIdle { assertEquals(BackupState.Idle, backup.repository.state.value) }
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)

            click(back)
            await(hasTestTag("discover_header"))
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
        }

    @Test fun closeDismissesNoticeAndBackupRestoreShowsNone() =
        HeldBackup(BackupMarker(BackupMarker.RESTORE, "restore.json")).use { backup ->
            launchApp(backup)
            await(text(R.string.restore_interrupted_title))
            composeRule.onNode(text(R.string.restore_interrupted_body, "restore.json")).assertExists()
            composeRule.waitUntil(5_000) { backup.marker == null }

            click(text(R.string.common_close))
            composeRule.runOnIdle { assertEquals(BackupState.Idle, backup.repository.state.value) }
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)

            click(hasContentDescription(string(R.string.navigation_open)))
            click(text(R.string.title_settings))
            click(text(R.string.backup_title))
            await(text(R.string.backup_action))
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
        }

    @Test fun normalStartShowsNoNotice() = HeldBackup().use { backup ->
        launchApp(backup)
        await(hasTestTag("discover_header"))
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
    }

    @Test fun allRunKindsShowTheirOwnWordingAndTalkBackSemantics() {
        var state by mutableStateOf(BackupState.Interrupted("backup.json", RunKind.BACKUP))
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                InterruptedBackupDialog(state = state, onShown = {}, onClose = {}, onOpenBackupRestore = {})
            }
        }
        assertDialogHasTalkBackAnnouncement(
            string(R.string.backup_interrupted_title),
            string(R.string.backup_interrupted_body, "backup.json")
        )

        state = BackupState.Interrupted("restore.json", RunKind.RESTORE)
        composeRule.waitForIdle()
        assertDialogHasTalkBackAnnouncement(
            string(R.string.restore_interrupted_title),
            string(R.string.restore_interrupted_body, "restore.json")
        )

        state = BackupState.Interrupted("bookmarks.html", RunKind.BROWSER_BOOKMARKS)
        composeRule.waitForIdle()
        assertDialogHasTalkBackAnnouncement(
            string(R.string.browser_bookmarks_interrupted_title),
            string(R.string.browser_bookmarks_interrupted_body, "bookmarks.html")
        )
    }

    @Test fun errorNotificationOpensDestinationWithoutInterruptingAndShowsOnReturn() =
        HeldBackup(BackupMarker(BackupMarker.BACKUP, "lost.json")).use { backup ->
            notification = "notifications"
            launchApp(backup)
            await(text(R.string.notification_clear_history))
            composeRule.waitForIdle()
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
            assertNotNull(backup.marker)

            click(back)
            await(text(R.string.backup_interrupted_title))
            composeRule.onNode(text(R.string.backup_interrupted_body, "lost.json")).assertExists()
            composeRule.waitUntil(5_000) { backup.marker == null }
        }

    @Test fun rssUpdateNotificationReachesLibraryThenShowsNotice() =
        HeldBackup(BackupMarker(BackupMarker.RESTORE, "rss-case.json")).use { backup ->
            notification = "library"
            launchApp(backup)
            await(text(R.string.restore_interrupted_title))
            composeRule.runOnIdle { assertNull(notification) }
            composeRule.onNode(text(R.string.restore_interrupted_body, "rss-case.json")).assertExists()
            composeRule.waitUntil(5_000) { backup.marker == null }

            click(text(R.string.common_close))
            await(text(R.string.library_header_title))
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
        }

    @Test fun seenNoticeDoesNotReappearAfterNotificationNavigation() =
        HeldBackup(BackupMarker(BackupMarker.BACKUP, "seen-once.json")).use { backup ->
            launchApp(backup)
            await(text(R.string.backup_interrupted_title))
            composeRule.waitUntil(5_000) { backup.marker == null }

            notification = "notifications"
            await(text(R.string.notification_clear_history))
            composeRule.runOnIdle { assertEquals(BackupState.Idle, backup.repository.state.value) }

            click(back)
            await(hasTestTag("discover_header"))
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)

            click(hasContentDescription(string(R.string.navigation_open)))
            click(text(R.string.title_settings))
            click(text(R.string.backup_title))
            await(text(R.string.backup_action))
            assertEquals(0, composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().size)
        }

    @Test fun alreadyOnBackupRestoreShowsCloseOnly() {
        val release = CountDownLatch(1)
        try {
            HeldBackup(
                initialMarker = BackupMarker(BackupMarker.BACKUP, "late.json"),
                onReadMarker = { release.await() }
            ).use { backup ->
                launchApp(backup)
                click(hasContentDescription(string(R.string.navigation_open)))
                click(text(R.string.title_settings))
                click(text(R.string.backup_title))
                await(text(R.string.backup_action))

                release.countDown()
                await(text(R.string.backup_interrupted_title))
                assertEquals(0, composeRule.onAllNodes(openBackupRestore).fetchSemanticsNodes().size)
                click(text(R.string.common_close))
                composeRule.runOnIdle { assertEquals(BackupState.Idle, backup.repository.state.value) }
            }
        } finally {
            release.countDown()
        }
    }

    @Test fun markerSurvivesUntilResumed() {
        var shownCount = 0
        lateinit var registry: LifecycleRegistry
        val owner = object : LifecycleOwner {
            override val lifecycle: Lifecycle get() = registry
        }
        composeRule.runOnUiThread {
            registry = LifecycleRegistry(owner)
            registry.currentState = Lifecycle.State.STARTED
        }
        composeRule.setContent {
            CompositionLocalProvider(LocalLifecycleOwner provides owner) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    InterruptedBackupDialog(
                        state = BackupState.Interrupted("bg.json", RunKind.BACKUP),
                        onShown = { shownCount++ },
                        onClose = {},
                        onOpenBackupRestore = {}
                    )
                }
            }
        }
        composeRule.runOnIdle { assertEquals(0, shownCount) }

        composeRule.runOnUiThread { registry.currentState = Lifecycle.State.RESUMED }
        composeRule.runOnIdle { assertEquals(1, shownCount) }
    }
}
