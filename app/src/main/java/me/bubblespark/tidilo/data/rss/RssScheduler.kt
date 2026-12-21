package me.bubblespark.tidilo.data.rss

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import kotlinx.coroutines.CancellationException
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkInfo
import androidx.work.workDataOf
import java.util.concurrent.TimeUnit
import java.util.UUID
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssNotificationDao

internal object RssScheduler {
    /** The one periodic request of automatic fetching; its period is the chosen interval. */
    const val AUTO = "rss-auto-fetch"
    /** Per-time requests of versions with trigger times; each is retired once no unfinished run depends on it. */
    const val LEGACY_DAILY = "rss-daily-fetch"
    const val MANUAL = "rss-manual-fetch"
    const val MANUAL_MOBILE = "$MANUAL:mobile"
    private const val MANUAL_REQUESTED_AT = "$MANUAL:requested-at:"
    private val HOUR_MILLIS = TimeUnit.HOURS.toMillis(1)
    private val lock = Mutex()

    fun constraints(wifiOnly: Boolean): Constraints = Constraints.Builder().apply {
        if (wifiOnly) setRequiredNetworkRequest(NetworkRequest.Builder()
            .addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED).build(), NetworkType.CONNECTED)
        else setRequiredNetworkType(NetworkType.CONNECTED)
    }.build()

    suspend fun reschedule(context: Context, realignClock: Boolean = false, finishingWorkId: UUID? = null) = withContext(Dispatchers.IO) {
        lock.withLock {
            val preferences = RssPreferences.getInstance(context)
            preferences.initialize()
            val manager = WorkManager.getInstance(context)
            val db = AppDatabase.getInstance(context)
            val notifications = db.rssNotificationDao()
            val settings = preferences.state.value
            val now = System.currentTimeMillis()
            retireLegacyDaily(manager, notifications, finishingWorkId)
            if (db.rssDao().enabledFeeds().isEmpty()) {
                scheduleAuto(manager, settings.copy(fetchInterval = RssFetchInterval.OFF), now, realignClock, AUTO,
                    notifications, finishingWorkId)
                retireManual(manager, finishingWorkId)
                return@withLock
            }
            val manual = manager.getWorkInfosForUniqueWork(MANUAL).get().firstOrNull { !it.state.isFinished }
            if (manual != null && manual.id != finishingWorkId) {
                val requestedAt = manual.tags.firstNotNullOfOrNull { tag ->
                    tag.takeIf { it.startsWith(MANUAL_REQUESTED_AT) }
                        ?.removePrefix(MANUAL_REQUESTED_AT)?.toLongOrNull()
                } ?: preferences.legacyManualRequestedAt()
                manager.updateWork(manualRequest(requestedAt, settings.wifiOnly,
                    MANUAL_MOBILE in manual.tags, manual.id)).get()
            }
            scheduleAuto(manager, settings, now, realignClock, AUTO, notifications, finishingWorkId)
        }
    }

    /** Cancels waiting Fetch now work once no feed is enabled; the request that is finishing keeps its result. */
    internal fun retireManual(manager: WorkManager, finishingWorkId: UUID?, name: String = MANUAL) {
        if (manager.getWorkInfosForUniqueWork(name).get().any { !it.state.isFinished && it.id != finishingWorkId }) {
            manager.cancelUniqueWork(name).result.get()
        }
    }

    /** Cancels per-time requests of earlier versions, except one still running or owning an unfinished run. */
    internal suspend fun retireLegacyDaily(manager: WorkManager, notifications: RssNotificationDao?,
        finishingWorkId: UUID?, name: String = LEGACY_DAILY) {
        val works = (manager.getWorkInfosByTag("$name:triggers").get() + manager.getWorkInfosForUniqueWork(name).get())
            .filter { !it.state.isFinished }.distinctBy { it.id }
        for (work in works) {
            if (work.id != finishingWorkId && (work.state == WorkInfo.State.RUNNING ||
                    notifications?.unfinishedRun(work.id.toString()) != null)) continue
            manager.cancelWorkById(work.id).result.get()
        }
    }

    /**
     * Keeps the automatic request in step with [settings]. WorkManager keeps the time the last period ended, so only
     * an interval change or a clock moved back sets the next run explicitly; reconciling with unchanged settings, or a
     * Wi-Fi-only change, leaves the next run where it is. The request's anchor tag records when the interval was chosen
     * or the last automatic fetch ended (the finishing worker moves it), so successive interval changes count from it.
     * A request that is running or owns an unfinished run is never cancelled or moved; the worker reconciles again
     * when it finishes.
     */
    internal suspend fun scheduleAuto(manager: WorkManager, settings: RssSettings, now: Long, realignClock: Boolean,
        name: String = AUTO, notifications: RssNotificationDao? = null, finishingWorkId: UUID? = null) {
        val current = manager.getWorkInfosForUniqueWork(name).get().firstOrNull { !it.state.isFinished }
        val busy = current != null && current.id != finishingWorkId && (current.state == WorkInfo.State.RUNNING ||
            notifications?.unfinishedRun(current.id.toString()) != null)
        if (!settings.autoFetch) {
            if (current != null && !busy) manager.cancelUniqueWork(name).result.get()
            return
        }
        val hours = settings.fetchInterval.hours
        val wifiTag = "$name:wifi:${settings.wifiOnly}"
        val anchorPrefix = "$name:anchor:"
        fun request(id: UUID?, anchor: Long, next: Long?) = PeriodicWorkRequestBuilder<RssFetchWorker>(hours.toLong(), TimeUnit.HOURS)
            .setConstraints(constraints(settings.wifiOnly)).addTag(name).addTag(wifiTag).addTag("$anchorPrefix$anchor")
            .apply { id?.let { setId(it) }; next?.let { setNextScheduleTimeOverride(it) } }.build()
        if (current == null) {
            manager.enqueueUniquePeriodicWork(name, ExistingPeriodicWorkPolicy.UPDATE,
                request(null, now, now + hours * HOUR_MILLIS)).result.get()
            return
        }
        val oldHours = current.periodicityInfo?.let { (it.repeatIntervalMillis / HOUR_MILLIS).toInt() } ?: hours
        val oldAnchor = current.tags.firstOrNull { it.startsWith(anchorPrefix) }?.removePrefix(anchorPrefix)?.toLongOrNull()
        // A finishing worker ends the period, which becomes the anchor of the next interval.
        val anchor = if (current.id == finishingWorkId) now else oldAnchor ?: (current.nextScheduleTimeMillis - oldHours * HOUR_MILLIS)
        val idle = !busy && current.state == WorkInfo.State.ENQUEUED
        val next = when {
            !idle -> null
            oldHours != hours -> rssNextAfterIntervalChange(now, anchor, hours)
            realignClock -> rssNextAfterClockChange(now, current.nextScheduleTimeMillis, hours)
            else -> null
        }
        if (oldHours == hours && wifiTag in current.tags && anchor == oldAnchor && next == null) return
        manager.updateWork(request(current.id, anchor, next)).get()
    }

    internal suspend fun <T> withRunStartLock(block: suspend () -> T): T = lock.withLock { block() }

    fun initialWorkPolicy(mobileAllowed: Boolean): ExistingWorkPolicy =
        if (mobileAllowed) ExistingWorkPolicy.REPLACE else ExistingWorkPolicy.KEEP

    suspend fun fetchInitial(context: Context, feedId: String, operationId: String, mobileAllowed: Boolean) = withContext(Dispatchers.IO) {
        val preferences = RssPreferences.getInstance(context)
        preferences.initialize()
        WorkManager.getInstance(context).enqueueUniqueWork("rss-initial-$feedId-$operationId", initialWorkPolicy(mobileAllowed),
            OneTimeWorkRequestBuilder<RssFetchWorker>()
                .setInputData(workDataOf("requestedAt" to System.currentTimeMillis(), "feedId" to feedId, "operationId" to operationId))
                .setConstraints(constraints(!mobileAllowed && preferences.state.value.wifiOnly)).build()).result.get()
    }

    /** Books Fetch now unless one is waiting or running; returns the id of the request that will run. */
    suspend fun fetchNow(context: Context, mobileAllowed: Boolean = false): UUID = withContext(Dispatchers.IO) {
        val preferences = RssPreferences.getInstance(context)
        preferences.initialize()
        lock.withLock {
            val manager = WorkManager.getInstance(context)
            manager.getWorkInfosForUniqueWork(MANUAL).get().firstOrNull { !it.state.isFinished }?.let { return@withLock it.id }
            val requestedAt = System.currentTimeMillis()
            val request = manualRequest(requestedAt, preferences.state.value.wifiOnly, mobileAllowed)
            manager.enqueueUniqueWork(MANUAL, ExistingWorkPolicy.KEEP, request).result.get()
            request.id
        }
    }

    private fun manualRequest(requestedAt: Long, wifiOnly: Boolean, mobileAllowed: Boolean, id: UUID? = null) =
        OneTimeWorkRequestBuilder<RssFetchWorker>().apply {
            id?.let { setId(it) }
            addTag(MANUAL)
            addTag("$MANUAL_REQUESTED_AT$requestedAt")
            if (mobileAllowed) addTag(MANUAL_MOBILE)
            setInputData(workDataOf("requestedAt" to requestedAt))
            setConstraints(constraints(wifiOnly && !mobileAllowed))
        }.build()
}

internal fun isClockChangeAction(action: String?): Boolean =
    action == Intent.ACTION_TIME_CHANGED || action == Intent.ACTION_TIMEZONE_CHANGED

/** Manifest receiver corrects wall-clock schedules; it does not fetch or perform inference. */
class RssScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (!isClockChangeAction(intent?.action)) return
        val pending: PendingResult? = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                for (reconcile in listOf<suspend () -> Unit>(
                    { RssScheduler.reschedule(context, realignClock = true) },
                    { me.bubblespark.tidilo.data.maintenance.LibraryMaintenanceScheduler.reschedule(context, realignClock = true) }
                )) {
                    try { reconcile() }
                    catch (cancelled: CancellationException) { throw cancelled }
                    catch (error: Exception) { Log.w("RssScheduleReceiver", "Schedule reconciliation failed", error) }
                }
            } finally { pending?.finish() }
        }
    }
}
