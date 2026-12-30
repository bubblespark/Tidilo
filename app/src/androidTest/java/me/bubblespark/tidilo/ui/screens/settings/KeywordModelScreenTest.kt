package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelFailure
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class KeywordModelScreenTest {
    @get:Rule val composeRule = createComposeRule()

    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val size = "49 MB"
    private val calls = mutableListOf<String>()
    private var metered = false
    private var switch by mutableStateOf(true)
    private var runCard by mutableStateOf<KeywordRunCard?>(null)
    private var state by mutableStateOf(state(KeywordModelState.NOT_DOWNLOADED, KeywordModelCard.Offer))

    private fun state(model: KeywordModelState, card: KeywordModelCard?) = KeywordModelUiState(model, card,
        number = if (model == KeywordModelState.NOT_DOWNLOADED) null else 1, bytes = 49_000_000, totalBytes = 49_000_000, missingBytes = 28_000_000)

    private fun text(id: Int, vararg arguments: Any) = context.getString(id, *arguments)

    private fun button(label: String) = composeRule.onNode(hasText(label) and hasClickAction() and !hasAnyAncestor(isDialog()))

    private fun inDialog(label: String) = composeRule.onNode(hasText(label) and hasClickAction() and hasAnyAncestor(isDialog()))

    private fun show(model: KeywordModelState, card: KeywordModelCard?) {
        state = state(model, card)
        composeRule.waitForIdle()
    }

    private fun tap(label: String, vararg expected: String) {
        button(label).performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals(label, expected.toList(), calls)
        calls.clear()
    }

    private fun tapInDialog(label: String, vararg expected: String) {
        inDialog(label).performClick()
        composeRule.waitForIdle()
        assertEquals(label, expected.toList(), calls)
        calls.clear()
    }

    private fun setContent() = composeRule.setContent {
        TidiloTheme(blurEnabled = false, dynamicColor = false) {
            KeywordModelContent(state, switch, runCard, { metered }, onNavigateBack = {}, onTaggingChange = { switch = it },
                onDownload = { calls += if (it) "download on any network" else "download on Wi-Fi" },
                onStop = { calls += "stop" }, onDeletePartial = { calls += "delete partial" }, onDeleteModel = { calls += "delete" },
                onUseAnyway = { calls += "use" }, onStartRun = { calls += "start run" }, onStopRun = { calls += "stop run" },
                onCloseRun = { calls += "close $it" })
        }
    }

    @Test fun downloadStartsAndGoesOn() {
        setContent()
        val deletePartial = text(R.string.keyword_model_delete_partial)

        tap(text(R.string.keyword_model_download, size), "download on Wi-Fi")
        metered = true
        tap(text(R.string.keyword_model_download, size))
        tapInDialog(text(R.string.keyword_model_metered_wait), "download on Wi-Fi")
        tap(text(R.string.keyword_model_download, size))
        tapInDialog(text(R.string.keyword_model_metered_download), "download on any network")

        metered = false
        show(KeywordModelState.NOT_DOWNLOADED, KeywordModelCard.Stopped(21_000_000))
        tap(text(R.string.keyword_model_resume), "download on Wi-Fi")
        tap(deletePartial, "delete partial")
        show(KeywordModelState.NOT_DOWNLOADED, KeywordModelCard.Failed(KeywordModelFailure.BROKEN_FILE, 21_000_000))
        tap(text(R.string.keyword_model_try_again), "download on Wi-Fi")
        tap(deletePartial, "delete partial")
    }

    @Test fun downloadUnderWayCanBeStopped() {
        setContent()
        val stop = text(R.string.keyword_model_stop)

        for (card in listOf(KeywordModelCard.Downloading(21_000_000), KeywordModelCard.Checking, KeywordModelCard.Retrying(0),
            KeywordModelCard.Waiting(unmetered = false, 0))) {
            show(KeywordModelState.NOT_DOWNLOADED, card)
            tap(stop, "stop")
        }
        show(KeywordModelState.NOT_DOWNLOADED, KeywordModelCard.Waiting(unmetered = true, 21_000_000))
        tap(text(R.string.keyword_model_use_mobile), "download on any network")
        tap(stop, "stop")
    }

    @Test fun modelOnThePhoneIsUpdatedSwitchedAndDeleted() {
        setContent()
        val delete = text(R.string.keyword_model_delete)

        show(KeywordModelState.UPDATE_OFFERED, KeywordModelCard.Offer)
        tap(text(R.string.keyword_model_update, size), "download on Wi-Fi")
        show(KeywordModelState.UPDATE_OFFERED, KeywordModelCard.Undecided(0.8996))
        tap(text(R.string.keyword_model_use_anyway), "use")
        tap(text(R.string.keyword_model_delete_unused), "delete partial")
        show(KeywordModelState.UPDATE_NEEDED, KeywordModelCard.Offer)
        tap(text(R.string.keyword_model_update, size), "download on Wi-Fi")
        show(KeywordModelState.UPDATE_NEEDED, KeywordModelCard.Downloading(21_000_000))
        button(delete).performScrollTo().assertIsNotEnabled()
        show(KeywordModelState.NOT_LOADABLE, KeywordModelCard.Offer)
        tap(text(R.string.keyword_model_download_again, size), "download on Wi-Fi")
        button(delete).performScrollTo().assertIsEnabled()

        show(KeywordModelState.UP_TO_DATE, null)
        val toggle = composeRule.onNode(isToggleable())
        toggle.performScrollTo().assertIsOn().performClick()
        toggle.assertIsOff().performClick()
        toggle.assertIsOn()
        tap(delete)
        tapInDialog(text(R.string.common_cancel))
        tap(delete)
        tapInDialog(text(R.string.common_delete), "delete")
    }

    @Test fun existingBookmarksAreOfferedRunAndClosed() {
        setContent()
        val start = text(R.string.keyword_run_start)
        val stop = text(R.string.keyword_model_stop)
        val close = text(R.string.common_close)
        fun showRun(card: KeywordRunCard?) {
            runCard = card
            show(KeywordModelState.UP_TO_DATE, null)
        }

        showRun(KeywordRunCard.Offer(1))
        button(close).assertDoesNotExist()
        tap(start, "start run")
        showRun(KeywordRunCard.Running(0, 1))
        tap(stop, "stop run")
        showRun(KeywordRunCard.Waiting(72, 120, reload = false))
        button(text(R.string.keyword_model_open)).assertDoesNotExist()
        tap(stop, "stop run")
        val finished = KeywordRunCard.Finished(190, 120, 35)
        showRun(finished)
        tap(close, "close $finished")
        // As with the switch off.
        showRun(null)
        for (label in listOf(start, stop, close)) button(label).assertDoesNotExist()
    }
}
