package me.bubblespark.tidilo.data.keywordmodel

import android.content.Context
import androidx.room.withTransaction
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.TransactionRunner
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.KeywordRunState
import me.bubblespark.tidilo.data.db.KeywordTaggingDao

/** Where the card for existing bookmarks is shown, and from how many bookmarks on it offers a run. */
internal enum class KeywordRunPlace(val offerFrom: Int) { MODEL_SCREEN(1), DISCOVER(5) }

/** The card for existing bookmarks; see `docs/keyword_model.md` §6. [Waiting.reload] and [ModelNeeded.reload]: a new download, not an update. */
sealed interface KeywordRunCard {
    data class Offer(val count: Int) : KeywordRunCard
    data class Running(val done: Int, val total: Int) : KeywordRunCard
    /** A run that waits until the model can be used again. */
    data class Waiting(val left: Int, val total: Int, val reload: Boolean) : KeywordRunCard
    data class Finished(val added: Int, val emptyBefore: Int, val emptyAfter: Int) : KeywordRunCard
    /** Instead of an offer while the model cannot be used. */
    data class ModelNeeded(val count: Int, val reload: Boolean) : KeywordRunCard
    data object NoModel : KeywordRunCard
}

private val OFFER_CLOSED_MILLIS = TimeUnit.DAYS.toMillis(30)
private const val DOUBLE_TAP_MILLIS = 500L

/** Not when the clock was set back to before the time of Close. */
internal fun isKeywordOfferHidden(closedAt: Long, now: Long): Boolean = now - closedAt in 0 until OFFER_CLOSED_MILLIS

/** [model] is null until it was read. */
internal fun keywordRunCard(
    place: KeywordRunPlace,
    canRunModel: Boolean,
    model: KeywordModelState?,
    switchOn: Boolean,
    run: KeywordRunState,
    offerHidden: Boolean,
    introDismissed: Boolean
): KeywordRunCard? {
    if (!canRunModel || model == null) return null
    val onDiscover = place == KeywordRunPlace.DISCOVER
    val offers = run.offer >= place.offerFrom
    if (model == KeywordModelState.NOT_DOWNLOADED) return KeywordRunCard.NoModel.takeIf { onDiscover && offers && !introDismissed }
    if (!switchOn) return null
    val reload = model == KeywordModelState.NOT_LOADABLE
    val shownOffer = offers && !(onDiscover && offerHidden)
    return when {
        run.total > 0 && model.isUsable -> KeywordRunCard.Running(run.done, run.total)
        run.total > 0 -> KeywordRunCard.Waiting(run.total - run.done, run.total, reload)
        shownOffer && model.isUsable -> KeywordRunCard.Offer(run.offer)
        run.result != null -> KeywordRunCard.Finished(run.result.added, run.result.emptyBefore, run.result.emptyAfter)
        shownOffer && onDiscover -> KeywordRunCard.ModelNeeded(run.offer, reload)
        else -> null
    }
}

/** The run over existing bookmarks. Discover and the Keyword model screen show and change the same one. */
internal interface KeywordRuns {
    fun card(place: KeywordRunPlace): Flow<KeywordRunCard?>
    suspend fun start()
    suspend fun stop()
    /** [card] is the one that was tapped, because another may have taken its place. */
    suspend fun close(card: KeywordRunCard)
}

internal class StoredKeywordRuns(
    private val dao: KeywordTaggingDao,
    private val transactionRunner: TransactionRunner,
    private val tagging: KeywordTagging,
    private val canRunModel: () -> Boolean,
    private val model: Flow<KeywordModelState?>,
    private val switch: Flow<Boolean>,
    private val privateVisible: StateFlow<Boolean>,
    private val offerClosedAt: Flow<Long>,
    private val introDismissed: Flow<Boolean>,
    private val closeOffer: (at: Long) -> Unit,
    private val dismissIntro: () -> Unit,
    private val startJob: suspend () -> Unit,
    private val clock: () -> Long = System::currentTimeMillis
) : KeywordRuns {
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun card(place: KeywordRunPlace): Flow<KeywordRunCard?> = flow {
        val canRunModel = canRunModel()
        emitAll(combine(model, switch, privateVisible.flatMapLatest(dao::observeRun), offerClosedAt, introDismissed) { model, on, run, closedAt, dismissed ->
            keywordRunCard(place, canRunModel, model, on, run, isKeywordOfferHidden(closedAt, clock()), dismissed)
        })
    }.distinctUntilChanged().flowOn(Dispatchers.IO)

    override suspend fun start() = change {
        tagging.prepare()
        // Read inside the transaction, so that switching off reaches every bookmark of the run.
        transactionRunner.run { if (tagging.isOn) dao.startRun(privateVisible.value) }
        startJob()
    }

    override suspend fun stop() = change { dao.stopRun() }

    override suspend fun close(card: KeywordRunCard) = change {
        when (card) {
            is KeywordRunCard.Offer, is KeywordRunCard.ModelNeeded -> closeOffer(clock())
            is KeywordRunCard.Finished -> dao.deleteRunResult()
            KeywordRunCard.NoModel -> dismissIntro()
            is KeywordRunCard.Running, is KeywordRunCard.Waiting -> Unit
        }
    }

    private var tappedAt = -DOUBLE_TAP_MILLIS

    /**
     * Goes on when the user leaves the screen right after the tap. A failed write leaves the card as it is. Ignores the
     * second tap of a double tap: Stop appears where Start was, so it would undo the first.
     */
    private suspend fun change(block: suspend () -> Unit) {
        val now = clock()
        if (now - tappedAt in 0 until DOUBLE_TAP_MILLIS) return
        tappedAt = now
        withContext(NonCancellable + Dispatchers.IO) { logged(block) }
    }

    companion object {
        /** Looks for the runtime and opens the model store only when a card is collected, off the main thread. */
        fun create(context: Context): KeywordRuns {
            val database = AppDatabase.getInstance(context)
            return StoredKeywordRuns(
                dao = database.keywordTaggingDao(),
                transactionRunner = object : TransactionRunner {
                    override suspend fun <R> run(block: suspend () -> R): R = database.withTransaction(block)
                },
                tagging = keywordTagging(context),
                canRunModel = { isKeywordModelRuntimeAvailable() },
                model = flow { emitAll(KeywordModelStore.getInstance(context).state) },
                switch = AppConfig.keywordTaggingSwitch,
                privateVisible = AppConfig.isPrivateContentVisible,
                offerClosedAt = AppConfig.keywordOfferClosedAt,
                introDismissed = AppConfig.keywordIntroDismissed,
                closeOffer = AppConfig::closeKeywordOffer,
                dismissIntro = AppConfig::dismissKeywordIntro,
                startJob = { KeywordTaggingJob.startIfWaiting(context) }
            )
        }
    }
}

/**
 * Finishes each run whose last bookmark was read as long as the app lives. Not only the job ends a run: its last bookmark
 * can also go to Trash, be deleted, or be edited. At the start of the app this catches up.
 */
internal suspend fun finishRuns(isOver: Flow<Boolean>, finish: suspend () -> Unit) =
    isOver.collect { if (it) logged(finish) }
