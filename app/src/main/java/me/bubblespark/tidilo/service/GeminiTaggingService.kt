package me.bubblespark.tidilo.service

import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.AiUsageSource
import me.bubblespark.tidilo.TidiloApplication
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.DomainIconManager
import me.bubblespark.tidilo.data.DomainPolicyManager
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import me.bubblespark.tidilo.parser.ArticleNetwork
import me.bubblespark.tidilo.parser.DirectArticleNetwork
import me.bubblespark.tidilo.parser.PreparedArticle
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.parser.WebArticleExtractor
import me.bubblespark.tidilo.ui.screens.library.Tag
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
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

data class TaggingResult(
    val title: String,
    val summary: String,
    val category: String,
    val subcategory: String,
    val entities: List<String>,
    val rawAiOutput: String? = null
)

object GeminiTaggingService {

    internal data class ProposalInput(val page: WebArticle, val prompt: String)

    /** Acquires the page the way Direct save does and maps every page failure to [AiProposalPageException]. */
    internal suspend fun prepareProposal(url: String, language: AppLanguage, network: ArticleNetwork): ProposalInput {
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
        return ProposalInput(page, buildPrompt(url = page.article.url, article = page.article, language = language))
    }

    /**
     * Parses the URL and generates summary and tag proposal using Gemini Nano without adding to Library.
     */
    suspend fun generateProposal(
        url: String,
        language: AppLanguage,
        preferredTitle: String? = null
    ): Result<TaggingResult> = withContext(Dispatchers.IO) {
        runCatching {
            val readMode = { AppConfig.aiAnalysisMode.value }
            val (input, aiOutput) = runWithAvailableAiCore(
                readMode = readMode,
                openModel = { Generation.getClient() },
                prepare = {
                    prepareProposal(url, language, DirectArticleNetwork.shared(TidiloApplication.instance))
                }
            ) { model, prepared ->
                runNanoInference(model, prepared.prompt, readMode)
            }
            val page = input.page
            val realUrl = page.article.url

            val result = parseAiResponse(aiOutput, proposalTitle(page.article, preferredTitle), page.article)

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

            result
        }.onFailure { if (it is CancellationException) throw it }
    }

    /** The page's own title first, then the saved bookmark title, then the host. */
    internal fun proposalTitle(article: PreparedArticle, preferredTitle: String?): String {
        val host = extractHost(article.url)
        return article.title.takeUnless { it == host }
            ?: preferredTitle?.trim()?.takeIf { it.isNotBlank() && !isRawUrlOrHost(it, article.url) }
            ?: article.title
    }

    /** `og:site_name`, without the host fallback that [PreparedArticle.siteName] applies. */
    // shortcut: an og:site_name equal to the host reads as absent; upgrade if WebArticle exposes raw OG tags.
    internal fun publisherSiteName(article: PreparedArticle): String? =
        article.siteName.takeUnless { it == extractHost(article.url) }

    private fun isRawUrlOrHost(title: String, url: String): Boolean {
        return title.equals(url, ignoreCase = true) ||
                title.equals(extractHost(url), ignoreCase = true) ||
                title.startsWith("http://", ignoreCase = true) ||
                title.startsWith("https://", ignoreCase = true)
    }

    /**
     * Constructs the prompt payload sent to Gemini Nano from an extracted article.
     */
    fun buildPrompt(
        url: String,
        article: PreparedArticle?,
        language: AppLanguage
    ): String {
        return buildPromptWithSnippets(
            url = article?.url ?: url,
            siteName = article?.siteName ?: extractHost(url),
            title = article?.title ?: extractHost(url),
            description = article?.description.orEmpty(),
            bodySnippet = article?.bodySnippet.orEmpty(),
            language = language
        )
    }

    /**
     * Constructs the prompt payload directly from raw snippet values without needing a ParsedWebPage instance.
     */
    fun buildPromptWithSnippets(
        url: String,
        siteName: String,
        title: String,
        description: String,
        bodySnippet: String,
        language: AppLanguage
    ): String {
        val summaryInstruction = if (language.isJapanese) {
            """
            - Language: Japanese.
            - Length: One or two concise sentences (approximately 50-100 characters).
            - Focus on what this web page introduces, explains, or provides, NOT the dictionary definition of the subject.
            - State objective facts; do NOT include promotional hype, sales talk, or subjective opinions.
            """.trimIndent()
        } else {
            """
            - Language: English.
            - Length: One or two concise sentences (under 200 characters, approx. 15-40 words).
            - Focus on what this web page introduces, explains, or provides, NOT the dictionary definition of the subject.
            - State objective facts; do NOT include promotional hype, sales talk, or subjective opinions.
            """.trimIndent()
        }

        return """
        You are a Web Content Tagging and Categorization Assistant.
        Analyze the provided web page information, write a one- or two-sentence summary, accurately classify categories, extract entity tags, and respond with ONLY a pure JSON string.

        [1. Summary Rules]
        $summaryInstruction

        [2. Category Guidelines]
        Select EXACTLY 1 most suitable category from the following 7 choices (use exact English key):
        - Article: Articles, blog posts, editorials, news, technical explainers, opinions.
        - Media: Illustrations, artwork, photos, videos, music (e.g., Pixiv, YouTube, portfolios).
        - Tool: Web applications, utilities, SaaS, code repositories, productivity tools (e.g., GitHub, Figma, online tools).
        - Commerce: E-commerce, online stores, product sales, pricing pages (e.g., Amazon, shopping sites).
        - Community: Social networks, discussion forums, Q&A, online communities (e.g., X/Twitter, Reddit, Discord).
        - Official: Company official portals, product landing pages, corporate overviews.
        - Reference: Official documentation, API references, dictionaries, wikis, specifications (e.g., MDN, Android Docs, Wikipedia).

        [3. Subcategory Rules]
        Select EXACTLY 1 most relevant subcategory from the following 11 choices (use exact English key):
        - Tech: Software, hardware, AI, programming, IT gadgets, engineering, internet infrastructure.
        - Business: Startups, finance, marketing, corporate management, careers, economy, B2B services.
        - Society: News, politics, law, environmental issues, social phenomena, culture, public affairs.
        - Life: Daily living, housing, health, wellness, relationships, parenting, personal finance, self-care.
        - Food: Recipes, cooking, restaurants, gourmet reviews, beverages, food culture, dining guides.
        - Travel: Tourism, local guides, hotels, transport, outdoor adventures, destination tips, sightseeing.
        - Game: Video games, board games, esports, gameplay guides, gaming news, game development.
        - Entertainment: Movies, TV shows, anime, manga, pop music, celebrity news, theater, humor.
        - Hobby: Crafts, photography, DIY, fitness, collecting, pet care, cars, personal creative pursuits.
        - Adult: NSFW content, pornography, mature dating services, erotic illustrations, age-restricted themes (18+).
        - Education: Academic subjects, language learning, tutorials, study resources, qualifications, courses.

        [4. Entities Tag Rules]
        - Extract between 2 to 10 specific noun keywords (e.g., tool/product names, company/brand names, technologies, creative work titles).
        - STRICTLY PROHIBIT the following noise expressions:
          * Dates, years, and temporal terms (e.g., "2026", "2025", "latest", "October", "spring", "today").
          * Subjective or exaggerated words (e.g., "best", "greatest", "ultimate", "recommended", "useful").
          * Ambiguous modifiers, annotations, or generic formats (e.g., "guide (latest)", "summary", "for beginners", "how-to", "tutorial").
          * Generic abstract nouns (e.g., "settings", "features", "methods", "list").
        - Keep the original or canonical notation as used in the content (e.g., keep "Android" as "Android", do NOT transliterate into Katakana "アンドロイド", and keep Japanese terms like "イラスト" in Japanese). Do NOT force translation.

        [Output Format]
        Respond with ONLY a valid JSON object. Do not include any explanations, markdown code blocks (such as ```json), or backticks.
        {
          "summary": "one- or two-sentence summary",
          "category": "One of the 7 Category keys",
          "subcategory": "One of the 11 Subcategory keys",
          "entities": ["entity1", "entity2", "entity3"]
        }

        [Input Web Page Info]
        URL: $url
        Site: $siteName
        Title: $title
        Description: $description
        Content: $bodySnippet
        """.trimIndent()
    }

    /**
     * Executes AICore Gemini Nano inference.
     */
    private suspend fun runNanoInference(
        model: GenerativeModel,
        prompt: String,
        readMode: () -> AiAnalysisMode
    ): String {
        val request = generateContentRequest(TextPart(prompt)) {
            // Set max output tokens to 256, sufficient for concise summary and JSON
            maxOutputTokens = 256
        }
        val response = AiCoreUsageRepository.getInstance(TidiloApplication.instance).track(
            AiUsageSource.NORMAL,
            beforeSdk = { if (readMode() == AiAnalysisMode.DISABLE) throw AiGenerationBlocked(null) }
        ) {
            model.generateContent(request)
        }
        return response.candidates.firstOrNull()?.text?.trim().orEmpty()
    }

    /**
     * Parses JSON from AI response text and safely extracts TaggingResult.
     */
    fun parseAiResponse(
        rawOutput: String,
        fallbackTitle: String,
        article: PreparedArticle?,
        fallbackDescription: String? = null
    ): TaggingResult {
        val cleanJson = extractJsonSubstring(rawOutput)

        if (cleanJson.isNotBlank()) {
            try {
                val json = JSONObject(cleanJson)
                val summary = json.optString("summary").trim().ifBlank {
                    article?.description?.takeIf { it.isNotBlank() }
                        ?: fallbackDescription?.takeIf { it.isNotBlank() }
                        ?: fallbackTitle
                }

                val rawCategory = json.optString("category").trim()
                val validCategory = validateCategory(rawCategory)

                val rawSubcategory = json.optString("subcategory").trim()
                val validSubcategory = validateSubcategory(rawSubcategory)

                val entitiesList = mutableListOf<String>()
                json.optJSONArray("entities")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val entity = arr.optString(i).trim().removePrefix("#").trim()
                        if (entity.isNotBlank() && isCleanEntity(entity)) {
                            entitiesList.add(entity)
                        }
                    }
                }

                // Adjust entities list to a bounded range (maximum 10)
                val safeEntities = entitiesList.filter { me.bubblespark.tidilo.data.entitySkeletonKey(it).isNotEmpty() }
                    .distinctBy { me.bubblespark.tidilo.data.entitySkeletonKey(it) }.take(Tag.MAX_ENTITIES)

                return TaggingResult(
                    title = fallbackTitle,
                    summary = summary,
                    category = validCategory,
                    subcategory = validSubcategory,
                    entities = safeEntities,
                    rawAiOutput = rawOutput
                )
            } catch (_: Exception) {
                // Fallback on JSON parsing failure
            }
        }

        // Fallback
        val fallbackSummary = article?.description?.takeIf { it.isNotBlank() }
            ?: fallbackDescription?.takeIf { it.isNotBlank() }
            ?: fallbackTitle

        return TaggingResult(
            title = fallbackTitle,
            summary = fallbackSummary,
            category = Category.entries.first().id,
            subcategory = Subcategory.entries.first().id,
            entities = listOfNotNull(me.bubblespark.tidilo.data.EntityTagPolicy.clean(article?.let(::publisherSiteName))),
            rawAiOutput = rawOutput
        )
    }

    /**
     * Extracts the JSON substring between the first '{' and the last '}'.
     */
    private fun extractJsonSubstring(text: String): String {
        val start = text.indexOf('{')
        val end = text.lastIndexOf('}')
        return if (start != -1 && end != -1 && end > start) {
            text.substring(start, end + 1)
        } else {
            ""
        }
    }

    private fun validateCategory(input: String): String {
        return Category.entries.firstOrNull { it.id.equals(input, ignoreCase = true) }?.id
            ?: Category.entries.first().id
    }

    private fun validateSubcategory(input: String): String {
        return Subcategory.entries.firstOrNull { it.id.equals(input, ignoreCase = true) }?.id
            ?: Subcategory.entries.first().id
    }

    private fun isCleanEntity(entity: String): Boolean {
        // Lightweight guard against generic noise words (years, buzzwords, list headers, etc.)
        val lower = entity.lowercase()
        val prohibited = listOf("2024", "2025", "2026", "2027", "latest", "最新", "最強", "まとめ", "入門", "おすすめ", "guide")
        return prohibited.none { lower.contains(it) }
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
