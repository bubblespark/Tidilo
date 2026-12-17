package me.bubblespark.tidilo.data.browserimport

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** A run already going may have passed its last look at the queue, so rows added meanwhile get one more run. */
class EnrichmentSchedulePolicyTest {
    private val now = 1_000_000L

    private fun work(state: WorkInfo.State, wifiOnly: Boolean = true, initialDelayMillis: Long = 0, nextScheduleTimeMillis: Long = now) =
        WorkInfo(UUID.randomUUID(), state, setOf("${BookmarkEnrichmentScheduler.WIFI_TAG}$wifiOnly"),
            initialDelayMillis = initialDelayMillis, nextScheduleTimeMillis = nextScheduleTimeMillis)

    private fun policy(others: List<WorkInfo>, finishing: Boolean = false) =
        BookmarkEnrichmentScheduler.policy(others, wifiOnly = true, runAt = now, now = now, finishing = finishing)

    @Test fun runningRequest_getsAnotherRunAppended() {
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, policy(listOf(work(WorkInfo.State.RUNNING))))
    }

    @Test fun runningRequestWithAnAppendedRun_isKept() {
        assertNull(policy(listOf(work(WorkInfo.State.RUNNING), work(WorkInfo.State.BLOCKED))))
    }

    @Test fun appendedRunThatWaitsTooLong_isReplaced() {
        val late = work(WorkInfo.State.BLOCKED, initialDelayMillis = 60 * 60_000)
        assertEquals(ExistingWorkPolicy.REPLACE, policy(listOf(work(WorkInfo.State.RUNNING), late)))
    }

    @Test fun runningRequestForAnotherSetting_isReplaced() {
        assertEquals(ExistingWorkPolicy.REPLACE, policy(listOf(work(WorkInfo.State.RUNNING, wifiOnly = false))))
    }

    @Test fun nothingPending_appendsOnlyFromTheFinishingWorker() {
        assertEquals(ExistingWorkPolicy.REPLACE, policy(emptyList()))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, policy(emptyList(), finishing = true))
    }
}
