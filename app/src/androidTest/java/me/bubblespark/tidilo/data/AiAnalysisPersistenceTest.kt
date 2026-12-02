package me.bubblespark.tidilo.data

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import org.junit.Assert.assertEquals
import org.junit.Test

/** A restart reads the mode back from these preferences; `AiAnalysisModeTest` covers the code round trip. */
class AiAnalysisPersistenceTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun selectedModeIsWrittenToAppConfigPreferences() {
        val previous = AppConfig.aiAnalysisMode.value
        try {
            AppConfig.setAiAnalysisMode(AiAnalysisMode.DISABLE)
            assertEquals(AiAnalysisMode.DISABLE, AppConfig.aiAnalysisMode.value)
            assertEquals("disable", context.getSharedPreferences("tidilo_app_config_prefs", Context.MODE_PRIVATE)
                .getString("ai_analysis_mode", null))
        } finally {
            AppConfig.setAiAnalysisMode(previous)
        }
    }
}
