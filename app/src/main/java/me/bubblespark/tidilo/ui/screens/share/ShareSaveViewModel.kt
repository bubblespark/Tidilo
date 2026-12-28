package me.bubblespark.tidilo.ui.screens.share

import androidx.annotation.StringRes
import androidx.lifecycle.ViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.ImportOutcome

/** How a page shared to Tidilo ended, or that it has not ended yet. */
internal enum class ShareResult(@StringRes val text: Int) {
    SAVED(R.string.share_saved),
    ALREADY_SAVED(R.string.share_already_saved),
    STILL_SAVING(R.string.share_still_saving),
    FAILED(R.string.share_failed),
    NO_LINK(R.string.share_no_link)
}

internal sealed interface ShareState {
    data object Saving : ShareState
    /** Not [ended] is [ShareResult.STILL_SAVING] while the import goes on; its result follows. */
    data class Done(val result: ShareResult, val ended: Boolean = true) : ShareState
    data object Closed : ShareState
}

/** After this time a save stops holding the screen and goes on in the background. */
internal const val SHARE_WAIT_MILLIS = 5_000L

/**
 * Runs the import of one share. [scope] outlives the Activity, so closing never stops the import.
 * [onUnseen] gets a result that no card showed or can show any more; a failure is left out because it has its notification.
 */
internal class ShareSaveViewModel(
    private val scope: CoroutineScope,
    private val importUrl: suspend (String) -> ImportOutcome,
    private val onUnseen: (ShareResult) -> Unit
) : ViewModel() {
    private val _state = MutableStateFlow<ShareState>(ShareState.Saving)
    val state: StateFlow<ShareState> = _state.asStateFlow()

    var started = false
        private set

    /** The result the card shows, or showed last. */
    private var shown: ShareResult? = null

    /** Starts once. A null [url] ends as [ShareResult.NO_LINK]. */
    fun start(url: String?) {
        if (started) return
        started = true
        if (url == null) {
            _state.value = ShareState.Done(ShareResult.NO_LINK)
            return
        }
        scope.launch {
            val patience = launch {
                delay(SHARE_WAIT_MILLIS)
                _state.compareAndSet(ShareState.Saving, ShareState.Done(ShareResult.STILL_SAVING, ended = false))
            }
            val result = import(url)
            patience.cancel()
            val before = _state.getAndUpdate { if (it == ShareState.Closed) it else ShareState.Done(result) }
            if (before == ShareState.Closed) reportUnseen(result)
        }
    }

    /** The card begins to show [result]. A new result waits for the running change first. */
    fun onShown(result: ShareResult) {
        shown = result
    }

    /** The Activity is leaving; a result that has not been shown, or that comes later, goes to [onUnseen]. */
    fun close() {
        val before = _state.getAndUpdate { ShareState.Closed }
        if (before is ShareState.Done && before.ended && before.result != shown) reportUnseen(before.result)
    }

    private fun reportUnseen(result: ShareResult) {
        if (result != ShareResult.FAILED) onUnseen(result)
    }

    override fun onCleared() = close()

    private suspend fun import(url: String): ShareResult = try {
        when (importUrl(url)) {
            is ImportOutcome.BookmarkSaved -> ShareResult.SAVED
            is ImportOutcome.SavedDuplicate -> ShareResult.ALREADY_SAVED
            is ImportOutcome.AlreadySaving -> ShareResult.STILL_SAVING
            is ImportOutcome.Failed -> ShareResult.FAILED
        }
    } catch (_: CancellationException) {
        currentCoroutineContext().ensureActive()
        ShareResult.FAILED
    } catch (_: Exception) {
        ShareResult.FAILED
    }
}
