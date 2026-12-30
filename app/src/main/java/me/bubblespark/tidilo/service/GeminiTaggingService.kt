package me.bubblespark.tidilo.service

import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerateTypedContentRequest
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import com.google.mlkit.genai.prompt.generateTypedContentRequest
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.AiUsageSource
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.openGenerativeModel
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.DomainPolicyManager
import me.bubblespark.tidilo.data.LibraryVocabulary
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.data.libraryVocabulary
import me.bubblespark.tidilo.data.selectPageTags
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import me.bubblespark.tidilo.parser.ArticleNetwork
import me.bubblespark.tidilo.parser.DirectArticleNetwork
import me.bubblespark.tidilo.parser.PreparedArticle
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.parser.WebArticleExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.net.URI

open class AiCoreExecutionException(
    val errorCode: Int,
    message: String,
    cause: Throwable? = null
) : Exception(message, cause)

internal class AiGenerationBlocked(val readiness: AiCoreReadiness?, cause: Throwable? = null) :
    Exception("Manual AI generation is unavailable", cause)

internal class AiProposalPageException(message: String, cause: Throwable? = null) : Exception(message, cause)

internal suspend fun <P, T> runWithAvailableAiCore(
    readMode: () -> AiAnalysisMode,
    openModel: () -> GenerativeModel,
    prepare: suspend () -> P,
    infer: suspend (GenerativeModel, P) -> T
): Pair<P, T> {
    suspend fun ensureActiveAndEnabled() {
        currentCoroutineContext().ensureActive()
        if (readMode() == AiAnalysisMode.DISABLE) throw AiGenerationBlocked(null)
    }

    suspend fun requireAvailable(model: GenerativeModel) {
        ensureActiveAndEnabled()
        val readiness = AiCoreAvailability.inspect(model)
        ensureActiveAndEnabled()
        if (!readiness.isAvailable) throw AiGenerationBlocked(readiness)
    }

    ensureActiveAndEnabled()
    withManualAiCoreClient(openModel) { model -> requireAvailable(model) }

    ensureActiveAndEnabled()
    val input = prepare()
    ensureActiveAndEnabled()

    return withManualAiCoreClient(openModel) { model ->
        requireAvailable(model)
        try {
            input to infer(model, input)
        } catch (e: CancellationException) {
            throw e
        } catch (e: AiGenerationBlocked) {
            throw e
        } catch (e: Exception) {
            val mapped = GeminiTaggingService.mapInferenceException(e)
            when (mapped.errorCode) {
                GenAiException.ErrorCode.NOT_AVAILABLE,
                GenAiException.ErrorCode.NEEDS_SYSTEM_UPDATE,
                GenAiException.ErrorCode.AICORE_INCOMPATIBLE ->
                    throw AiGenerationBlocked(AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE), e)
                else -> throw mapped
            }
        }
    }
}

private suspend fun <T> withManualAiCoreClient(
    openModel: () -> GenerativeModel,
    block: suspend (GenerativeModel) -> T
): T {
    val model = try {
        openModel()
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        throw AiGenerationBlocked(AiCoreReadiness.Failed, e)
    }
    try {
        return block(model)
    } finally {
        val _ = runCatching { model.close() }
    }
}

/** One proposed keyword in the spelling a write would store. [inText] is false when the page does not mention it. */
data class ProposedKeyword(val value: String, val inText: Boolean)

/** What Detail AI review proposes. A null field is "no proposal" and keeps the stored value. */
data class TaggingResult(
    val summary: String?,
    val category: String?,
    val subcategory: String?,
    val keywords: List<ProposedKeyword> = emptyList(),
    /** Selected page tags of the reviewed page; written as entity candidates only when the review is applied. */
    val pageTags: List<String> = emptyList()
)

/**
 * Gives each of [proposed] its library spelling from [spellings] and merges those that name one entity. [inText] holds
 * the keys of the proposed words themselves, so a page that only says an alias still counts. Both are keyed by skeleton.
 */
internal fun resolveKeywords(proposed: List<String>, inText: Set<String>, spellings: Map<String, String>): List<ProposedKeyword> {
    fun spelling(word: String) = spellings[entitySkeletonKey(word)] ?: word
    return proposed.groupBy { entitySkeletonKey(spelling(it)) }.values.map { words ->
        ProposedKeyword(spelling(words.first()), inText = words.any { entitySkeletonKey(it) in inText })
    }
}

internal const val DETAIL_MAX_OUTPUT_TOKENS = 256

/**
 * One inference for Detail AI review, without retry; null when the response cannot be parsed. [generateText] and
 * [generateTyped] are the SDK calls; ML Kit response classes have no public constructors, so tests fake these instead
 * of the model.
 */
internal suspend fun requestDetailTagging(
    prompt: String,
    structured: Boolean,
    generateText: suspend (GenerateContentRequest) -> String?,
    generateTyped: suspend (GenerateTypedContentRequest<DetailTagging>) -> DetailTagging?
): TaggingProposal? {
    val request = generateContentRequest(TextPart(prompt)) { maxOutputTokens = DETAIL_MAX_OUTPUT_TOKENS }
    return if (structured) generateTyped(generateTypedContentRequest(request, DetailTagging::class))?.toProposal()
    else generateText(request)?.let(::parseTaggingJson)
}

/** A failed lookup means no. */
internal suspend fun GenerativeModel.supportsStructuredOutput(): Boolean = try {
    Feature.STRUCTURED_OUTPUT in getAvailableFeatures()
} catch (e: CancellationException) {
    throw e
} catch (_: Exception) {
    false
}

object GeminiTaggingService {

    internal data class ProposalInput(val page: WebArticle, val vocabulary: LibraryVocabulary)

    /** Acquires the page the way Direct save does and maps every page failure to [AiProposalPageException]. */
    internal suspend fun prepareProposal(
        url: String,
        network: ArticleNetwork,
        vocabulary: suspend () -> LibraryVocabulary
    ): ProposalInput {
        val page = try {
            WebArticleExtractor.extract(url, network)
        } catch (e: CancellationException) {
            throw e
        } catch (e: ArticleHttpFailure) {
            throw AiProposalPageException("HTTP error ${e.code}", e)
        } catch (e: IllegalArgumentException) {
            throw AiProposalPageException(e.message ?: "Could not extract page content", e)
        } catch (e: Exception) {
            throw AiProposalPageException("Could not fetch the bookmark page", e)
        }
        return ProposalInput(page, vocabulary())
    }

    /**
     * Fetches the page and generates a summary and tag proposal using Gemini Nano without writing to the Library.
     */
    suspend fun generateProposal(
        url: String,
        language: AppLanguage
    ): Result<TaggingResult> = withContext(Dispatchers.IO) {
        runCatching {
            val readMode = { AppConfig.aiAnalysisMode.value }
            val (input, proposal) = runWithAvailableAiCore(
                readMode = readMode,
                openModel = ::openGenerativeModel,
                prepare = {
                    prepareProposal(url, DirectArticleNetwork.shared(TidiloApplication.instance)) {
                        AppDatabase.getInstance(TidiloApplication.instance).entityMergeDao()
                            .libraryVocabulary(AppConfig.isPrivateContentVisible.value)
                    }
                }
            ) { model, prepared ->
                runNanoInference(model, prepared, language, readMode)
            }
            val page = input.page
            val realUrl = page.article.url

            // Domain registration and icon check
            val domain = DomainIconManager.extractDomain(realUrl)
            DomainPolicyManager.registerDomain(domain, false, publisherSiteName(page.article).orEmpty())

            if (domain != null && !DomainIconManager.hasIcon(TidiloApplication.instance, domain)) {
                DomainIconManager.fetchAndSaveDomainIcon(
                    context = TidiloApplication.instance,
                    url = realUrl,
                    appleTouchIconUrl = page.appleTouchIconUrl,
                    faviconUrl = page.faviconUrl,
                    knownCandidates = page.iconCandidates
                )
            }

            proposalResult(input, proposal, BookmarkRepository.getInstance().canonicalSpellings(proposal.entities))
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** Marks the proposed entities found in the text the model read, drops ungrounded prompt examples, and adds page tags. */
    internal fun proposalResult(input: ProposalInput, proposal: TaggingProposal, spellings: Map<String, String>): TaggingResult {
        val grounded = input.vocabulary.keysIn(input.page.article, proposal.entities)
        return TaggingResult(
            summary = proposal.summary,
            category = proposal.category,
            subcategory = proposal.subcategory,
            keywords = resolveKeywords(dropUngroundedPromptExamples(proposal.entities, grounded), grounded, spellings),
            pageTags = selectPageTags(input.page.pageTagSources)
        )
    }

    /** `og:site_name`, without the host fallback that [PreparedArticle.siteName] applies. */
    // shortcut: an og:site_name equal to the host reads as absent; upgrade if WebArticle exposes raw OG tags.
    internal fun publisherSiteName(article: PreparedArticle): String? =
        article.siteName.takeUnless { it == extractHost(article.url) }

    /** Executes AICore Gemini Nano inference. An unreadable response throws after the SDK call is accounted for. */
    private suspend fun runNanoInference(
        model: GenerativeModel,
        input: ProposalInput,
        language: AppLanguage,
        readMode: () -> AiAnalysisMode
    ): TaggingProposal {
        val article = input.page.article
        val structured = model.supportsStructuredOutput()
        val prompt = buildTaggingPrompt(input.vocabulary.spellingsIn(article), article, structured, language)
        return AiCoreUsageRepository.getInstance(TidiloApplication.instance).track(
            AiUsageSource.NORMAL,
            beforeSdk = { if (readMode() == AiAnalysisMode.DISABLE) throw AiGenerationBlocked(null) }
        ) {
            requestDetailTagging(
                prompt, structured,
                generateText = { model.generateContent(it).candidates.firstOrNull()?.text },
                generateTyped = { model.generateContent(it).candidates.firstOrNull()?.response }
            )
        } ?: throw IllegalStateException("The model response could not be parsed")
    }

    /**
     * Extracts the JSON substring between the first '{' and the last '}'.
     */
    internal fun extractJsonSubstring(text: String): String {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start != -1 && end != -1 && end > start) {
            text.substring(start, end + 1)
        } else {
            ""
        }
    }

    private fun extractHost(url: String): String {
        return runCatching { URI(url).host ?: url }.getOrDefault(url)
    }

    /**
     * Maps low-level AI inference exceptions into AiCoreExecutionException preserving specific error codes.
     */
    fun mapInferenceException(e: Exception): AiCoreExecutionException {
        val errorCode = when (e) {
            is GenAiException -> e.errorCode
            is AiCoreExecutionException -> e.errorCode
            else -> when (val cause = e.cause) {
                is GenAiException -> cause.errorCode
                is AiCoreExecutionException -> cause.errorCode
                else -> null
            }
        }
        val msg = e.message.orEmpty()
        val friendlyMessage = when (errorCode) {
            GenAiException.ErrorCode.BUSY -> "AICore Rate Limit Exceeded: System service temporarily busy"
            GenAiException.ErrorCode.PER_APP_BATTERY_USE_QUOTA_EXCEEDED -> "AICore battery use quota exceeded (code 27)"
            GenAiException.ErrorCode.BACKGROUND_USE_BLOCKED -> "AICore background use blocked (code 30)"
            else -> if (msg.contains("RESOURCE_EXHAUSTED", ignoreCase = true) || msg.contains("rate limit", ignoreCase = true)) {
                "AICore Rate Limit Exceeded: System service temporarily busy"
            } else if (msg.contains("UNAVAILABLE", ignoreCase = true)) {
                "AICore Service Unavailable on device"
            } else {
                "AICore Inference Failed: ${e.message ?: e.javaClass.simpleName}"
            }
        }
        return AiCoreExecutionException(
            errorCode = errorCode ?: GenAiException.ErrorCode.UNKNOWN,
            message = friendlyMessage,
            cause = e
        )
    }
}
