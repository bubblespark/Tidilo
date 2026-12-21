package me.bubblespark.tidilo.data

import androidx.work.Data
import androidx.work.ListenableWorker.Result
import androidx.work.workDataOf
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.rss.RssWifiUnavailable
import me.bubblespark.tidilo.data.rss.runRssFetchAttempt
import me.bubblespark.tidilo.data.rss.selectRssNetwork
import org.junit.Assert.*
import org.junit.Test

class RssAcquisitionPolicyTest {
    @Test fun initialWorkPolicyReplacesExistingWorkWhenMobileDataIsAuthorized() {
        assertEquals(androidx.work.ExistingWorkPolicy.KEEP, me.bubblespark.tidilo.data.rss.RssScheduler.initialWorkPolicy(false))
        assertEquals(androidx.work.ExistingWorkPolicy.REPLACE, me.bubblespark.tidilo.data.rss.RssScheduler.initialWorkPolicy(true))
    }
    @Test fun timeSliceContinuationDoesNotExhaustDurableArticleRetries() = runBlocking {
        var aligned = false
        assertEquals(Result.retry(), runRssFetchAttempt({ false }, { aligned = true; Data.EMPTY }))
        assertFalse(aligned)
        assertEquals(Result.retry(), runRssFetchAttempt({ throw me.bubblespark.tidilo.data.rss.RssAcquisitionYield() },
            { aligned = true; Data.EMPTY }))
        assertFalse(aligned)
    }
    @Test fun wifiWinsOverCellularRegardlessOfOrderAndPolicyStillRestrictsFallback() {
        for (candidates in listOf(listOf("cell" to false, "wifi" to true), listOf("wifi" to true, "cell" to false))) {
            assertEquals("wifi", selectRssNetwork(candidates, false))
            assertEquals("wifi", selectRssNetwork(candidates, true))
        }
        assertNull(selectRssNetwork(listOf("cell" to false), true))
        assertEquals("cell", selectRssNetwork(listOf("cell" to false), false))
        assertNull(selectRssNetwork(emptyList<Pair<String, Boolean>>(), false))
    }

    @Test fun infrastructureFailureEndsTheRunWhileWaitsAndCancellationDoNot() = runBlocking {
        var aligned = 0
        val output = workDataOf("savedCount" to 3)
        val align: suspend () -> Data = { aligned++; output }
        assertEquals(Result.retry(), runRssFetchAttempt({ false }, align))
        assertEquals(Result.retry(), runRssFetchAttempt({ throw RssWifiUnavailable() }, align))
        assertEquals(0, aligned)
        assertEquals(Result.success(output), runRssFetchAttempt({ throw IOException("Disk I/O error") }, align))
        assertEquals(1, aligned)
        assertEquals("The finished run's output is the worker's", Result.success(output), runRssFetchAttempt({ true }, align))
        assertEquals(2, aligned)
        try {
            runRssFetchAttempt({ throw CancellationException("cancel") }, align)
            fail("Cancellation must propagate")
        } catch (_: CancellationException) { }
        assertEquals(2, aligned)
    }
}
