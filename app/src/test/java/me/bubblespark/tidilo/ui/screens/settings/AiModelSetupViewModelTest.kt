package me.bubblespark.tidilo.ui.screens.settings

import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.AiCoreDownloadResult
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.service.AiGenerationBlocked
import me.bubblespark.tidilo.ui.screens.debug.DebugPromptTester
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class AiModelSetupViewModelTest {
    // Unconfined Main resumes each operation as soon as its deferred completes.
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun disabledInitializeSkipsCheckAndStaysIdle() = runTest {
        val model = AiModelSetupViewModel()
        model.initialize(AiAnalysisMode.DISABLE) { error("Disabled screen must not check AICore") }

        assertEquals(AiModelSetupState(), model.state.value)
        assertFalse(model.state.value.checking)
        assertNull(model.state.value.readiness)
        assertTrue(isAiCoreChoiceEnabled(AiAnalysisMode.DISABLE, model.state.value))
    }

    @Test fun selectingAiCoreFromDisabledChecksAndEnablesOnlyWhenAvailable() = runTest {
        val model = AiModelSetupViewModel()
        var enabled = 0
        model.selectAiCore({ AiCoreReadiness.Status(FeatureStatus.AVAILABLE) }) { enabled++ }

        assertEquals(1, enabled)
        assertEquals(AiCoreReadiness.Status(FeatureStatus.AVAILABLE), model.state.value.readiness)
        assertFalse(model.state.value.checking)
    }

    @Test fun selectingAiCoreWithUnavailableOrFailedKeepsDisabledAndShowsReason() = runTest {
        for (readiness in listOf(AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE), AiCoreReadiness.Failed)) {
            val model = AiModelSetupViewModel()
            var enabled = 0
            model.selectAiCore({ readiness }) { enabled++ }

            assertEquals(0, enabled)
            assertEquals(readiness, model.state.value.readiness)
            assertFalse(model.state.value.checking)
            assertEquals(
                readiness == AiCoreReadiness.Failed,
                isAiCoreChoiceEnabled(AiAnalysisMode.DISABLE, model.state.value)
            )
        }
    }

    @Test fun downloadableFlowFromDisabledPreservesDisabledAfterDownloadUntilExplicitAiCoreSelection() = runTest {
        val model = AiModelSetupViewModel()
        var available = false
        var checks = 0
        var enabled = 0

        model.selectAiCore({
            checks++
            AiCoreReadiness.Status(if (available) FeatureStatus.AVAILABLE else FeatureStatus.DOWNLOADABLE)
        }) { enabled++ }
        assertEquals(0, enabled)
        assertEquals(AiCoreReadiness.Status(FeatureStatus.DOWNLOADABLE), model.state.value.readiness)
        assertFalse(isAiCoreChoiceEnabled(AiAnalysisMode.DISABLE, model.state.value))

        model.download(
            inspect = {
                checks++
                AiCoreReadiness.Status(if (available) FeatureStatus.AVAILABLE else FeatureStatus.DOWNLOADABLE)
            },
            requestDownload = { available = true; AiCoreDownloadResult.COMPLETED }
        )
        assertEquals(0, enabled)
        assertEquals(AiCoreReadiness.Status(FeatureStatus.AVAILABLE), model.state.value.readiness)
        assertTrue(isAiCoreChoiceEnabled(AiAnalysisMode.DISABLE, model.state.value))

        // Explicit tap on AICore now enables immediately without probing again.
        model.selectAiCore({ error("Ready state must not re-check on explicit selection") }) { enabled++ }
        assertEquals(1, enabled)
        assertEquals(2, checks)
    }

    @Test fun selectingDisableCancelsInFlightActivationCheckAndResetsState() = runTest {
        val model = AiModelSetupViewModel()
        val check = CompletableDeferred<AiCoreReadiness>()
        var enabled = 0
        var disabled = 0

        model.selectAiCore({ check.await() }) { enabled++ }
        assertTrue(model.state.value.checking)
        assertFalse(isAiCoreChoiceEnabled(AiAnalysisMode.DISABLE, model.state.value))

        model.selectDisable { disabled++ }
        check.complete(AiCoreReadiness.Status(FeatureStatus.AVAILABLE))

        assertEquals(0, enabled)
        assertEquals(1, disabled)
        assertEquals(AiModelSetupState(), model.state.value)
    }

    @Test fun checkingAndDownloadAreExclusiveAndProgressDoesNotChangeScreenState() = runTest {
        val model = AiModelSetupViewModel()
        val check = CompletableDeferred<AiCoreReadiness>()
        val finish = CompletableDeferred<AiCoreDownloadResult>()
        fun unexpectedDownload(): Nothing = throw AssertionError("Overlapping download")
        suspend fun unexpectedCheck(): Nothing = throw AssertionError("Overlapping status check")

        model.initialize(AiAnalysisMode.AICORE) { check.await() }
        assertTrue(model.state.value.checking)
        model.download(::unexpectedCheck) { unexpectedDownload() }
        model.refresh(::unexpectedCheck)
        val downloadable = AiCoreReadiness.Status(FeatureStatus.DOWNLOADABLE)
        check.complete(downloadable)

        var progress: ((Float?) -> Unit)? = null
        model.download({ downloadable }) { report ->
            progress = report
            finish.await()
        }
        model.refresh(::unexpectedCheck)
        model.download(::unexpectedCheck) { unexpectedDownload() }
        val previous = model.state.value
        checkNotNull(progress)(0.5f)
        assertSame(previous, model.state.value)
        assertEquals(0.5f, requireNotNull(model.progress.value), 0f)
        finish.complete(AiCoreDownloadResult.FAILED)
        assertTrue(model.state.value.downloadFailed)
        assertNull(model.progress.value)
    }

    @Test fun initialStatusTextShowsOffHintOnlyWhenDisabled() {
        assertEquals(R.string.ai_model_off_hint, aiModelSetupStatusText(AiAnalysisMode.DISABLE, AiModelSetupState()))
        assertEquals(R.string.settings_ai_analysis_checking, aiModelSetupStatusText(AiAnalysisMode.AICORE, AiModelSetupState()))
    }

    @Test fun debugPromptTesterRefusesToOpenModelWhenAiAnalysisIsDisabled() = runTest {
        var opened = false
        val error = runCatching {
            DebugPromptTester.testGenerateContent(
                readMode = { AiAnalysisMode.DISABLE },
                openModel = { opened = true; error("Must not open model") }
            )
        }.exceptionOrNull()
        assertFalse(opened)
        assertTrue("Expected AiGenerationBlocked, got: $error", error is AiGenerationBlocked)
    }
}
