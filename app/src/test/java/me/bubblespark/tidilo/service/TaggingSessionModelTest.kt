package me.bubblespark.tidilo.service

import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerateTypedContentRequest
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import java.util.concurrent.Executors
import kotlinx.coroutines.asCoroutineDispatcher
import java.lang.reflect.Proxy
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneOffset
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.AiUsageStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaggingSessionModelTest {
    private val now = Instant.parse("2026-12-07T10:00:00Z")
    private val prompt = TaggingPrompt(prefix = "PREFIX ", suffix = "SUFFIX")
    private val usage = AiCoreUsageRepository(object : AiUsageStorage {
        override fun read(): String? = null
        override fun write(value: String) = true
    })
    private val json = "{\"category\":\"Reference\",\"subcategory\":\"Tech\",\"entities\":[\"Kotlin\"]}"

    private val textRequests = mutableListOf<GenerateContentRequest>()
    private val typedRequests = mutableListOf<GenerateTypedContentRequest<SessionTagging>>()
    private val sleeps = mutableListOf<Long>()

    private fun model(
        structured: Boolean = false,
        prefixCaching: Boolean = false,
        usePrefix: Boolean = true,
        mode: AiAnalysisMode = AiAnalysisMode.AICORE,
        text: (Int) -> String? = { json },
        typed: (Int) -> SessionTagging? = { SessionTagging(listOf("Kotlin"), "Reference", "Tech") }
    ) = GeminiSessionModel(
        features = TaggingFeatures(structured, prefixCaching),
        usage = usage,
        readMode = { mode },
        generateText = { textRequests += it; text(textRequests.size) },
        generateTyped = { typedRequests += it; typed(typedRequests.size) },
        closeModel = {},
        clock = Clock.fixed(now, ZoneOffset.UTC),
        sleep = { sleeps += it },
        usePrefix = usePrefix,
        log = {}
    )

    private fun GenerateContentRequest.promptText(): String = (contents.single().parts.single() as TextPart).textString

    private fun genAi(code: Int, retry: Duration? = null) =
        if (retry == null) GenAiException("e", null, code) else GenAiException("e", null, code, retry)

    @Test
    fun structuredOutputUsesTypedRequest() = runBlocking {
        val outcome = model(structured = true).propose(prompt)
        assertEquals(SessionTagging::class, typedRequests.single().outputClass)
        assertTrue(textRequests.isEmpty())
        assertEquals(InferenceOutcome.Proposed(TaggingProposal(listOf("Kotlin"), "Reference", "Tech"), true), outcome)
    }

    @Test
    fun withoutStructuredOutputParsesText() = runBlocking {
        assertEquals(true, (model().propose(prompt) as InferenceOutcome.Proposed).parsed)
        assertEquals(
            InferenceOutcome.Proposed(TaggingProposal.EMPTY, parsed = false),
            model(text = { "I cannot help" }).propose(prompt)
        )
    }

    @Test
    fun structuredParseErrorsAreParseFailures() = runBlocking {
        val empty = InferenceOutcome.Proposed(TaggingProposal.EMPTY, parsed = false)
        assertEquals(empty, model(structured = true, typed = { throw genAi(ErrorCode.STRUCTURED_OUTPUT_RESPONSE_ERROR) }).propose(prompt))
        assertEquals(empty, model(structured = true, typed = { throw genAi(ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR) }).propose(prompt))
        assertEquals(empty, model(structured = true, typed = { null }).propose(prompt))
    }

    @Test
    fun prefixCachingSplitsThePrompt() = runBlocking {
        model(prefixCaching = true).propose(prompt)
        val request = textRequests.single()
        assertEquals("PREFIX ", request.promptPrefix?.textString)
        assertEquals("SUFFIX", request.promptText())
    }

    @Test
    fun withoutPrefixCachingSendsTheFullPrompt() = runBlocking {
        model().propose(prompt)
        model(prefixCaching = true, usePrefix = false).propose(prompt)
        textRequests.forEach {
            assertNull(it.promptPrefix)
            assertEquals("PREFIX SUFFIX", it.promptText())
        }
    }

    @Test
    fun proposeRunsOnItsDispatcher() = runBlocking {
        val executor = Executors.newSingleThreadExecutor { Thread(it, "session-io") }
        try {
            var thread = ""
            val model = GeminiSessionModel(
                features = TaggingFeatures(structuredOutput = false, prefixCaching = false), usage = usage,
                readMode = { AiAnalysisMode.AICORE }, generateText = { thread = Thread.currentThread().name; json },
                generateTyped = { null }, closeModel = {}, log = {}, dispatcher = executor.asCoroutineDispatcher()
            )
            model.propose(prompt)
            assertTrue(thread, thread.startsWith("session-io"))
        } finally {
            executor.shutdown()
        }
    }

    @Test
    fun openRunsOffTheCallerThread() = runBlocking {
        val caller = Thread.currentThread()
        var thread: Thread? = null
        openSessionModel({ AiAnalysisMode.AICORE }, usage, true) { thread = Thread.currentThread(); fakeModel() }
        assertTrue(thread != null && thread != caller)
    }

    @Test
    fun busyRetriesThreeTimesWithBackoff() = runBlocking {
        val outcome = model(text = { throw genAi(ErrorCode.BUSY) }).propose(prompt)
        assertEquals(InferenceOutcome.Failed(ErrorCode.BUSY), outcome)
        assertEquals(listOf(1_000L, 2_000L, 4_000L), sleeps)
        assertEquals(4, textRequests.size)
    }

    @Test
    fun busyThenSuccess() = runBlocking {
        val outcome = model(text = { if (it == 1) throw genAi(ErrorCode.BUSY) else json }).propose(prompt)
        assertEquals(true, (outcome as InferenceOutcome.Proposed).parsed)
    }

    @Test
    fun quotaUsesRetryDelay() = runBlocking {
        val code = ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED
        assertEquals(
            InferenceOutcome.Quota(now.plus(Duration.ofMinutes(20))),
            model(text = { throw genAi(code, Duration.ofMinutes(20)) }).propose(prompt)
        )
        assertEquals(InferenceOutcome.Quota(now.plus(Duration.ofHours(1))), model(text = { throw genAi(code, Duration.ZERO) }).propose(prompt))
        assertEquals(InferenceOutcome.Quota(now.plus(Duration.ofHours(1))), model(text = { throw genAi(code) }).propose(prompt))
    }

    @Test
    fun backgroundBlockedIsAPause() = runBlocking {
        assertEquals(InferenceOutcome.Paused, model(text = { throw genAi(ErrorCode.BACKGROUND_USE_BLOCKED) }).propose(prompt))
    }

    @Test
    fun capabilityLossIsUnavailable() = runBlocking {
        listOf(ErrorCode.NOT_AVAILABLE, ErrorCode.NEEDS_SYSTEM_UPDATE, ErrorCode.AICORE_INCOMPATIBLE).forEach { code ->
            assertEquals(InferenceOutcome.Unavailable, model(text = { throw genAi(code) }).propose(prompt))
        }
    }

    @Test
    fun disabledModeIsUnavailableWithoutCallingTheSdk() = runBlocking {
        assertEquals(InferenceOutcome.Unavailable, model(mode = AiAnalysisMode.DISABLE).propose(prompt))
        assertTrue(textRequests.isEmpty())
    }

    @Test
    fun openReturnsNullWhenDisabledUnavailableOrFailing() = runBlocking {
        var opened = false
        assertNull(openSessionModel({ AiAnalysisMode.DISABLE }, usage, true) { opened = true; fakeModel() })
        assertEquals(false, opened)
        assertNull(openSessionModel({ AiAnalysisMode.AICORE }, usage, true) { throw IllegalStateException("no client") })
        var closed = false
        assertNull(openSessionModel({ AiAnalysisMode.AICORE }, usage, true) {
            fakeModel(status = { FeatureStatus.UNAVAILABLE }, close = { closed = true })
        })
        assertTrue(closed)
    }

    @Test
    fun openClosesTheClientWhenCancelled() = runBlocking {
        var closed = false
        val error = runCatching {
            openSessionModel({ AiAnalysisMode.AICORE }, usage, true) {
                fakeModel(status = { FeatureStatus.AVAILABLE }, features = { throw CancellationException("stop") }, close = { closed = true })
            }
        }.exceptionOrNull()
        assertTrue(error is CancellationException)
        assertTrue(closed)
    }

    @Test
    fun featureLookupFailureFallsBackToPlainRequests() = runBlocking {
        val opened = openSessionModel({ AiAnalysisMode.AICORE }, usage, true) {
            fakeModel(status = { FeatureStatus.AVAILABLE }, features = { throw IllegalStateException("old AICore") })
        }
        assertEquals(TaggingFeatures(structuredOutput = false, prefixCaching = false), opened?.features)
    }

    private fun fakeModel(
        status: () -> Int = { FeatureStatus.AVAILABLE },
        features: () -> List<Int> = { emptyList() },
        close: () -> Unit = {}
    ): GenerativeModel = Proxy.newProxyInstance(
        GenerativeModel::class.java.classLoader,
        arrayOf(GenerativeModel::class.java)
    ) { _, method, _ ->
        when (method.name) {
            "checkStatus" -> status()
            "getAvailableFeatures" -> features()
            "close" -> close()
            else -> throw AssertionError("Unexpected model call: ${method.name}")
        }
    } as GenerativeModel
}
