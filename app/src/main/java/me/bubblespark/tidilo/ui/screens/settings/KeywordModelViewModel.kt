package me.bubblespark.tidilo.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import java.math.BigDecimal
import java.math.RoundingMode
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.keywordmodel.KeywordModel
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelFailure
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelJob
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelStatus
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelStore
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace
import me.bubblespark.tidilo.data.keywordmodel.KeywordRuns

/** What the card on top of the Keyword model screen is about. Bytes are what is on the phone of the wanted model. */
internal sealed interface KeywordModelCard {
    /** Download, Update, or Download again: the state of the model decides. */
    data object Offer : KeywordModelCard
    data class Waiting(val unmetered: Boolean, val bytes: Long) : KeywordModelCard
    data class Retrying(val bytes: Long) : KeywordModelCard
    data class Downloading(val bytes: Long) : KeywordModelCard
    data object Checking : KeywordModelCard
    data class Stopped(val bytes: Long) : KeywordModelCard
    data class Failed(val reason: KeywordModelFailure, val bytes: Long) : KeywordModelCard
    /** The download failed its check. The user uses it anyway or deletes it. */
    data class Undecided(val confidence: Double) : KeywordModelCard
}

/** In percent with one decimal, cut and not rounded, so that 89.96% never reads as the limit of 90%. */
internal fun confidenceText(confidence: Double): String =
    BigDecimal.valueOf(confidence).movePointRight(2).setScale(1, RoundingMode.DOWN).toPlainString()

/** Null when there is nothing to do. [dismissed] is the id of a failure that the user has already answered. */
internal fun keywordModelCard(
    status: KeywordModelStatus,
    job: KeywordModelJob,
    wanted: KeywordModel,
    dismissed: String?,
    unfinishedBytes: Long
): KeywordModelCard? = when {
    status.model == KeywordModelState.UP_TO_DATE -> null
    status.undecided != null -> KeywordModelCard.Undecided(status.undecided)
    job is KeywordModelJob.Running -> maxOf(job.bytes, unfinishedBytes).let {
        if (it >= wanted.bytes) KeywordModelCard.Checking else KeywordModelCard.Downloading(it)
    }
    job is KeywordModelJob.Waiting -> KeywordModelCard.Waiting(job.unmetered, unfinishedBytes)
    job is KeywordModelJob.Retrying -> KeywordModelCard.Retrying(unfinishedBytes)
    job is KeywordModelJob.Failed && job.number == wanted.number && job.id != dismissed ->
        KeywordModelCard.Failed(job.reason, unfinishedBytes)
    unfinishedBytes > 0 -> KeywordModelCard.Stopped(unfinishedBytes)
    else -> KeywordModelCard.Offer
}

/** [number] and [bytes] are about the model on the phone, [totalBytes] and [missingBytes] about the wanted one. */
internal data class KeywordModelUiState(
    val model: KeywordModelState,
    val card: KeywordModelCard?,
    val number: Int?,
    val bytes: Long,
    val totalBytes: Long,
    val missingBytes: Long
)

internal class KeywordModelViewModel(
    openStore: () -> KeywordModelStore,
    private val job: Flow<KeywordModelJob>,
    private val startJob: (allowMetered: Boolean) -> Unit,
    private val stopJob: () -> Unit,
    dismissed: Flow<String?>,
    private val dismiss: (id: String) -> Unit,
    private val enableTagging: () -> Unit,
    private val stopTagging: suspend () -> Unit,
    private val startTagging: suspend () -> Unit,
    private val runs: KeywordRuns
) : ViewModel() {
    /** Opened off the main thread, because it looks for its folder. */
    private val store by lazy(openStore)
    /** Deleting an unfinished download changes neither the job nor the status of the store. */
    private val changes = MutableStateFlow(0)

    /** Null until the store was read. */
    val state: StateFlow<KeywordModelUiState?> = flow {
        emitAll(combine(store.status.filterNotNull(), job, dismissed, changes) { _, job, dismissed, _ ->
            // The present one: combine can deliver a dismissal before the status that was published ahead of it.
            val status = checkNotNull(store.status.value)
            val files = store.files()
            KeywordModelUiState(status.model, keywordModelCard(status, job, store.wanted, dismissed, files.unfinishedBytes),
                files.number, files.bytes, store.wanted.bytes, store.wanted.bytes - files.unfinishedBytes)
        })
    }.flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The card for existing bookmarks, or null. */
    val runCard: StateFlow<KeywordRunCard?> = runs.card(KeywordRunPlace.MODEL_SCREEN)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun startRun() { val _ = viewModelScope.launch { runs.start() } }

    fun stopRun() { val _ = viewModelScope.launch { runs.stop() } }

    fun closeRun(card: KeywordRunCard) { val _ = viewModelScope.launch { runs.close(card) } }

    /** The first download turns tagging on. An update leaves the choice of the user. */
    fun download(allowMetered: Boolean) {
        if (state.value?.model == KeywordModelState.NOT_DOWNLOADED) enableTagging()
        startJob(allowMetered)
    }

    fun stop() = stopJob()

    /** A running tagging job would keep the model until it is done with every bookmark. */
    fun useUndecided() = change {
        stopTagging()
        it.useUndecided()
        startTagging()
    }

    /** Also deletes a download that waits for the user's decision. */
    fun deletePartial() = change { it.deleteUnfinished() }

    fun deleteModel() = change {
        stopTagging()
        it.delete()
    }

    /** Goes on when the user leaves the screen right after the tap. */
    private fun change(files: suspend (KeywordModelStore) -> Unit) {
        val _ = viewModelScope.launch {
            withContext(NonCancellable + Dispatchers.IO) {
                val failure = job.first() as? KeywordModelJob.Failed
                files(store)
                // Last, so that the card does not change before the files did.
                if (failure != null) dismiss(failure.id)
                changes.update { it + 1 }
            }
        }
    }
}
