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
    private const val WIFI_TAG = "$NAME:wifi:"
    /** After the worker found no allowed network although its constraints were met. */
    private const val NETWORK_WAIT_MILLIS = 60_000L
    /** A request without delay reports its enqueue time, which may be a little after the caller's clock. */
    private const val KEEP_TOLERANCE_MILLIS = 60_000L
    private val lock = Mutex()

    suspend fun schedule(context: Context, finishingWorkId: UUID? = null, waitingForNetwork: Boolean = false) =
        withContext(Dispatchers.IO) {
            val preferences = RssPreferences.getInstance(context).also { it.initialize() }
            lock.withLock {
                schedule(WorkManager.getInstance(context), AppDatabase.getInstance(context).bookmarkEnrichmentDao().earliestRetryAt(),
                    preferences.state.value.wifiOnly, System.currentTimeMillis(), finishingWorkId, waitingForNetwork)
            }
        }

    /**
     * Keeps a pending request made for the same Wi-Fi setting that runs early enough; otherwise replaces it, which also
     * cancels a running fetch after the setting changed. A finishing worker appends the next request after itself.
     */
    internal fun schedule(manager: WorkManager, nextRetryAt: Long?, wifiOnly: Boolean, now: Long,
        finishingWorkId: UUID? = null, waitingForNetwork: Boolean = false, name: String = NAME) {
        if (nextRetryAt == null) return
        val runAt = maxOf(nextRetryAt, if (waitingForNetwork) now + NETWORK_WAIT_MILLIS else now)
        val current = manager.getWorkInfosForUniqueWork(name).get().firstOrNull { !it.state.isFinished && it.id != finishingWorkId }
        if (current != null && "$WIFI_TAG$wifiOnly" in current.tags &&
            (current.state == WorkInfo.State.RUNNING || current.nextScheduleTimeMillis <= runAt + KEEP_TOLERANCE_MILLIS)) return
        val request = OneTimeWorkRequestBuilder<BookmarkEnrichmentWorker>()
            .setConstraints(RssScheduler.constraints(wifiOnly))
            .addTag("$WIFI_TAG$wifiOnly")
            .setInitialDelay((runAt - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .build()
        val policy = if (current == null && finishingWorkId != null) ExistingWorkPolicy.APPEND_OR_REPLACE else ExistingWorkPolicy.REPLACE
        manager.enqueueUniqueWork(name, policy, request).result.get()
    }
}
