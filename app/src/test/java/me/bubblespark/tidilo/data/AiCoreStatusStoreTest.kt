package me.bubblespark.tidilo.data

import com.google.mlkit.genai.common.FeatureStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AiCoreStatusStoreTest {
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
}
