package me.bubblespark.tidilo.data.browserimport

import android.content.Context
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.RssScheduler

/**
 * Keeps one unique fill request while added browser bookmarks wait for their page details. Called after an add, at
 * start, when the RSS settings change, and by the worker as it ends.
 */
internal object BookmarkEnrichmentScheduler {
    const val NAME = "browser-bookmark-details"
    internal const val WIFI_TAG = "$NAME:wifi:"
    /** After the worker found no allowed network although its constraints were met. */
    private const val NETWORK_WAIT_MILLIS = 60_000L
    /** A request without delay reports its enqueue time, which may be a little after the caller's clock. */
    private const val KEEP_TOLERANCE_MILLIS = 60_000L
    private val lock = Mutex()

    /** Also writes the failure summary when nothing waits any more, which needs no run and no network. */
    suspend fun schedule(context: Context, finishingWorkId: UUID? = null, waitingForNetwork: Boolean = false,
        database: AppDatabase = AppDatabase.getInstance(context)) =
        withContext(Dispatchers.IO) {
            val preferences = RssPreferences.getInstance(context).also { it.initialize() }
            finishBrowserBookmarkDetails(database, System.currentTimeMillis())
            lock.withLock {
                schedule(WorkManager.getInstance(context), database.bookmarkEnrichmentDao().earliestRetryAt(),
                    preferences.state.value.wifiOnly, System.currentTimeMillis(), finishingWorkId, waitingForNetwork)
            }
        }

    /**
     * Keeps a request made for the same Wi-Fi setting that has not started and runs early enough; otherwise replaces
     * it, which also cancels a running fetch after the setting changed. A run already going for the same setting may
     * have passed its last look at the queue, so the next request is appended after it, as a finishing worker does.
     */
    internal fun schedule(manager: WorkManager, nextRetryAt: Long?, wifiOnly: Boolean, now: Long,
        finishingWorkId: UUID? = null, waitingForNetwork: Boolean = false, name: String = NAME) {
        if (nextRetryAt == null) return
        val runAt = maxOf(nextRetryAt, if (waitingForNetwork) now + NETWORK_WAIT_MILLIS else now)
        val others = manager.getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished && it.id != finishingWorkId }
        val policy = policy(others, wifiOnly, runAt, now, finishing = finishingWorkId != null) ?: return
        val request = OneTimeWorkRequestBuilder<BookmarkEnrichmentWorker>()
            .setConstraints(RssScheduler.constraints(wifiOnly))
            .addTag("$WIFI_TAG$wifiOnly")
            .setInitialDelay((runAt - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        manager.enqueueUniqueWork(name, policy, request).result.get()
    }

    /** How to enqueue the next request given the unfinished [others] of the work; null keeps them. */
    internal fun policy(others: List<WorkInfo>, wifiOnly: Boolean, runAt: Long, now: Long, finishing: Boolean): ExistingWorkPolicy? {
        val sameSetting = others.isNotEmpty() && others.all { "$WIFI_TAG$wifiOnly" in it.tags }
        if (sameSetting && others.any { soonEnough(it, runAt, now) }) return null
        val append = if (others.isEmpty()) finishing else sameSetting && others.all { it.state == WorkInfo.State.RUNNING }
        return if (append) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
    }

    /** Whether [work] has not started and will start by [runAt]; a request appended after a run starts with its delay. */
    private fun soonEnough(work: WorkInfo, runAt: Long, now: Long) = when (work.state) {
        WorkInfo.State.ENQUEUED -> work.nextScheduleTimeMillis <= runAt + KEEP_TOLERANCE_MILLIS
        WorkInfo.State.BLOCKED -> work.initialDelayMillis <= (runAt - now).coerceAtLeast(0) + KEEP_TOLERANCE_MILLIS
        else -> false
    }
}
