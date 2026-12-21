package me.bubblespark.tidilo.data

import androidx.work.WorkInfo
import me.bubblespark.tidilo.ui.screens.settings.ManualFetchStatus
import me.bubblespark.tidilo.ui.screens.settings.ManualWork
import me.bubblespark.tidilo.ui.screens.settings.manualFetchResult
import me.bubblespark.tidilo.ui.screens.settings.manualFetchStatus
import me.bubblespark.tidilo.ui.screens.settings.trackedManualFetch
import java.util.UUID
import org.junit.Assert.assertNull
import org.junit.Assert.assertEquals
import org.junit.Test

class RssManualFetchStatusTest {
    @Test fun mapsUnfinishedWorkToWaitingOrRunningAndFinishedWorkToIdle() {
        assertEquals(ManualFetchStatus.Idle, manualFetchStatus(emptyList()))
        for (state in listOf(WorkInfo.State.SUCCEEDED, WorkInfo.State.FAILED, WorkInfo.State.CANCELLED)) {
            assertEquals(ManualFetchStatus.Idle, manualFetchStatus(listOf(state)))
        }
        for (state in listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED)) {
            assertEquals(ManualFetchStatus.Waiting, manualFetchStatus(listOf(state)))
        }
        assertEquals(ManualFetchStatus.Running, manualFetchStatus(listOf(WorkInfo.State.RUNNING)))
        assertEquals(ManualFetchStatus.Running, manualFetchStatus(listOf(WorkInfo.State.ENQUEUED, WorkInfo.State.RUNNING)))
    }

    @Test fun manualFetchResultReportsOnlyTheTrackedRequest() {
        val old = UUID.randomUUID()
        val mine = UUID.randomUUID()
        val untrackedDone = listOf(ManualWork(old, finished = true, savedCount = 4))
        assertNull(trackedManualFetch(null, untrackedDone))
        assertNull(manualFetchResult(null, untrackedDone))
        val running = listOf(ManualWork(mine, finished = false, savedCount = null))
        assertEquals(mine, trackedManualFetch(null, running))
        assertNull(manualFetchResult(mine, running))
        val done = listOf(ManualWork(mine, finished = true, savedCount = 2))
        assertEquals(mine, trackedManualFetch(mine, done))
        assertEquals(2, manualFetchResult(mine, done))
        assertNull("Cancelled or failed work has no count", manualFetchResult(mine, listOf(ManualWork(mine, true, null))))
        assertNull("A finished older request is not reported", manualFetchResult(mine, untrackedDone))
        val booked = UUID.randomUUID()
        val finishedBeforeSeen = listOf(ManualWork(booked, finished = true, savedCount = 5))
        assertEquals("A request the screen booked reports even if first seen finished", 5,
            manualFetchResult(trackedManualFetch(booked, finishedBeforeSeen), finishedBeforeSeen))
    }
}
