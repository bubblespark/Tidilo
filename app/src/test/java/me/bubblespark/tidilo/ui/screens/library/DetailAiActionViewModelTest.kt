package me.bubblespark.tidilo.ui.screens.library

import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.AiCoreStatusStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DetailAiActionViewModelTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun disablingAfterReadyPreventsDetailFromOpeningReview() = runTest {
        val model = DetailAiActionViewModel()
        model.check({ AiAnalysisMode.AICORE }) { AiCoreReadiness.Status(FeatureStatus.AVAILABLE) }
        assertEquals(DetailAiState.Ready, model.state.value)
        assertFalse(model.consumeReady(AiAnalysisMode.DISABLE))
        assertEquals(DetailAiState.Disabled, model.state.value)
    }

    @Test fun actionHidesOnlyForStoredUnavailable() {
        assertFalse(isDetailAiActionVisible(FeatureStatus.UNAVAILABLE))
        for (status in listOf(null, FeatureStatus.AVAILABLE, FeatureStatus.DOWNLOADABLE, FeatureStatus.DOWNLOADING)) {
            assertTrue("Expected visible for $status", isDetailAiActionVisible(status))
        }
    }

    @Test fun actionReturnsWhenTheStoreReportsAvailable() {
        val store = AiCoreStatusStore(FeatureStatus.UNAVAILABLE) {}
        assertFalse(isDetailAiActionVisible(store.status.value))
        store.record(AiCoreReadiness.Status(FeatureStatus.AVAILABLE))
        assertTrue(isDetailAiActionVisible(store.status.value))
        store.record(AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE))
        store.record(AiCoreReadiness.Failed)
        assertTrue(isDetailAiActionVisible(store.status.value))
    }
}
