package me.bubblespark.tidilo.data

import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.UUID
import java.util.concurrent.TimeUnit
import me.bubblespark.tidilo.data.rss.RssFetchWorker
import org.junit.Assert.assertEquals
import org.junit.Test

class LostJobTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    /** With the app's real WorkManager: were the ID not found, work that keeps its job would be put off again and again. */
    @Test fun realOneTimeAndPeriodicWorkIsFound() {
        val manager = WorkManager.getInstance(context)
        val once = OneTimeWorkRequestBuilder<RssFetchWorker>().setInitialDelay(1, TimeUnit.HOURS).build()
        val periodic = PeriodicWorkRequestBuilder<RssFetchWorker>(24, TimeUnit.HOURS).setInitialDelay(1, TimeUnit.HOURS).build()
        try {
            manager.enqueueUniqueWork("lost-job-test-once", ExistingWorkPolicy.REPLACE, once).result.get()
            manager.enqueueUniquePeriodicWork("lost-job-test-periodic", ExistingPeriodicWorkPolicy.UPDATE, periodic).result.get()
            assertEquals(listOf(true, true, false), listOf(once.id, periodic.id, UUID.randomUUID()).map { hasJob(context, it) })
        } finally {
            manager.cancelUniqueWork("lost-job-test-once").result.get()
            manager.cancelUniqueWork("lost-job-test-periodic").result.get()
        }
    }
}
