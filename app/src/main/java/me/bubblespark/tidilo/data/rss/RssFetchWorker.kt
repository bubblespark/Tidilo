package me.bubblespark.tidilo.data.rss

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import java.time.Instant
import androidx.work.Data
import androidx.work.workDataOf
import kotlinx.coroutines.CancellationException
import androidx.room.withTransaction
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssNotificationRunEntity
import me.bubblespark.tidilo.data.keywordmodel.KeywordTaggingJob
import me.bubblespark.tidilo.data.losesJobAtStart
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import java.util.UUID
import java.util.concurrent.TimeUnit
import me.bubblespark.tidilo.data.notifications.selectRssNotificationRun

/** Scheduled work only acquires XML/metadata and writes local content or AI-ready tasks. */
class RssFetchWorker(context: Context, parameters: WorkerParameters) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result {
        // Before the run is recorded, so the retry is still the first start of one run.
        if (runAttemptCount < MAX_LOST_JOB_RETRIES && losesJobAtStart(applicationContext, id)) return Result.retry()
        val db = AppDatabase.getInstance(applicationContext)
        val notifications = db.rssNotificationDao()
        val preferences = RssPreferences.getInstance(applicationContext)
        preferences.initialize()
        val run = RssScheduler.withRunStartLock {
            val settings = preferences.state.value
            startRssFetchRun(db, id, inputData, tags, runAttemptCount, settings, Instant.now())
        }
        if (run == null) {
            RssScheduler.reschedule(applicationContext, finishingWorkId = id)
            return Result.success()
        }
        val manualMobileRunId = run.id.takeIf {
            RssScheduler.MANUAL in tags && RssScheduler.MANUAL_MOBILE in tags
        }
        return runRssFetchAttempt(fetch = {
            run.completed || RssRepository.getInstance(applicationContext).fetchAll(run.requestedAt, inputData.getString("feedId"),
                inputData.getString("operationId"), run.id, manualMobileRunId)
        }, finish = {
            // Fetch now reports its result on screen through the request's output, not through a notification.
            // Counted before publishing, which prunes the items of runs requested more than seven days ago.
            val saved = notifications.items(run.id).count { it.outcome == "DIRECT" }.takeIf { RssScheduler.MANUAL in tags }
            notifications.finish(run.id)
            NotificationCoordinator.getInstance(applicationContext).publishCompletedRssRuns()
            RssScheduler.reschedule(applicationContext, finishingWorkId = id)
            saved?.let { workDataOf(MANUAL_SAVED_COUNT to it) } ?: Data.EMPTY
        }).also {
            // Also for a run that is tried again: what it has saved so far need not wait for the rest.
            KeywordTaggingJob.startIfWaiting(applicationContext)
        }
    }
}

/** A bound, should the check ever be wrong on a phone. */
private const val MAX_LOST_JOB_RETRIES = 3

/** Output key of a finished Fetch now request: articles it saved directly. */
internal const val MANUAL_SAVED_COUNT = "savedCount"

/**
 * Called under the scheduler lock. Any request resumes its unfinished logical run. A per-time request of an earlier
 * version starts nothing new, and an automatic request starts a run only while automatic fetching is on and a feed is
 * enabled, so a request left over from an older setting cannot fetch.
 */
internal suspend fun startRssFetchRun(db: AppDatabase, workId: UUID, input: Data, tags: Set<String>,
    attempt: Int, settings: RssSettings, now: Instant = Instant.now()): RssNotificationRunEntity? = db.withTransaction {
    val notifications = db.rssNotificationDao()
    notifications.unfinishedRun(workId.toString())?.let { return@withTransaction it }
    val legacy = input.keyValueMap.containsKey("triggerMinuteOfDay") || "${RssScheduler.LEGACY_DAILY}:triggers" in tags ||
        tags.any { it.startsWith("rss-notifications:") }
    if (legacy) return@withTransaction null
    val automatic = RssScheduler.AUTO in tags
    if (automatic && (!settings.autoFetch || db.rssDao().enabledFeeds().isEmpty())) return@withTransaction null
    val explicitBoundary = input.keyValueMap.containsKey("requestedAt")
    val requestedAt = input.getLong("requestedAt", now.toEpochMilli())
    // Periodic IDs repeat; a later start in the same period reuses the run it already completed. An automatic run
    // older than one interval belongs to an earlier period, even when a start that stopped early raised the attempt.
    val latest = notifications.latestRun(workId.toString())?.takeIf {
        !automatic || now.toEpochMilli() - it.requestedAt < TimeUnit.HOURS.toMillis(settings.fetchInterval.hours.toLong())
    }
    selectRssNotificationRun(null, notifications.runFor(workId.toString(), requestedAt), latest, attempt, explicitBoundary)
        ?: RssNotificationRunEntity(UUID.randomUUID().toString(), workId.toString(), requestedAt,
            showSummary = automatic).also { notifications.putRun(it) }
}

/**
 * Every source of an incomplete run is bounded durably (article attempts, transient XML attempts), so an
 * incomplete run retries. An infrastructure error ends the run; the next scheduled run or Fetch now retries.
 * [finish] closes the run and returns the request's output.
 */
internal suspend fun runRssFetchAttempt(
    fetch: suspend () -> Boolean, finish: suspend () -> Data
): androidx.work.ListenableWorker.Result {
    val complete = try { fetch() }
    catch (_: RssAcquisitionYield) { return androidx.work.ListenableWorker.Result.retry() }
    catch (cancelled: CancellationException) { throw cancelled }
    catch (_: RssWifiUnavailable) { return androidx.work.ListenableWorker.Result.retry() }
    catch (_: java.io.IOException) { true }
    if (!complete) return androidx.work.ListenableWorker.Result.retry()
    return androidx.work.ListenableWorker.Result.success(finish())
}
