package me.bubblespark.tidilo.data

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.TidiloApp
import me.bubblespark.tidilo.data.backup.BackupMarker
import me.bubblespark.tidilo.data.backup.HeldBackup
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

/** What the next start says about a backup or restore that the end of the process cut off. */
class InterruptedBackupNoticeTest {
    @get:Rule val composeRule = createComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    private fun text(id: Int, vararg args: Any) = hasText(context.getString(id, *args))
    private fun assertNoNotice() = composeRule.onAllNodes(isDialog()).assertCountEquals(0)

    @Test fun interruptedRunIsReportedOnce(): Unit = HeldBackup(BackupMarker(BackupMarker.BACKUP, "tidilo-backup.json")).use { backup ->
        composeRule.setContent {
            TidiloTheme(blurEnabled = false, dynamicColor = false) { TidiloApp(backupRepository = backup.repository) }
        }
        composeRule.awaitNode(text(R.string.backup_interrupted_body, "tidilo-backup.json"))
        composeRule.touchNode(text(R.string.backup_open_backup_restore) and hasClickAction())

        composeRule.awaitNode(text(R.string.backup_action))
        composeRule.waitForIdle()
        assertNoNotice()
        assertNull(backup.marker)

        composeRule.touchNode(hasContentDescription(context.getString(R.string.common_back)) and hasClickAction())
        composeRule.awaitNode(hasTestTag("discover_header"))
        composeRule.waitForIdle()
        assertNoNotice()
    }
}
