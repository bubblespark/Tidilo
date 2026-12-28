package me.bubblespark.tidilo.data

import android.app.NotificationManager
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import me.bubblespark.tidilo.data.notifications.NotificationCategory
import me.bubblespark.tidilo.data.notifications.RSS_AUTO_SUMMARY_TAG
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
    @Test fun articleErrorsPostOneImportErrorAndNoEmptySummaryWithoutReplay() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // A fresh emulator has not granted it; granting does not restart the app process.
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val coordinator = NotificationCoordinator.getInstance(context)
        val db = AppDatabase.getInstance(context)
        val dao = db.rssNotificationDao()
        val runId = "test-${UUID.randomUUID()}"
        val summaryId = NotificationCategory.RSS_UPDATES.id
        try {
            manager.cancel(RSS_AUTO_SUMMARY_TAG, summaryId)
            db.withTransaction {
                dao.putRun(RssNotificationRunEntity(runId, runId, System.currentTimeMillis(), true))
                for (index in 1..100) dao.putItem(RssNotificationItemEntity(runId, "$index", "IMPORT_ERROR", "HTTP 404"))
                dao.finish(runId)
            }
            coordinator.publishCompletedRssRuns()
            // The system posts notify() calls asynchronously: wait until the notice is active.
            val notices = withTimeoutOrNull(5_000) {
                var active = manager.activeNotifications.filter { it.tag == runId }
                while (active.isEmpty()) { delay(50); active = manager.activeNotifications.filter { it.tag == runId } }
                active
            } ?: manager.activeNotifications.filter { it.tag == runId }
            val errors = notices.single()
            assertEquals(NotificationCategory.IMPORT_ERROR.channelId, errors.notification.channelId)
            assertTrue(errors.notification.extras.getCharSequence("android.text").toString().contains("100 RSS articles"))
            assertTrue("A run that saved nothing posts no summary",
                manager.activeNotifications.none { it.notification.channelId == NotificationCategory.RSS_UPDATES.channelId })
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

    @Test fun automaticSummariesReplaceOneNotice() = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        instrumentation.uiAutomation.grantRuntimePermission(context.packageName, android.Manifest.permission.POST_NOTIFICATIONS)
        val manager = context.getSystemService(NotificationManager::class.java)
        val coordinator = NotificationCoordinator.getInstance(context)
        val db = AppDatabase.getInstance(context)
        val dao = db.rssNotificationDao()
        val runs = listOf("test-${UUID.randomUUID()}", "test-${UUID.randomUUID()}")
        suspend fun summaries(text: String) = withTimeoutOrNull(5_000) {
            fun active() = manager.activeNotifications.filter { it.tag == RSS_AUTO_SUMMARY_TAG }
            while (active().none { text in it.notification.extras.getCharSequence("android.text").toString() }) delay(50)
            active()
        } ?: manager.activeNotifications.filter { it.tag == RSS_AUTO_SUMMARY_TAG }
        try {
            manager.cancel(RSS_AUTO_SUMMARY_TAG, NotificationCategory.RSS_UPDATES.id)
            runs.forEachIndexed { index, runId ->
                db.withTransaction {
                    dao.putRun(RssNotificationRunEntity(runId, runId, System.currentTimeMillis(), true))
                    for (item in 0..index + 1) dao.putItem(RssNotificationItemEntity(runId, "$item", "DIRECT"))
                    dao.finish(runId)
                }
                coordinator.publishCompletedRssRuns()
                val active = summaries("Saved directly: ${index + 2} items.")
                assertEquals("Each automatic summary replaces the previous one", 1, active.size)
                assertTrue(active.single().notification.extras.getCharSequence("android.text").toString()
                    .contains("Saved directly: ${index + 2} items."))
            }
        } finally {
            manager.cancel(RSS_AUTO_SUMMARY_TAG, NotificationCategory.RSS_UPDATES.id)
            withContext(NonCancellable + Dispatchers.IO) {
                val sql = db.openHelper.writableDatabase
                for (runId in runs) {
                    sql.execSQL("DELETE FROM rss_notification_items WHERE runId = ?", arrayOf(runId))
                    sql.execSQL("DELETE FROM rss_notification_runs WHERE id = ?", arrayOf(runId))
                }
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
        assertEquals(NotificationCategory.entries.map { context.getString(it.titleRes) },
            NotificationCategory.entries.map { manager.getNotificationChannel(it.channelId).name.toString() })
        for (category in NotificationCategory.entries) {
            val notification = coordinator.buildNotification(category, "First line\nSecond line")
            assertEquals(category.channelId, notification.channelId)
            assertEquals("First line\nSecond line", notification.extras.getCharSequence("android.bigText").toString())
            assertNotNull(notification.contentIntent)
            assertEquals(0, notification.flags and android.app.Notification.FLAG_ONGOING_EVENT)
            // Updating a notice that is still shown, such as the replaced automatic summary, does not alert again.
            assertNotEquals(0, notification.flags and android.app.Notification.FLAG_ONLY_ALERT_ONCE)
        }
        assertEquals("notifications", NotificationCategory.IMPORT_ERROR.destination)
        assertEquals("library", NotificationCategory.RSS_UPDATES.destination)
        assertEquals("settings_rss", NotificationCategory.RSS_ERROR.destination)
        assertEquals(android.provider.Settings.ACTION_APP_NOTIFICATION_SETTINGS, coordinator.settingsIntent().action)
        assertEquals(context.packageName, coordinator.settingsIntent().getStringExtra(android.provider.Settings.EXTRA_APP_PACKAGE))
    }
}
