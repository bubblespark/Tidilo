package me.bubblespark.tidilo.data

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import me.bubblespark.tidilo.data.notifications.NotificationCategory
import org.junit.Assert.*
import org.junit.Test
import androidx.room.withTransaction
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssNotificationRunEntity
import me.bubblespark.tidilo.data.db.RssNotificationItemEntity
import java.util.UUID

class NotificationSystemTest {
    @Test fun hundredArticleErrorsProduceOneImportErrorAndOneSummaryWithoutReplay() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // A fresh emulator has not granted it; granting does not restart the app process.
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val coordinator = NotificationCoordinator.getInstance(context)
        val db = AppDatabase.getInstance(context)
        val dao = db.rssNotificationDao()
        val runId = "test-${UUID.randomUUID()}"
        try {
            db.withTransaction {
                dao.putRun(RssNotificationRunEntity(runId, runId, System.currentTimeMillis(), true))
                for (index in 1..100) dao.putItem(RssNotificationItemEntity(runId, "$index", "IMPORT_ERROR", "HTTP 404"))
                dao.finish(runId)
            }
            coordinator.publishCompletedRssRuns()
            // The system posts notify() calls asynchronously: wait until both notices are active.
            val notices = withTimeoutOrNull(5_000) {
                var active = manager.activeNotifications.filter { it.tag == runId }
                while (active.size < 2) { delay(50); active = manager.activeNotifications.filter { it.tag == runId } }
                active
            } ?: manager.activeNotifications.filter { it.tag == runId }
            assertEquals(2, notices.size)
            val summary = notices.single { it.notification.channelId == NotificationCategory.RSS_UPDATES.channelId }
            val summaryText = summary.notification.extras.getCharSequence("android.text").toString()
            assertFalse(summaryText.contains("Pending AI"))
            assertTrue(summaryText.contains("Saved directly: 0 items."))
            val errors = notices.single { it.notification.channelId == NotificationCategory.IMPORT_ERROR.channelId }
            assertTrue(errors.notification.extras.getCharSequence("android.text").toString().contains("100 RSS articles"))
            assertTrue(notices.none { it.notification.channelId == NotificationCategory.RSS_ERROR.channelId })
            val times = notices.associate { it.id to it.postTime }
            coordinator.publishCompletedRssRuns()
            assertEquals(times, manager.activeNotifications.filter { it.tag == runId }.associate { it.id to it.postTime })
        } finally {
            for (category in NotificationCategory.entries) manager.cancel(runId, category.id)
            withContext(NonCancellable + Dispatchers.IO) {
                // Remove only this test's isolated bookkeeping records.
                val sql = db.openHelper.writableDatabase
                sql.execSQL("DELETE FROM rss_notification_items WHERE runId = ?", arrayOf(runId))
                sql.execSQL("DELETE FROM rss_notification_runs WHERE id = ?", arrayOf(runId))
            }
        }
    }

    @Test fun obsoleteAiWaitingChannelIsRemoved() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val coordinator = NotificationCoordinator.getInstance(context)
        val manager = context.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(android.app.NotificationChannel("ready_ai_analysis", "Legacy AI waiting", NotificationManager.IMPORTANCE_DEFAULT))
        coordinator.createChannels()
        assertNull(manager.getNotificationChannel("ready_ai_analysis"))
        assertEquals(listOf("Import Errors", "RSS Scheduled Updates", "RSS Errors"),
            NotificationCategory.entries.map { manager.getNotificationChannel(it.channelId).name.toString() })
        for (category in NotificationCategory.entries) {
            val notification = coordinator.buildNotification(category, "First line\nSecond line")
            assertEquals(category.channelId, notification.channelId)
            assertEquals("First line\nSecond line", notification.extras.getCharSequence("android.bigText").toString())
            assertNotNull(notification.contentIntent)
            assertEquals(0, notification.flags and android.app.Notification.FLAG_ONGOING_EVENT)
        }
        assertEquals("notifications", NotificationCategory.IMPORT_ERROR.destination)
        assertEquals("library", NotificationCategory.RSS_UPDATES.destination)
        assertEquals("settings_rss", NotificationCategory.RSS_ERROR.destination)
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, coordinator.settingsIntent().action)
        assertEquals(context.packageName, coordinator.settingsIntent().getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
    }
}
