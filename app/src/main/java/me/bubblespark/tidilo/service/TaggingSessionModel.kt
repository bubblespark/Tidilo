package me.bubblespark.tidilo.service

import android.util.Log
import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerateTypedContentRequest
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.PromptPrefix
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generateTypedContentRequest
import java.time.Clock
import java.time.Duration
import java.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.AiUsageSource
import me.bubblespark.tidilo.data.openGenerativeModel

data class TaggingFeatures(val structuredOutput: Boolean, val prefixCaching: Boolean)

/** What one session inference produced; only [Proposed] continues the card. */
sealed interface InferenceOutcome {
    data class Proposed(val proposal: TaggingProposal, val parsed: Boolean) : InferenceOutcome
    /** Error 30: the app left the foreground; never a failure. */
    data object Paused : InferenceOutcome
    /** Error 27: the per-app daily quota is used up until [resumeAt]. */
    data class Quota(val resumeAt: Instant) : InferenceOutcome
    /** AI Analysis was turned off or the model is no longer usable on this device. */
    data object Unavailable : InferenceOutcome
    data class Failed(val errorCode: Int) : InferenceOutcome
}

/** One Prompt API client held for a whole Tagging Session. */
interface SessionModel {
    val features: TaggingFeatures
    suspend fun propose(prompt: TaggingPrompt): InferenceOutcome
    fun close()
}

internal const val BUSY_RETRIES = 3
private const val BUSY_FIRST_BACKOFF_MS = 1_000L
private val QUOTA_FALLBACK: Duration = Duration.ofHours(1)
private const val SESSION_MAX_OUTPUT_TOKENS = 256

/**
 * [generateText] and [generateTyped] are the SDK calls; ML Kit response classes have no public
 * constructors, so tests fake these instead of the model.
 */
internal class GeminiSessionModel(
    override val features: TaggingFeatures,
    private val usage: AiCoreUsageRepository,
    private val readMode: () -> AiAnalysisMode,
    private val generateText: suspend (GenerateContentRequest) -> String?,
    private val generateTyped: suspend (GenerateTypedContentRequest<SessionTagging>) -> SessionTagging?,
    private val closeModel: () -> Unit,
    private val clock: Clock = Clock.systemUTC(),
    private val sleep: suspend (Long) -> Unit = { delay(it) },
    private val usePrefix: Boolean = true,
    private val log: (String) -> Unit = { message -> runCatching { Log.i(LOG_TAG, message) } },
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO
) : SessionModel {

    // Request building, SDK calls, and parsing stay off the main thread, like the rest of the AICore code.
    override suspend fun propose(prompt: TaggingPrompt): InferenceOutcome = withContext(dispatcher) { proposeHere(prompt) }

    private suspend fun proposeHere(prompt: TaggingPrompt): InferenceOutcome {
        val prefixed = usePrefix && features.prefixCaching
        val request = generateContentRequest(TextPart(if (prefixed) prompt.suffix else prompt.full)) {
            maxOutputTokens = SESSION_MAX_OUTPUT_TOKENS
            if (prefixed) promptPrefix = PromptPrefix(prompt.prefix)
        }
        var retries = 0
        while (true) {
            val started = System.nanoTime()
            val outcome = try {
                infer(request)
            } catch (e: CancellationException) {
                throw e
            } catch (_: AiGenerationBlocked) {
                InferenceOutcome.Unavailable
            } catch (e: Exception) {
                outcomeOf(e)
            }
            val latencyMs = (System.nanoTime() - started) / 1_000_000
            log("latencyMs=$latencyMs structured=${features.structuredOutput} prefix=$prefixed " +
                "parsed=${(outcome as? InferenceOutcome.Proposed)?.parsed} outcome=${outcome.javaClass.simpleName}")
            if (outcome is InferenceOutcome.Failed && outcome.errorCode == ErrorCode.BUSY && retries < BUSY_RETRIES) {
                sleep(BUSY_FIRST_BACKOFF_MS shl retries)
                retries++
                continue
            }
            return outcome
        }
    }

    private suspend fun infer(request: GenerateContentRequest): InferenceOutcome =
        usage.track(AiUsageSource.NORMAL, beforeSdk = {
            if (readMode() == AiAnalysisMode.DISABLE) throw AiGenerationBlocked(null)
        }) {
            if (features.structuredOutput) {
                generateTyped(generateTypedContentRequest(request, SessionTagging::class))
                    ?.let { InferenceOutcome.Proposed(it.toProposal(), parsed = true) }
            } else {
                generateText(request)?.let(::parseTaggingJson)?.let { InferenceOutcome.Proposed(it, parsed = true) }
            } ?: InferenceOutcome.Proposed(TaggingProposal.EMPTY, parsed = false)
        }

    private fun outcomeOf(error: Exception): InferenceOutcome {
        val genAi = error as? GenAiException ?: error.cause as? GenAiException
        return when (val code = genAi?.errorCode ?: GeminiTaggingService.mapInferenceException(error).errorCode) {
            ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> {
                val delay = genAi?.retryDelay?.takeUnless { it.isZero || it.isNegative } ?: QUOTA_FALLBACK
                InferenceOutcome.Quota(clock.instant().plus(delay))
            }
            ErrorCode.BACKGROUND_USE_BLOCKED -> InferenceOutcome.Paused
            ErrorCode.NOT_AVAILABLE, ErrorCode.NEEDS_SYSTEM_UPDATE, ErrorCode.AICORE_INCOMPATIBLE -> InferenceOutcome.Unavailable
            ErrorCode.STRUCTURED_OUTPUT_RESPONSE_ERROR, ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR ->
                InferenceOutcome.Proposed(TaggingProposal.EMPTY, parsed = false)
            else -> InferenceOutcome.Failed(code)
        }
    }

    override fun close() {
        val _ = runCatching { closeModel() }
    }

    companion object {
        const val LOG_TAG = "TaggingSession"
    }
}

/** A failed lookup means neither feature. */
internal suspend fun GenerativeModel.taggingFeatures(): TaggingFeatures {
    val available = try {
        getAvailableFeatures()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        emptyList()
    }
    return TaggingFeatures(
        structuredOutput = Feature.STRUCTURED_OUTPUT in available,
        prefixCaching = Feature.PREFIX_CACHING in available
    )
}

/** Opens and checks the session's client; null when AI cannot run. The client is closed on every other path. */
internal suspend fun openSessionModel(
    readMode: () -> AiAnalysisMode,
    usage: AiCoreUsageRepository,
    usePrefix: Boolean,
    openModel: () -> GenerativeModel = ::openGenerativeModel
): SessionModel? = withContext(Dispatchers.IO) { openOnCaller(readMode, usage, usePrefix, openModel) }

private suspend fun openOnCaller(
    readMode: () -> AiAnalysisMode,
    usage: AiCoreUsageRepository,
    usePrefix: Boolean,
    openModel: () -> GenerativeModel
): SessionModel? {
    if (readMode() == AiAnalysisMode.DISABLE) return null
    val model = try {
        openModel()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return null
    }
    var opened = false
    try {
        if (!AiCoreAvailability.inspect(model).isAvailable) return null
        return GeminiSessionModel(
            features = model.taggingFeatures(),
            usage = usage,
            readMode = readMode,
            generateText = { model.generateContent(it).candidates.firstOrNull()?.text },
            generateTyped = { model.generateContent(it).candidates.firstOrNull()?.response },
            closeModel = model::close,
            usePrefix = usePrefix
        ).also { opened = true }
    } finally {
        if (!opened) {
            val _ = runCatching { model.close() }
        }
    }
}
