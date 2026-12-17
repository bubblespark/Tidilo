package me.bubblespark.tidilo.ui.screens.settings

import android.accessibilityservice.AccessibilityService
import android.net.Uri
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.core.app.ActivityOptionsCompat
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.backup.BackupCounts
import me.bubblespark.tidilo.data.backup.BackupPhase
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.HeldBackup
import me.bubblespark.tidilo.data.backup.RestoreFailure
import me.bubblespark.tidilo.data.backup.RunKind
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class BackupRestoreScreenTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    private fun string(id: Int, vararg args: Any) = composeRule.activity.getString(id, *args)
    private fun onButton(id: Int) = composeRule.onNode(hasText(string(id)) and hasClickAction())
    private fun onSwitch() = composeRule.onNode(hasText(string(R.string.backup_include_private_title)) and
        SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Switch))

    private var state: BackupState by mutableStateOf(BackupState.Idle)
    private var cancelResult: RunKind? = null
    private val calls = mutableListOf<String>()

    private fun showContent() = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) {
            BackupRestoreContent(state, showPrivate = true, includePrivate = true, onIncludePrivateChange = { calls += "switch" },
                onBackUp = { calls += "start" }, onRestore = { calls += "restore" }, onAddBrowserBookmarks = { calls += "browser" },
                onConfirmRestore = { calls += "confirm" }, onConfirmBrowserBookmarks = { calls += "confirm-browser:$it" },
                onCancel = { calls += "cancel"; cancelResult },
                onResultShown = { calls += "shown" }, onClose = { calls += "close" },
                onOpenRssSettings = { calls += "rss" }, onNavigateBack = { calls += "back" })
        }
    }

    @Test fun onlyCancelRespondsWhileRunning() {
        state = BackupState.Running(BackupPhase.COLLECTING, 1, 2)
        showContent()
        composeRule.onNode(hasText(string(R.string.backup_progress_count, 1, 2))).assertExists()
        assertEquals(1, composeRule.onAllNodes(hasClickAction() and hasAnyAncestor(isDialog())).fetchSemanticsNodes().size)

        assertTrue(instrumentation.uiAutomation.performGlobalAction(AccessibilityService.GLOBAL_ACTION_BACK))
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ESCAPE)
        composeRule.waitForIdle()
        composeRule.onNode(hasText(string(R.string.backup_phase_collecting))).assertExists()
        assertEquals(emptyList<String>(), calls)

        // Keyboard focus stays inside the dialog, so the only thing Enter can reach is Cancel.
        repeat(6) { instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_TAB) }
        instrumentation.sendKeyDownUpSync(KeyEvent.KEYCODE_ENTER)
        composeRule.waitForIdle()
        assertEquals(listOf("cancel"), calls)
    }

    @Test fun resultsAreShownAndClosed() {
        showContent()
        state = BackupState.Finished(BackupCounts(1200, 1, 0), "tidilo-backup-20261215.json")
        fun count(id: Int, count: Int) = composeRule.activity.resources.getQuantityString(id, count, count)
        composeRule.onNode(hasText("tidilo-backup-20261215.json")).assertExists()
        composeRule.onNode(hasText(listOf(count(R.plurals.backup_saved_bookmarks, 1200),
            count(R.plurals.backup_saved_collections, 1), count(R.plurals.backup_saved_subscriptions, 0)).joinToString("\n"))).assertExists()
        composeRule.runOnIdle { assertEquals(listOf("shown"), calls) }
        onButton(R.string.common_close).performClick()
        composeRule.runOnIdle { assertEquals(listOf("shown", "close"), calls) }

        state = BackupState.Interrupted("tidilo-backup.json")
        composeRule.onNode(hasText(string(R.string.backup_interrupted_body, "tidilo-backup.json"))).assertExists()
        composeRule.runOnIdle { assertEquals("shown", calls.last()) }
        state = BackupState.Interrupted("tidilo-backup.json", RunKind.RESTORE)
        composeRule.onNode(hasText(string(R.string.restore_interrupted_body, "tidilo-backup.json"))).assertExists()
    }

    @Test fun cancelShowsMessageOnlyWhenCancelSucceeded() {
        showContent()
        cancelResult = RunKind.BACKUP
        state = BackupState.Running(BackupPhase.COLLECTING, 1, 2)
        onButton(R.string.common_cancel).performClick()
        state = BackupState.Idle
        composeRule.onNode(hasText(string(R.string.backup_cancelled))).assertExists()

        state = BackupState.Running(BackupPhase.READING)
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodes(hasText(string(R.string.backup_cancelled))).fetchSemanticsNodes().size)

        cancelResult = RunKind.RESTORE
        onButton(R.string.common_cancel).performClick()
        state = BackupState.Idle
        composeRule.onNode(hasText(string(R.string.restore_cancelled))).assertExists()

        cancelResult = null
        state = BackupState.Running(BackupPhase.RESTORING, 1, 2)
        onButton(R.string.common_cancel).performClick()
        composeRule.waitForIdle()
        assertEquals(0, composeRule.onAllNodes(hasText(string(R.string.restore_cancelled))).fetchSemanticsNodes().size)
        assertEquals(0, composeRule.onAllNodes(hasText(string(R.string.backup_cancelled))).fetchSemanticsNodes().size)
    }

    @Test fun browserRunTextsHaveTheirOwnWording() {
        state = BackupState.Interrupted("bookmarks.html", RunKind.BROWSER_BOOKMARKS)
        showContent()
        composeRule.onNode(hasText(string(R.string.browser_bookmarks_interrupted_body, "bookmarks.html"))).assertExists()

        for ((reason, text) in listOf(
            RestoreFailure.NOT_BOOKMARKS to R.string.browser_bookmarks_failed_not_bookmarks,
            RestoreFailure.TOO_LARGE to R.string.browser_bookmarks_failed_too_large,
            RestoreFailure.UNREADABLE to R.string.restore_failed_unreadable,
            RestoreFailure.WRITE to R.string.browser_bookmarks_failed_write
        )) {
            state = BackupState.RestoreFailed(reason, RunKind.BROWSER_BOOKMARKS)
            composeRule.onNode(hasText(string(R.string.browser_bookmarks_failed_title))).assertExists()
            composeRule.onNode(hasText(string(text))).assertExists()
        }

        state = BackupState.Running(BackupPhase.ADDING, 1, 2)
        composeRule.onNode(hasText(string(R.string.browser_bookmarks_phase_adding))).assertExists()
        cancelResult = RunKind.BROWSER_BOOKMARKS
        onButton(R.string.common_cancel).performClick()
        state = BackupState.Idle
        composeRule.onNode(hasText(string(R.string.browser_bookmarks_cancelled))).assertExists()
    }

    private val pickers = mutableListOf<Int>()
    private val inputs = mutableListOf<Any?>()
    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I, options: ActivityOptionsCompat?) {
                pickers += requestCode
                inputs += input
            }
        }
    }

    private fun showScreen(backup: HeldBackup) = StateRestorationTester(composeRule).apply {
        setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) { BackupRestoreScreen({}, {}, backup.repository) }
            }
        }
    }

    private fun pickerReturns(uri: Uri?) {
        composeRule.runOnUiThread { registryOwner.activityResultRegistry.dispatchResult(pickers.last(), uri) }
        composeRule.waitForIdle()
    }

    @Test fun switchedOffPrivateContentStaysOffWhenRecreatedBehindThePicker() = HeldBackup().use { backup ->
        val restoration = showScreen(backup)
        onSwitch().assertIsOn().performClick()
        onButton(R.string.backup_action).performScrollTo().performClick()
        composeRule.waitForIdle()

        restoration.emulateSavedInstanceStateRestore()
        onSwitch().assertIsOff()
        pickerReturns(Uri.parse("content://test/backup"))
        composeRule.waitUntil(5_000) { backup.includedPrivate != null }
        assertEquals(false, backup.includedPrivate)
    }

    @Test fun onlyOnePickerOpensUntilItReturns() = HeldBackup().use { backup ->
        val restoration = showScreen(backup)
        val backUp = onButton(R.string.backup_action).fetchSemanticsNode().config[SemanticsActions.OnClick].action!!
        composeRule.runOnUiThread { repeat(2) { backUp() } }
        composeRule.waitForIdle()
        assertEquals(1, pickers.size)

        restoration.emulateSavedInstanceStateRestore()
        onButton(R.string.backup_action).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, pickers.size) }

        pickerReturns(null)
        onButton(R.string.backup_action).performClick()
        composeRule.runOnIdle { assertEquals(2, pickers.size) }
    }

    @Test fun chosenFileThatCannotStartIsDiscarded() = HeldBackup().use { backup ->
        showScreen(backup)
        onButton(R.string.backup_action).performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.runOnUiThread { assertTrue(backup.repository.start("other", includePrivate = true)) }
        pickerReturns(Uri.parse("content://test/second"))
        composeRule.waitUntil(5_000) { backup.deleted.isNotEmpty() }
        assertEquals(listOf("content://test/second"), backup.deleted.toList())
    }

    @Test fun browserPickerPrefersHtmlAndSharesTheOpenPicker() = HeldBackup().use { backup ->
        showScreen(backup)
        onButton(R.string.browser_bookmarks_action).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("text/html", "*/*"), (inputs.single() as Array<*>).toList()) }
        onButton(R.string.backup_action).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(1, pickers.size) }
    }

    @Test fun restorePickerAcceptsAnyFileTypeAndDeletesNothing(): Unit = HeldBackup().use { backup ->
        showScreen(backup)
        onButton(R.string.restore_action).performScrollTo().performClick()
        composeRule.runOnIdle { assertEquals(listOf("*/*"), (inputs.single() as Array<*>).toList()) }
        composeRule.runOnUiThread { assertTrue(backup.repository.start("other", includePrivate = true)) }
        pickerReturns(Uri.parse("content://test/refused"))
        composeRule.runOnUiThread { backup.repository.cancel() }
        composeRule.waitUntil(5_000) { backup.deleted.isNotEmpty() }
        assertEquals(listOf("other"), backup.deleted.toList())

        onButton(R.string.restore_action).performScrollTo().performClick()
        pickerReturns(Uri.parse("content://test/backup"))
        composeRule.waitUntil(5_000) { backup.repository.state.value is BackupState.Confirming }
        composeRule.onNode(hasText(string(R.string.restore_confirm_title))).assertExists()
    }
}
