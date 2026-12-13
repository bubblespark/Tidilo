package me.bubblespark.tidilo.service

import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.data.entitySkeletonKey
import me.bubblespark.tidilo.parser.PreparedArticle
import org.json.JSONObject

/** Structured Output result of one Tagging Session card. Kept by R8 (see proguard-rules.pro). */
@Generable("Entity tags and classification of one web page")
data class SessionTagging(
    @Guide(description = "2 to 10 specific noun keywords from the page", maxItems = 10)
    val entities: List<String> = emptyList(),
    @Guide(
        description = "The single most suitable category",
        enumValues = ["Article", "Media", "Tool", "Commerce", "Community", "Official", "Reference"]
    )
    val category: String = "",
    @Guide(
        description = "The single most relevant subcategory",
        enumValues = ["Tech", "Business", "Society", "Life", "Food", "Travel", "Game", "Entertainment",
            "Hobby", "Adult", "Education"]
    )
    val subcategory: String = ""
)

/**
 * Structured Output result of one Detail AI review: [SessionTagging] plus a summary. The summary comes last, because
 * generating it first makes the model pad the entity list with words that are not on the page. Kept by R8 (see
 * proguard-rules.pro).
 */
@Generable("Summary, entity tags, and classification of one web page")
data class DetailTagging(
    @Guide(description = "2 to 10 specific noun keywords from the page", maxItems = 10)
    val entities: List<String> = emptyList(),
    @Guide(
        description = "The single most suitable category",
        enumValues = ["Article", "Media", "Tool", "Commerce", "Community", "Official", "Reference"]
    )
    val category: String = "",
    @Guide(
        description = "The single most relevant subcategory",
        enumValues = ["Tech", "Business", "Society", "Life", "Food", "Travel", "Game", "Entertainment",
            "Hobby", "Adult", "Education"]
    )
    val subcategory: String = "",
    @Guide(description = "One- or two-sentence summary of the page")
    val summary: String = ""
)

/** [prefix] is identical for every page of one caller; [suffix] carries the page and its preferred spellings. */
data class TaggingPrompt(val prefix: String, val suffix: String) {
    val full: String get() = prefix + suffix
}

/** One parsed response; a null axis or summary means the model proposed nothing usable for it. */
data class TaggingProposal(
    val entities: List<String>,
    val category: String?,
    val subcategory: String?,
    val summary: String? = null
) {
    companion object {
        val EMPTY = TaggingProposal(emptyList(), null, null)
    }
}

private val CLASSIFICATION_AND_ENTITY_RULES = """
[Category Guidelines]
Select EXACTLY 1 most suitable category from the following 7 choices (use exact English key):
- Article: Articles, blog posts, editorials, news, technical explainers, opinions.
- Media: Illustrations, artwork, photos, videos, music (e.g., Pixiv, YouTube, portfolios).
- Tool: Web applications, utilities, SaaS, code repositories, productivity tools (e.g., GitHub, Figma, online tools).
- Commerce: E-commerce, online stores, product sales, pricing pages (e.g., Amazon, shopping sites).
- Community: Social networks, discussion forums, Q&A, online communities (e.g., X/Twitter, Reddit, Discord).
- Official: Company official portals, product landing pages, corporate overviews.
- Reference: Official documentation, API references, dictionaries, wikis, specifications (e.g., MDN, Android Docs, Wikipedia).

[Subcategory Rules]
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

[Entities Tag Rules]
- Extract between 2 to 10 specific noun keywords (e.g., tool/product names, company/brand names, technologies, creative work titles).
- Copy each keyword exactly as it is written in the page. Do NOT combine, shorten, or invent names. Fewer than 10 is fine.
- STRICTLY PROHIBIT the following noise expressions:
  * Dates, years, and temporal terms (e.g., "2026", "2025", "latest", "October", "spring", "today").
  * Subjective or exaggerated words (e.g., "best", "greatest", "ultimate", "recommended", "useful").
  * Ambiguous modifiers, annotations, or generic formats (e.g., "guide (latest)", "summary", "for beginners", "how-to", "tutorial").
  * Generic abstract nouns (e.g., "settings", "features", "methods", "list").
- Keep the original or canonical notation as used in the content (e.g., keep "Android" as "Android", do NOT transliterate into Katakana "アンドロイド", and keep Japanese terms like "イラスト" in Japanese). Do NOT force translation.
""".trim()

/** Example names from `[Category Guidelines]`, dropped unless the text the model read mentions them. */
private val CATEGORY_EXAMPLE_KEYS = listOf(
    "Pixiv", "YouTube", "GitHub", "Figma", "Amazon", "X/Twitter", "X", "Twitter", "Reddit", "Discord",
    "MDN", "Android Docs", "Wikipedia"
).mapTo(HashSet(), ::entitySkeletonKey)

/** Drops prompt category-guideline example names from [entities] when their skeleton key is absent from [grounded]. */
internal fun dropUngroundedPromptExamples(entities: List<String>, grounded: Set<String>): List<String> =
    entities.filterNot { entitySkeletonKey(it).let { key -> key in CATEGORY_EXAMPLE_KEYS && key !in grounded } }

private val AppLanguage.promptName: String get() = if (isJapanese) "Japanese" else "English"

private fun summaryRules(language: AppLanguage): String {
    val length = if (language.isJapanese) "approximately 50-100 characters" else "under 200 characters, approx. 15-40 words"
    return """
        [Summary Rules]
        - Language: ${language.promptName}.
        - Length: One or two concise sentences ($length).
        - Focus on what this web page introduces, explains, or provides, NOT the dictionary definition of the subject.
        - State objective facts; do NOT include promotional hype, sales talk, or subjective opinions.
    """.trimIndent()
}

/**
 * The tagging prompt of Detail AI review and Tagging Sessions. [vocabulary] holds the library spellings this page
 * mentions; [structured] drops the JSON format block because the typed request adds the schema. Only Detail passes
 * [summaryLanguage], which adds the summary section.
 */
fun buildTaggingPrompt(
    vocabulary: List<String>,
    article: PreparedArticle,
    structured: Boolean,
    summaryLanguage: AppLanguage? = null
): TaggingPrompt {
    val prefix = buildString {
        appendLine("You are a Web Content Tagging and Categorization Assistant.")
        append("Analyze the provided web page information, ")
        if (summaryLanguage != null) append("write a one- or two-sentence summary, ")
        appendLine("accurately classify categories, and extract entity tags.")
        appendLine()
        if (summaryLanguage != null) {
            appendLine(summaryRules(summaryLanguage))
            appendLine()
        }
        appendLine(CLASSIFICATION_AND_ENTITY_RULES)
        if (!structured) {
            appendLine()
            appendLine("[Output Format]")
            appendLine("Respond with ONLY a valid JSON object. Do not include any explanations, markdown code blocks (such as ```json), or backticks.")
            appendLine("{")
            appendLine("  \"category\": \"One of the 7 Category keys\",")
            appendLine("  \"subcategory\": \"One of the 11 Subcategory keys\",")
            appendLine("  \"entities\": [\"entity1\", \"entity2\", \"entity3\"]" + if (summaryLanguage != null) "," else "")
            if (summaryLanguage != null) appendLine("  \"summary\": \"one- or two-sentence summary\"")
            appendLine("}")
        }
        appendLine()
    }
    val suffix = buildString {
        if (vocabulary.isNotEmpty()) {
            appendLine("Preferred spellings: these keywords occur in the page. Put every one that is a subject of the page first, spelled exactly like this: ${vocabulary.joinToString(", ")}")
            appendLine()
        }
        appendLine("[Web Page]")
        appendLine("URL: ${article.url}")
        appendLine("Site: ${article.siteName}")
        appendLine("Title: ${article.title}")
        appendLine("Description: ${article.description}")
        append("Content: ${article.bodySnippet}")
        // Repeated after the page: the summary is written last, and otherwise follows the page's language more often.
        if (summaryLanguage != null) {
            append("\n\nWrite the summary in ${summaryLanguage.promptName}, even if the page is in another language. ")
            append("Keep the keywords as they are written in the page.")
        }
    }
    return TaggingPrompt(prefix, suffix)
}

/** Parses a text response; null when no JSON object can be read. */
fun parseTaggingJson(raw: String): TaggingProposal? {
    val json = GeminiTaggingService.extractJsonSubstring(raw).takeIf { it.isNotBlank() } ?: return null
    val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val entities = obj.optJSONArray("entities")?.let { arr -> (0 until arr.length()).map(arr::optString) }.orEmpty()
    return proposalOf(entities, obj.optString("category"), obj.optString("subcategory"),
        if (obj.isNull("summary")) "" else obj.optString("summary"))
}

fun SessionTagging.toProposal(): TaggingProposal = proposalOf(entities, category, subcategory)

fun DetailTagging.toProposal(): TaggingProposal = proposalOf(entities, category, subcategory, summary)

private fun proposalOf(entities: List<String>, category: String, subcategory: String, summary: String = "") = TaggingProposal(
    // The model sometimes returns a list as one keyword: `Linux」「macOS」「FreeBSD`.
    entities = EntityTagPolicy.filterAutomatic(entities.flatMap { it.removeSurrounding("「", "」").split("」「") }),
    category = Category.entries.firstOrNull { it.id.equals(category.trim(), ignoreCase = true) }?.id,
    subcategory = Subcategory.entries.firstOrNull { it.id.equals(subcategory.trim(), ignoreCase = true) }?.id,
    summary = summary.trim().ifBlank { null }
)
