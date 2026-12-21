package me.bubblespark.tidilo.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.workDataOf
import java.util.UUID
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.db.RssNotificationRunEntity
import me.bubblespark.tidilo.data.rss.RssFetchInterval
import me.bubblespark.tidilo.data.rss.RssFetchWorker
import me.bubblespark.tidilo.data.rss.RssScheduler
import me.bubblespark.tidilo.data.rss.RssSettings
import me.bubblespark.tidilo.data.rss.startRssFetchRun
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Real WorkManager with a unique request name per test, as the app's own requests use other names. */
class RssAutoFetchSchedulingTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val manager get() = WorkManager.getInstance(context)
    private val hour = TimeUnit.HOURS.toMillis(1)
    private fun every(interval: RssFetchInterval, wifiOnly: Boolean = true) = RssSettings(interval, wifiOnly)
    private fun active(name: String) = manager.getWorkInfosForUniqueWork(name).get().filter { !it.state.isFinished }
    private fun near(expected: Long, actual: Long) =
        assertTrue("expected about $expected, was $actual", abs(expected - actual) < TimeUnit.MINUTES.toMillis(1))

    private fun withFamily(block: suspend (String) -> Unit) = runBlocking {
        val name = "rss-test-auto-${UUID.randomUUID()}"
        try { block(name) } finally { manager.cancelUniqueWork(name).result.get(); manager.cancelAllWorkByTag(name).result.get() }
    }

    @Test fun choosingAnIntervalSchedulesOneRequestOneIntervalAhead() = withFamily { name ->
        val now = System.currentTimeMillis()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_6), now, false, name)
        val work = active(name).single()
        assertEquals(WorkInfo.State.ENQUEUED, work.state)
        assertEquals(6 * hour, requireNotNull(work.periodicityInfo).repeatIntervalMillis)
        near(now + 6 * hour, work.nextScheduleTimeMillis)
    }

    @Test fun changingIntervalMovesNextRunFromTheAnchor() = withFamily { name ->
        val now = System.currentTimeMillis()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_6), now, false, name)
        val id = active(name).single().id
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOUR_1), now, false, name)
        val work = active(name).single()
        assertEquals(id, work.id)
        assertEquals(hour, requireNotNull(work.periodicityInfo).repeatIntervalMillis)
        near(now + hour, work.nextScheduleTimeMillis)
    }

    @Test fun wifiChangeKeepsTheNextRun() = withFamily { name ->
        val now = System.currentTimeMillis()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_3), now, false, name)
        val before = active(name).single()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_3, wifiOnly = false), now + hour, false, name)
        val after = active(name).single()
        assertEquals(before.id, after.id)
        assertEquals(before.nextScheduleTimeMillis, after.nextScheduleTimeMillis)
        assertTrue("$name:wifi:false" in after.tags)
    }

    @Test fun reconcilingAgainKeepsTheNextRun() = withFamily { name ->
        val now = System.currentTimeMillis()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_12), now, false, name)
        val before = active(name).single()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_12), now + 2 * hour, false, name)
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_12), now + 3 * hour, false, name, finishingWorkId = before.id)
        val after = active(name).single()
        assertEquals(before.id, after.id)
        assertEquals(before.nextScheduleTimeMillis, after.nextScheduleTimeMillis)
    }

    @Test fun clockMovedBackIsClampedToOneInterval() = withFamily { name ->
        // Every time stays in the device's future, so no request becomes due and starts the worker.
        val now = System.currentTimeMillis() + 10 * hour
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOUR_1), now, false, name)
        val id = active(name).single().id
        // The wall clock moved back five hours: the next run is now six hours away.
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOUR_1), now - 5 * hour, true, name)
        near(now - 4 * hour, active(name).single().nextScheduleTimeMillis)
        assertEquals(id, active(name).single().id)
    }

    @Test fun changingIntervalTwiceKeepsTheAnchor() = withFamily { name ->
        val anchor = System.currentTimeMillis()
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_24), anchor, false, name)
        // 23 hours later 1 hour is overdue, so the next run moves to now; going back to 24 hours restores anchor + 24 h.
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOUR_1), anchor + 23 * hour, false, name)
        near(anchor + 23 * hour, active(name).single().nextScheduleTimeMillis)
        RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_24), anchor + 23 * hour, false, name)
        near(anchor + 24 * hour, active(name).single().nextScheduleTimeMillis)
    }

    @Test fun finishingFetchNowIsNotCancelledWhenNoFeedRemains() = withFamily { name ->
        val manual = "$name-manual"
        fun request() = androidx.work.OneTimeWorkRequestBuilder<RssFetchWorker>().setInitialDelay(1, TimeUnit.DAYS).build()
        val finishing = request()
        manager.enqueueUniqueWork(manual, androidx.work.ExistingWorkPolicy.KEEP, finishing).result.get()
        RssScheduler.retireManual(manager, finishing.id, manual)
        assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoById(finishing.id).get()!!.state)
        RssScheduler.retireManual(manager, null, manual)
        assertTrue(manager.getWorkInfoById(finishing.id).get()!!.state.isFinished)
    }

    @Test fun offCancelsIdleButDefersAnUnfinishedRun() = withFamily { name ->
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val now = System.currentTimeMillis()
            RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_6), now, false, name)
            val id = active(name).single().id
            db.rssNotificationDao().putRun(RssNotificationRunEntity("run", id.toString(), now, showSummary = true))
            RssScheduler.scheduleAuto(manager, RssSettings(), now, false, name, db.rssNotificationDao())
            assertEquals("An unfinished run keeps its request", id, active(name).single().id)
            RssScheduler.scheduleAuto(manager, RssSettings(), now, false, name, db.rssNotificationDao(), finishingWorkId = id)
            assertTrue(active(name).isEmpty())
            RssScheduler.scheduleAuto(manager, every(RssFetchInterval.HOURS_6), now, false, name)
            RssScheduler.scheduleAuto(manager, RssSettings(), now, false, name, db.rssNotificationDao())
            assertTrue("An idle request is cancelled at once", active(name).isEmpty())
        } finally { db.close() }
    }

    @Test fun legacyTriggerRequestOnlyResumesItsUnfinishedRun() = withFamily { name ->
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.rssDao().putFeed(RssFeedEntity("feed", "https://fixture.invalid/feed", "Feed"))
            val legacy = "$name-legacy"
            val input = workDataOf("triggerMinuteOfDay" to 480, "requestedAt" to 1L)
            fun legacyRequest() = PeriodicWorkRequestBuilder<RssFetchWorker>(24, TimeUnit.HOURS).setInitialDelay(1, TimeUnit.DAYS)
                .setInputData(input).addTag("$legacy:triggers").addTag("$legacy:minute:480").build()
            val withRun = legacyRequest()
            val idle = legacyRequest()
            manager.enqueueUniquePeriodicWork("$legacy-480", ExistingPeriodicWorkPolicy.KEEP, withRun).result.get()
            manager.enqueueUniquePeriodicWork("$legacy-481", ExistingPeriodicWorkPolicy.KEEP, idle).result.get()
            val unfinished = RssNotificationRunEntity("legacy-run", withRun.id.toString(), 1, showSummary = true)
            db.rssNotificationDao().putRun(unfinished)
            val tags = setOf("$legacy:triggers", "$legacy:minute:480")
            val settings = every(RssFetchInterval.HOURS_6)
            assertEquals(unfinished, RssScheduler.withRunStartLock { startRssFetchRun(db, withRun.id, input, tags, 0, settings) })
            assertNull(RssScheduler.withRunStartLock { startRssFetchRun(db, idle.id, input, tags, 0, settings) })
            RssScheduler.retireLegacyDaily(manager, db.rssNotificationDao(), null, legacy)
            assertTrue(manager.getWorkInfoById(idle.id).get()!!.state.isFinished)
            assertEquals(WorkInfo.State.ENQUEUED, manager.getWorkInfoById(withRun.id).get()!!.state)
            RssScheduler.retireLegacyDaily(manager, db.rssNotificationDao(), withRun.id, legacy)
            assertTrue(manager.getWorkInfoById(withRun.id).get()!!.state.isFinished)
        } finally { manager.cancelAllWorkByTag("$name-legacy:triggers").result.get(); db.close() }
    }

    @Test fun staleAutomaticRequestStartsNoRun() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val id = UUID.randomUUID()
            val tags = setOf(RssScheduler.AUTO)
            suspend fun start(settings: RssSettings, attempt: Int, now: Long = 500) = RssScheduler.withRunStartLock {
                startRssFetchRun(db, id, Data.EMPTY, tags, attempt, settings, java.time.Instant.ofEpochMilli(now))
            }
            assertNull("No enabled feed", start(every(RssFetchInterval.HOURS_6), 0))
            db.rssDao().putFeed(RssFeedEntity("feed", "https://fixture.invalid/feed", "Feed"))
            assertNull("Automatic fetching is off", start(RssSettings(), 0))
            val run = requireNotNull(start(every(RssFetchInterval.HOURS_6), 0))
            assertTrue(run.showSummary)
            assertEquals(500L, run.requestedAt)
            assertEquals("An unfinished run resumes", run.id, start(every(RssFetchInterval.HOURS_6), 1, now = 900)!!.id)
            db.rssNotificationDao().finish(run.id)
            assertEquals("A later start in the same period reuses the completed run", run.id,
                start(every(RssFetchInterval.HOURS_6), 1, now = 900)!!.id)
            val next = requireNotNull(start(every(RssFetchInterval.HOURS_6), 0, now = 6 * hour))
            assertTrue("A new period starts a new run", next.id != run.id)
            assertEquals(6 * hour, next.requestedAt)
            db.rssNotificationDao().finish(next.id)
            // An attempt of the period after that, counted by an earlier start that stopped before creating its run.
            val stopped = requireNotNull(start(every(RssFetchInterval.HOURS_6), 1, now = 12 * hour + 1))
            assertTrue("The previous period's finished run is not reused", stopped.id != next.id)
            assertEquals(12 * hour + 1, stopped.requestedAt)
        } finally { db.close() }
    }
}
