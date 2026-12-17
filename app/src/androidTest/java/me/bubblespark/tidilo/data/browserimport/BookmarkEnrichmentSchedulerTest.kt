package me.bubblespark.tidilo.data.browserimport

import android.annotation.SuppressLint
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.impl.WorkManagerImpl
import androidx.work.testing.WorkManagerTestInitHelper
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity
import me.bubblespark.tidilo.data.db.BookmarkEntity
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** One fill request at a time, matching the Wi-Fi setting and the earliest waiting row. */
class BookmarkEnrichmentSchedulerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val now = System.currentTimeMillis()
    private lateinit var defaultManager: WorkManager
    private lateinit var manager: WorkManager

    @Before fun setUp() {
        defaultManager = WorkManager.getInstance(context)
        // A test WorkManager runs nothing on its own, so the app's own work is neither seen nor cancelled.
        WorkManagerTestInitHelper.initializeTestWorkManager(context)
        manager = WorkManager.getInstance(context)
    }

    @SuppressLint("RestrictedApi") // Restores the default WorkManager.
    @After fun tearDown() {
        try {
            manager.cancelAllWork().result.get()
            WorkManagerTestInitHelper.closeWorkDatabase()
        } finally {
            WorkManagerImpl.setDelegate(null)
            assertSame(defaultManager, WorkManager.getInstance(context))
        }
    }

    private fun pending() = manager.getWorkInfosForUniqueWork(BookmarkEnrichmentScheduler.NAME).get().filter { !it.state.isFinished }

    private fun schedule(nextRetryAt: Long?, wifiOnly: Boolean = true, finishing: WorkInfo? = null, waitingForNetwork: Boolean = false) =
        BookmarkEnrichmentScheduler.schedule(manager, nextRetryAt, wifiOnly, now, finishing?.id, waitingForNetwork)

    @Test fun nothingWaiting_enqueuesNothing() {
        schedule(nextRetryAt = null)
        assertTrue(pending().isEmpty())
    }

    @Test fun wifiOnly_requiresWifi_andOffAllowsAnyNetwork() {
        schedule(now)
        val wifi = pending().single()
        assertNotNull(wifi.constraints.requiredNetworkRequest)

        schedule(now, wifiOnly = false)
        val any = pending().single()
        assertNotEquals(wifi.id, any.id)
        assertNull(any.constraints.requiredNetworkRequest)
    }

    @Test fun sameSetting_keepsTheRequest() {
        schedule(now)
        val first = pending().single()
        schedule(now)
        assertEquals(first.id, pending().single().id)
    }

    @Test fun earlierRow_replacesADelayedRequest() {
        schedule(now + 60 * 60_000)
        val delayed = pending().single()
        schedule(now + 2 * 60 * 60_000)
        assertEquals(delayed.id, pending().single().id)

        schedule(now)
        val sooner = pending().single()
        assertNotEquals(delayed.id, sooner.id)
        assertTrue(sooner.nextScheduleTimeMillis < delayed.nextScheduleTimeMillis)
    }

    @Test fun finishingWorker_appendsTheNextRequest() {
        schedule(now)
        val running = pending().single()

        schedule(now + 15 * 60_000, finishing = running)

        val next = pending().single { it.id != running.id }
        assertEquals(WorkInfo.State.BLOCKED, next.state)
        assertEquals(running.id, pending().single { it.id == running.id }.id)
    }

    @Test fun onlyFailedRowsLeft_afterAKill_areSummarizedWithoutARun(): Unit = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            // A kill after the last row failed and before the summary was written leaves only failed rows.
            db.bookmarkDao().insertAll(listOf("a", "b").map { BookmarkEntity(it, it, "https://$it.example/", "", createdAt = 1, updatedAt = 1) })
            db.bookmarkEnrichmentDao().insertAll(listOf("a", "b").map {
                BookmarkEnrichmentEntity(it, state = BookmarkEnrichmentEntity.FAILED, attempts = 1)
            })

            BookmarkEnrichmentScheduler.schedule(context, database = db)

            val row = db.importNotificationDao().observeNotifications().first().single()
            assertEquals(2, ImportNotificationMessages.browserDetailsFailedCount(row.message))
            assertTrue(db.bookmarkEnrichmentDao().all().isEmpty())
            assertTrue(pending().isEmpty())
        } finally {
            db.close()
        }
    }

    @Test fun noAllowedNetwork_waitsBeforeTryingAgain() {
        schedule(now)
        val running = pending().single()

        schedule(now, finishing = running, waitingForNetwork = true)

        val next = pending().single { it.id != running.id }
        assertTrue(next.initialDelayMillis >= 60_000)
    }
}
