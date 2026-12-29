package me.bubblespark.tidilo.service

import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerateTypedContentRequest
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generateTypedContentRequest
import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.AiUsageSource
import me.bubblespark.tidilo.data.openGenerativeModel

/** Structured Output answer of the merge closed choice. Kept by R8 (see proguard-rules.pro). */
@Generable("Which spelling names this subject")
data class EntityMergeAnswer(
    @Guide(description = "A, B, or neither", enumValues = ["A", "B", "neither"])
    val answer: String = ""
)

/** [UNDECIDED] is never a model answer: the two orders of [chooseInBothOrders] disagreed. */
enum class MergeChoice { A, B, NEITHER, UNDECIDED }

private const val MAX_TITLES = 3
private const val CHOICE_MAX_OUTPUT_TOKENS = 16

/** Asks which of two keyword spellings is the subject's official one, given up to three page titles for each. */
fun mergeChoicePrompt(a: String, b: String, aTitles: List<String>, bTitles: List<String>): String = buildString {
    appendLine("Two keywords from a bookmark library may name the same subject.")
    appendLine("A: $a")
    aTitles.take(MAX_TITLES).forEach { appendLine("  page: $it") }
    appendLine("B: $b")
    bTitles.take(MAX_TITLES).forEach { appendLine("  page: $it") }
    appendLine("If they name the same subject, answer the letter of its official spelling: the one its owner or")
    appendLine("standard uses, such as the original product name rather than a transliteration.")
    append("Answer neither if they name different things, or if they are translations of a common noun.")
}

/**
 * Asks with [a] first and again with [b] first, since on-device answers lean toward one position. The answer is
 * used only when both orders agree; any disagreement is [MergeChoice.UNDECIDED]. Null when either call failed.
 */
suspend fun MergeChoiceModel.chooseInBothOrders(a: String, b: String, aTitles: List<String>, bTitles: List<String>): MergeChoice? {
    val first = choose(mergeChoicePrompt(a, b, aTitles, bTitles)) ?: return null
    val second = when (choose(mergeChoicePrompt(b, a, bTitles, aTitles)) ?: return null) {
        MergeChoice.A -> MergeChoice.B
        MergeChoice.B -> MergeChoice.A
        else -> MergeChoice.NEITHER
    }
    return if (first == second) first else MergeChoice.UNDECIDED
}

private val FIRST_WORD = Regex("\\p{L}+")

/** The first word of [text] as a [MergeChoice], ignoring case and surrounding marks such as quotes or `**`; null otherwise. */
fun parseMergeChoice(text: String?): MergeChoice? =
    when (text?.let(FIRST_WORD::find)?.value?.lowercase()) {
        "a" -> MergeChoice.A
        "b" -> MergeChoice.B
        "neither" -> MergeChoice.NEITHER
        else -> null
    }

/** One Prompt API client for one closed choice; [choose] returns null on any failure. */
interface MergeChoiceModel {
    suspend fun choose(prompt: String): MergeChoice?
    fun close()
}

/**
 * [generateText] and [generateTyped] are the SDK calls; ML Kit response classes have no public
 * constructors, so tests fake these instead of the model.
 */
internal class GeminiMergeChoiceModel(
    private val structured: Boolean,
    private val usage: AiCoreUsageRepository,
    private val readMode: () -> AiAnalysisMode,
    private val generateText: suspend (GenerateContentRequest) -> String?,
    private val generateTyped: suspend (GenerateTypedContentRequest<EntityMergeAnswer>) -> EntityMergeAnswer?,
    private val closeModel: () -> Unit
) : MergeChoiceModel {

    override suspend fun choose(prompt: String): MergeChoice? = withContext(Dispatchers.IO) {
        if (readMode() == AiAnalysisMode.DISABLE) return@withContext null
        val request = generateContentRequest(TextPart(prompt)) { maxOutputTokens = CHOICE_MAX_OUTPUT_TOKENS }
        try {
            usage.track(AiUsageSource.NORMAL, beforeSdk = {
                if (readMode() == AiAnalysisMode.DISABLE) throw AiGenerationBlocked(null)
            }) {
                if (structured) parseMergeChoice(generateTyped(generateTypedContentRequest(request, EntityMergeAnswer::class))?.answer)
                else parseMergeChoice(generateText(request))
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    override fun close() {
        val _ = runCatching { closeModel() }
    }
}

/** Opens and checks a client for one closed choice; null when AI cannot run. The client is closed on every other path. */
internal suspend fun openMergeChoiceModel(
    readMode: () -> AiAnalysisMode,
    usage: AiCoreUsageRepository,
    openModel: () -> GenerativeModel = ::openGenerativeModel
): MergeChoiceModel? = withContext(Dispatchers.IO) {
    if (readMode() == AiAnalysisMode.DISABLE) return@withContext null
    val model = try {
        openModel()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        return@withContext null
    }
    var opened = false
    try {
        if (!AiCoreAvailability.inspect(model).isAvailable) return@withContext null
        val structured = try {
            Feature.STRUCTURED_OUTPUT in model.getAvailableFeatures()
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }
        GeminiMergeChoiceModel(
            structured = structured,
            usage = usage,
            readMode = readMode,
            generateText = { model.generateContent(it).candidates.firstOrNull()?.text },
            generateTyped = { model.generateContent(it).candidates.firstOrNull()?.response },
            closeModel = model::close
        ).also { opened = true }
    } finally {
        if (!opened) {
            val _ = runCatching { model.close() }
        }
    }
}
