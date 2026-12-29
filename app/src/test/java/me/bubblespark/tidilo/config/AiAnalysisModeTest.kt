package me.bubblespark.tidilo.config

import org.junit.Assert.assertEquals
import org.junit.Test

class AiAnalysisModeTest {
    @Test fun unknownOrMissingPreferenceDefaultsToDisable() {
        assertEquals(AiAnalysisMode.DISABLE, AiAnalysisMode.fromCode(null))
        assertEquals(AiAnalysisMode.DISABLE, AiAnalysisMode.fromCode("unknown"))
    }

    @Test fun persistedCodesRoundTrip() {
        for (mode in AiAnalysisMode.entries) assertEquals(mode, AiAnalysisMode.fromCode(mode.code))
    }
}
