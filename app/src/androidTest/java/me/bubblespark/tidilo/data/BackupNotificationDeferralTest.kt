package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performSemanticsAction
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.TidiloApp
import me.bubblespark.tidilo.data.backup.BackupCounts
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.HeldBackup
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.backup.RestoreResult
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** A notification tapped during a backup waits until the user has closed the result and left Settings. */
class BackupNotificationDeferralTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private var notification by mutableStateOf<String?>(null)

    private fun text(id: Int) = hasText(composeRule.activity.getString(id))
    private fun await(matcher: SemanticsMatcher) =
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun click(matcher: SemanticsMatcher) {
        await(matcher and hasClickAction())
        composeRule.onAllNodes(matcher and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private val notificationScreen get() = text(R.string.notification_clear_history)
    private val back get() = hasContentDescription(composeRule.activity.getString(R.string.common_back))

    private fun launchApp(backup: HeldBackup) = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) {
            TidiloApp(notificationRoute = notification, onNotificationConsumed = { notification = null },
                backupRepository = backup.repository)
        }
    }

    @Test fun notificationWaitsForTheResultToClose() = HeldBackup().use { backup ->
        launchApp(backup)
        click(hasContentDescription(composeRule.activity.getString(R.string.navigation_open)))
        click(text(R.string.title_settings))
        click(text(R.string.backup_title))
        await(text(R.string.backup_action))
        composeRule.runOnUiThread { check(backup.repository.start("target", includePrivate = true)) }
        await(text(R.string.backup_phase_collecting))

        notification = "notifications"
        composeRule.waitForIdle()
        composeRule.onNode(text(R.string.backup_phase_collecting)).assertExists()

        backup.counts.complete(BackupCounts(1, 0, 0))
        await(text(R.string.backup_saved_title))
        composeRule.waitForIdle()
        composeRule.onNode(text(R.string.backup_saved_title)).assertExists()

        click(text(R.string.common_close))
        composeRule.onNode(text(R.string.backup_action) and hasClickAction()).assertExists()
        assertEquals("notifications", notification)

        click(back)
        await(text(R.string.settings_section_data))
        click(back)
        await(notificationScreen)
        composeRule.runOnIdle { assertEquals(null, notification) }
    }

    @Test fun notificationOpensAtOnceWhenTheBackupIsNotOnScreen() = HeldBackup().use { backup ->
        launchApp(backup)
        await(hasTestTag("discover_header"))
        composeRule.runOnUiThread { check(backup.repository.start("target", includePrivate = true)) }
        composeRule.waitUntil(5_000) { backup.repository.state.value is BackupState.Running }
        notification = "notifications"
        await(notificationScreen)
    }

    @Test fun notificationWaitsForTheRestoreConfirmationAndResult() = HeldBackup().use { backup ->
        launchApp(backup)
        click(hasContentDescription(composeRule.activity.getString(R.string.navigation_open)))
        click(text(R.string.title_settings))
        click(text(R.string.backup_title))
        await(text(R.string.backup_action))
        composeRule.runOnUiThread { check(backup.repository.startRestore("source")) }
        await(text(R.string.restore_confirm_title))

        notification = "notifications"
        composeRule.waitForIdle()
        composeRule.onNode(text(R.string.restore_confirm_title)).assertExists()

        composeRule.runOnUiThread { backup.repository.confirmRestore(RestoreOptions()) }
        await(text(R.string.restore_phase_restoring))
        backup.restored.complete(RestoreResult(1, 0, emptyList(), 0, false, emptyList()))
        await(text(R.string.restore_done_title))
        composeRule.waitForIdle()
        composeRule.onNode(text(R.string.restore_done_title)).assertExists()
        assertEquals("notifications", notification)
    }

    @Test fun openRssSettingsFromRestoreResultClosesResultAndOpensRssSettings() = HeldBackup().use { backup ->
        launchApp(backup)
        click(hasContentDescription(composeRule.activity.getString(R.string.navigation_open)))
        click(text(R.string.title_settings))
        click(text(R.string.backup_title))
        await(text(R.string.backup_action))
        composeRule.runOnUiThread { check(backup.repository.startRestore("source")) }
        await(text(R.string.restore_confirm_title))
        composeRule.runOnUiThread { backup.repository.confirmRestore(RestoreOptions()) }
        backup.restored.complete(RestoreResult(1, 0, emptyList(), 1, dailyFetchOff = true, emptyList()))
        await(text(R.string.restore_open_rss_settings))

        click(text(R.string.restore_open_rss_settings))
        await(text(R.string.rss_title))
        composeRule.runOnIdle { assertEquals(BackupState.Idle, backup.repository.state.value) }
    }
}
