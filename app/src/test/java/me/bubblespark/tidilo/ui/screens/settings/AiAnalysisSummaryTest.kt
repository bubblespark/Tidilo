package me.bubblespark.tidilo.ui.screens.settings

import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AiAnalysisMode
import org.junit.Assert.assertEquals
import org.junit.Test

class AiAnalysisSummaryTest {
    @Test fun theLineNamesEverythingThatIsOn() {
        assertEquals(R.string.settings_ai_analysis_aicore, aiAnalysisSummary(AiAnalysisMode.AICORE, taggingOn = false))
        assertEquals(R.string.settings_ai_analysis_both, aiAnalysisSummary(AiAnalysisMode.AICORE, taggingOn = true))
        assertEquals(R.string.keyword_model_title, aiAnalysisSummary(AiAnalysisMode.DISABLE, taggingOn = true))
        assertEquals(R.string.settings_ai_analysis_disable, aiAnalysisSummary(AiAnalysisMode.DISABLE, taggingOn = false))
    }
}
