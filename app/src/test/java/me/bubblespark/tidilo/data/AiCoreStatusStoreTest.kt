package me.bubblespark.tidilo.data

import com.google.mlkit.genai.common.FeatureStatus
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import me.bubblespark.tidilo.config.AiAnalysisMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AiCoreStatusStoreTest {
    @Test fun readyOnlyForAicoreAndAvailable() {
        assertTrue(isAiReady(AiAnalysisMode.AICORE, FeatureStatus.AVAILABLE))
        assertFalse(isAiReady(AiAnalysisMode.DISABLE, FeatureStatus.AVAILABLE))
        assertFalse(isAiReady(AiAnalysisMode.AICORE, FeatureStatus.DOWNLOADABLE))
        assertFalse(isAiReady(AiAnalysisMode.AICORE, null))
    }

    @Test fun recordsStatusesAndClearsOnFailure() {
        val saved = mutableListOf<Int?>()
        val store = AiCoreStatusStore(null) { saved.add(it) }
        store.record(AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE))
        assertEquals(FeatureStatus.UNAVAILABLE, store.status.value)
        store.record(AiCoreReadiness.Failed)
        assertNull(store.status.value)
        store.record(AiCoreReadiness.Status(FeatureStatus.AVAILABLE))
        assertEquals(FeatureStatus.AVAILABLE, store.status.value)
        assertEquals(listOf(FeatureStatus.UNAVAILABLE, null, FeatureStatus.AVAILABLE), saved)
    }

    @Test fun readOnlyStoreIgnoresRecords() {
        val store = AiCoreStatusStore(null, null)
        store.record(AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE))
        assertNull(store.status.value)
    }

    @Test fun initialValueIsExposed() {
        assertEquals(FeatureStatus.UNAVAILABLE, AiCoreStatusStore(FeatureStatus.UNAVAILABLE) {}.status.value)
    }

    @Test fun concurrentRecordsKeepPersistedAndPublishedStatusInStep() {
        val secondSaving = CountDownLatch(1)
        val saved = java.util.Collections.synchronizedList(mutableListOf<Int?>())
        val store = AiCoreStatusStore(null) { code ->
            saved.add(code)
            if (code == FeatureStatus.UNAVAILABLE) secondSaving.await(500, TimeUnit.MILLISECONDS) else secondSaving.countDown()
        }
        val first = thread { store.record(AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE)) }
        Thread.sleep(50)
        val second = thread { store.record(AiCoreReadiness.Status(FeatureStatus.AVAILABLE)) }
        first.join()
        second.join()
        assertEquals(saved.last(), store.status.value)
    }
}
