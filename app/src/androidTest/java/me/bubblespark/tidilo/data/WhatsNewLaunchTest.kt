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
import me.bubblespark.tidilo.BuildConfig
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.TidiloApp
import me.bubblespark.tidilo.data.backup.BackupMarker
import me.bubblespark.tidilo.data.backup.HeldBackup
import me.bubblespark.tidilo.data.changelog.WhatsNewNotice
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** When the What's New sheet appears after an update, beside other ways the app can open. */
class WhatsNewLaunchTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private var notification by mutableStateOf<String?>(null)
    private var seen = "1.0.0"
    private val whatsNew = WhatsNewNotice(
        currentVersion = "1.1.0",
        readSeenVersion = { seen },
        writeSeenVersion = { seen = it },
        isFreshInstallation = { false },
        readChangelog = { "## [1.1.0] - 2026-02-03\n\n### New\n\n- **Entry**: Text.\n" }
    )

    private fun string(id: Int) = composeRule.activity.getString(id)
    private val sheet get() = hasText(string(R.string.whats_new_title))
    private fun await(matcher: SemanticsMatcher) =
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }

    private fun click(matcher: SemanticsMatcher) {
        await(matcher and hasClickAction())
        composeRule.onAllNodes(matcher and hasClickAction()).onFirst().performSemanticsAction(SemanticsActions.OnClick)
        composeRule.waitForIdle()
    }

    private fun launchApp(marker: BackupMarker? = null, check: () -> Unit) = HeldBackup(marker).use { backup ->
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) {
                TidiloApp(
                    notificationRoute = notification,
                    onNotificationConsumed = { notification = null },
                    backupRepository = backup.repository,
                    whatsNew = whatsNew
                )
            }
        }
        check()
    }

    private fun assertLeftUnseenOnDiscover() {
        await(hasTestTag("discover_header"))
        composeRule.onNode(sheet).assertDoesNotExist()
        assertEquals("1.0.0", seen)
    }

    @Test fun showsOnceAfterAnUpdate() = launchApp {
        await(sheet)
        assertEquals("1.0.0", seen)
        click(hasText(string(R.string.common_close)))
        composeRule.waitUntil(5_000) { seen == "1.1.0" }
        await(hasTestTag("discover_header"))
        composeRule.onNode(sheet).assertDoesNotExist()
    }

    @Test fun historyButtonMarksSeenAndBackReturnsWithoutTheSheet() = launchApp {
        await(sheet)
        click(hasText(string(R.string.whats_new_history)))
        await(hasText(string(R.string.changelog_title)))
        // The list reads the changelog bundled in the APK, unlike the sheet of this test.
        await(hasText(composeRule.activity.getString(R.string.whats_new_version, BuildConfig.VERSION_NAME)))
        assertEquals("1.1.0", seen)
        composeRule.onNode(sheet).assertDoesNotExist()
        click(hasContentDescription(string(R.string.common_back)))
        await(hasTestTag("discover_header"))
        composeRule.onNode(sheet).assertDoesNotExist()
    }

    @Test fun rssUpdateNotificationShowsItInLibrary() {
        notification = "library"
        launchApp {
            await(sheet)
            composeRule.runOnIdle { assertNull(notification) }
            composeRule.onNode(hasText(string(R.string.library_header_title)) and !hasTestTag("floating_nav_library")).assertExists()
        }
    }

    @Test fun errorNotificationLeavesItForALaterLaunch() {
        notification = "notifications"
        launchApp {
            await(hasText(string(R.string.notification_clear_history)))
            composeRule.onNode(sheet).assertDoesNotExist()
            click(hasContentDescription(string(R.string.common_back)))
            assertLeftUnseenOnDiscover()
        }
    }

    @Test fun interruptedBackupLeavesItForALaterLaunch() =
        launchApp(BackupMarker(BackupMarker.BACKUP, "tidilo-backup.json")) {
            await(hasText(string(R.string.backup_interrupted_title)))
            composeRule.onNode(sheet).assertDoesNotExist()
            click(hasText(string(R.string.common_close)))
            assertLeftUnseenOnDiscover()
        }
}
