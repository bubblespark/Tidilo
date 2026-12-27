package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.backup
import me.bubblespark.tidilo.data.db.RestoreFixture.Companion.json
import org.junit.Assert.assertEquals
import org.junit.Test

/** Runs that end without a file or a new bookmark. */
class BackupRestoreFailureTest : BackupRestoreTestBase() {
    @Test fun cancelChangesNothing() {
        file.writeText(backup(json("id" to "a", "url" to "https://site.invalid/a", "title" to "Saved", "isPrivate" to false, "createdAt" to 1L)).toString())
        composeRule.setContent { Screen() }
        // The run waits as it would for a storage app that does not answer.
        library.ready = CompletableDeferred()
        pressOnPage(R.string.restore_action)
        choose(file)
        pressInDialog(R.string.restore_phase_reading, R.string.common_cancel)
        awaitPage()

        library.ready = CompletableDeferred(Unit)
        // The message covers the end of the page for four seconds of the test clock.
        composeRule.mainClock.advanceTimeBy(5_000)
        assertEquals(0, count(R.string.restore_cancelled))
        pressOnPage(R.string.restore_action)
        choose(file)
        pressInDialog(R.string.restore_confirm_title, R.string.common_cancel)
        awaitPage()
        assertEquals(emptyList<BookmarkEntity>(), library.bookmarks())
    }

    @Test fun failuresSaySo() {
        composeRule.setContent { Screen() }
        pressOnPage(R.string.backup_action)
        choose(File(dir, "missing/backup.json"))
        pressInDialog(R.string.backup_failed_title, R.string.common_close)

        file.writeText("{}")
        pressOnPage(R.string.restore_action)
        choose(file)
        pressInDialog(R.string.restore_failed_title, R.string.common_close)
        awaitPage()
    }

    @Test fun resultMasksPrivateItems() {
        val wasVisible = AppConfig.isPrivateContentVisible.value
        composeRule.runOnUiThread { AppConfig.setPrivateContentVisible(false) }
        try {
            // Neither address can be restored.
            file.writeText(backup(json("title" to "Secret page", "url" to "secret:page", "isPrivate" to true),
                json("title" to "Public page", "url" to "public:page", "isPrivate" to false)).toString())
            composeRule.setContent { Screen() }
            pressOnPage(R.string.restore_action)
            choose(file)
            pressInDialog(R.string.restore_confirm_title, R.string.restore_action)
            awaitDialog(R.string.restore_done_nothing_new_title)
            for (name in listOf(string(R.string.restore_problem_masked), "public:page")) {
                composeRule.onNode(hasScrollToNodeAction()).performScrollToNode(hasText(name))
                composeRule.onAllNodes(hasText("secret", substring = true, ignoreCase = true), useUnmergedTree = true).assertCountEquals(0)
            }
        } finally {
            composeRule.runOnUiThread { AppConfig.setPrivateContentVisible(wasVisible) }
        }
    }
}
