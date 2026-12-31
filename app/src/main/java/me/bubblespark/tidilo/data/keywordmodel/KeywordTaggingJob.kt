package me.bubblespark.tidilo.data.keywordmodel

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.ZoneId
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.TransactionRunner
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.KeywordTaggingEntity
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.discover.discoverDay
import me.bubblespark.tidilo.data.discover.discoverDayStart
import me.bubblespark.tidilo.data.hasLostJob

/** Whether the keyword model tags new pages, for code that writes bookmarks. */
internal interface KeywordTagging {
    /** Call it before the transaction that reads [isOn]. It waits for nobody, so it cannot hold up a save. */
    suspend fun prepare()

    /** The present value. Read it inside the write transaction, so that switching off reaches every bookmark. */
    val isOn: Boolean

    object Off : KeywordTagging {
        override suspend fun prepare() = Unit
        override val isOn = false
    }
}

internal fun keywordTagging(context: Context): KeywordTagging = object : KeywordTagging {
    private val store by lazy { KeywordModelStore.getInstance(context) }
    override suspend fun prepare() = withContext(Dispatchers.IO) { store.ensureState() }
    override val isOn get() = store.isTaggingOn()
}

/** The one job that tags the waiting bookmarks. They are in the database, so a start only wakes it up. */
internal object KeywordTaggingJob {
    private const val NAME = "keyword-tagging"
    private const val SAVE_DELAY_MILLIS = 60_000L
    private val lock = Mutex()

    /** After a share or a manual save. Later saves join the request and do not postpone it. */
    suspend fun startSoon(context: Context) = start(context, SAVE_DELAY_MILLIS)

    /** Does nothing while tagging is off or no bookmark is ready. */
    suspend fun startIfWaiting(context: Context) = onIo {
        val tagging = keywordTagging(context)
        tagging.prepare()
        if (tagging.isOn && AppDatabase.getInstance(context).keywordTaggingDao().nextWaiting() != null) start(context, 0)
    }

    suspend fun stop(context: Context) = onIo {
        val _ = WorkManager.getInstance(context).cancelUniqueWork(NAME).result.get()
    }

    private suspend fun start(context: Context, delayMillis: Long) = onIo {
        val store = KeywordModelStore.getInstance(context)
        store.ensureState()
        // After a pause, [followKeywordTagging] starts the job.
        if (store.state.value?.isUsable != true) return@onIo
        lock.withLock {
            val manager = WorkManager.getInstance(context)
            val policy = policy(manager.getWorkInfosForUniqueWork(NAME).get(), System.currentTimeMillis() + delayMillis) ?: return@withLock
            val request = OneTimeWorkRequestBuilder<KeywordTaggingWorker>().setInitialDelay(delayMillis, TimeUnit.MILLISECONDS).build()
            val _ = manager.enqueueUniqueWork(NAME, policy, request).result.get()
        }
    }

    /**
     * How to enqueue a request for [runAt]; null when one of [works] does it. A running one may have passed its last look
     * at the database, so one more is appended behind it.
     */
    internal fun policy(works: List<WorkInfo>, runAt: Long): ExistingWorkPolicy? = when {
        works.any { it.state == WorkInfo.State.BLOCKED || it.state == WorkInfo.State.ENQUEUED && it.nextScheduleTimeMillis <= runAt } -> null
        works.any { it.state == WorkInfo.State.RUNNING } -> ExistingWorkPolicy.APPEND_OR_REPLACE
        else -> ExistingWorkPolicy.REPLACE
    }

    private suspend fun onIo(block: suspend () -> Unit) = withContext(Dispatchers.IO) { logged(block) }
}

/** No caller may fail because tagging could not be started, stopped, or finished. The next start does it. */
internal suspend fun logged(block: suspend () -> Unit) {
    try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (error: Exception) {
        val _ = runCatching { Log.w("KeywordTagging", "Could not start, stop, or finish", error) }
    }
}

internal class KeywordTaggingWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    /** Never a failure, because that would also fail the request behind this one. Android starts a stopped job again by itself. */
    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        try {
            val context = applicationContext
            val store = KeywordModelStore.getInstance(context)
            val run = KeywordTaggingRun(AppDatabase.getInstance(context), keywordTagging(context),
                markDiscoverStale = { DiscoverRepository.getInstance(context).markStale() }, hasLostJob = { hasLostJob(context, id) })
            // Appended behind this run, so its job starts in a process that is no longer new and is not lost again.
            if (store.lock.withLock { run.tagWaiting(store::openTagger) }) KeywordTaggingJob.startIfWaiting(context)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            Log.w("KeywordTagging", "The run ended early; the rest keeps waiting", error)
        }
        Result.success()
    }
}

/** One run over the waiting bookmarks; see `docs/keyword_model.md` §6. */
internal class KeywordTaggingRun(
    private val database: AppDatabase,
    private val tagging: KeywordTagging,
    private val markDiscoverStale: suspend () -> Unit,
    private val transactionRunner: TransactionRunner = object : TransactionRunner {
        override suspend fun <R> run(block: suspend () -> R): R = database.withTransaction(block)
    },
    private val clock: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    private val hasLostJob: () -> Boolean = { false }
) {
    private val states = database.keywordTaggingDao()
    private val bookmarks = database.bookmarkDao()
    private var changedDiscover = false

    /**
     * Loads the model with [open] only when a bookmark is ready. [open] gives null while no model can be used.
     * Returns whether it left waiting bookmarks to another run because this one lost its job.
     */
    suspend fun tagWaiting(open: () -> KeywordTagger?): Boolean {
        tagging.prepare()
        if (!tagging.isOn || states.nextWaiting() == null) return false
        try {
            return open()?.use { tagger -> tagUntilJobIsLost(tagger) } == true
        } finally {
            if (changedDiscover) withContext(NonCancellable) { markDiscoverStale() }
        }
    }

    private suspend fun tagUntilJobIsLost(tagger: KeywordTagger): Boolean {
        var next = states.nextWaiting()
        while (tagging.isOn && next != null) {
            tag(next, tagger)
            next = states.nextWaiting()
            if (next != null && hasLostJob()) return true
        }
        return false
    }

    private suspend fun tag(waiting: KeywordTaggingEntity, tagger: KeywordTagger) {
        val id = waiting.bookmarkId
        if (waiting.attempts >= MAX_ATTEMPTS) return save(id, emptyList())
        try {
            // Before anything reads the page, because that can fail or end the app every time.
            states.countAttempt(id)
            val names = try {
                read(id, tagger) ?: return states.takeBackAttempt(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                val _ = runCatching { Log.w("KeywordTagging", "The model could not read a bookmark", error) }
                return
            }
            save(id, names)
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { states.takeBackAttempt(id) }
            throw cancelled
        }
    }

    /** Null when the bookmark was deleted or moved to Trash in the meantime. */
    private suspend fun read(id: String, tagger: KeywordTagger): List<ModelName>? {
        val bookmark = bookmarks.getBookmarkById(id) ?: return null
        val title = titleForKeywords(bookmark.title, states.siteName(id) ?: return null, states.otherTitles(id))
        return tagger.model.names(title + "\n" + bookmark.description, tagger.marks(title, bookmark.description))
    }

    private suspend fun save(id: String, names: List<ModelName>) {
        val added = transactionRunner.run {
            if (tagging.isOn) EntityCandidateStore(database, modelOn = true).saveModelNames(id, names) else null
        }.orEmpty()
        if (changedDiscover) return
        // A page of today would change today's picks after every save.
        val today = discoverDayStart(discoverDay(clock(), zone()), zone())
        changedDiscover = added.any { (bookmarks.getBookmarkById(it.bookmarkId)?.createdAt ?: today) < today }
    }

    private companion object {
        const val MAX_ATTEMPTS = 2
    }
}

private enum class TaggingPhase { OFF, PAUSED, READY }

/**
 * Follows the [switch] and the [state] of the model as long as the app lives. [stop] also runs when tagging is off at the
 * start, because the app can end between the switch and [stop]. [start] runs when tagging becomes possible again.
 */
internal suspend fun followKeywordTagging(state: Flow<KeywordModelState?>, switch: Flow<Boolean>, stop: suspend () -> Unit, start: suspend () -> Unit) {
    var isFirst = true
    combine(state.filterNotNull(), switch) { model, on ->
        when {
            !on || model == KeywordModelState.NOT_DOWNLOADED -> TaggingPhase.OFF
            model.isUsable -> TaggingPhase.READY
            else -> TaggingPhase.PAUSED
        }
    }.distinctUntilChanged().collect { phase ->
        logged { if (phase == TaggingPhase.OFF) stop() else if (phase == TaggingPhase.READY && !isFirst) start() }
        isFirst = false
    }
}
