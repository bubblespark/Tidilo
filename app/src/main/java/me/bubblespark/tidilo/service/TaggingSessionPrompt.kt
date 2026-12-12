package me.bubblespark.tidilo.service

import com.google.mlkit.genai.schema.annotations.Generable
import com.google.mlkit.genai.schema.annotations.Guide
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.Subcategory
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

/** [prefix] is identical for every card of a session; [suffix] carries the page and its preferred spellings. */
data class TaggingPrompt(val prefix: String, val suffix: String) {
    val full: String get() = prefix + suffix
}

/** A session proposal; a null axis means the model proposed nothing usable for it. */
data class TaggingProposal(val entities: List<String>, val category: String?, val subcategory: String?) {
    companion object {
        val EMPTY = TaggingProposal(emptyList(), null, null)
    }
}

/**
 * Session prompt: entities and classification only, never a summary. [vocabulary] holds the library
 * spellings this page mentions; [structured] drops the JSON format block because the typed request adds the schema.
 */
fun buildTaggingPrompt(vocabulary: List<String>, article: PreparedArticle, structured: Boolean): TaggingPrompt {
    val prefix = buildString {
        appendLine("You are a Web Content Tagging Assistant.")
        appendLine("Classify the web page and extract entity tags.")
        appendLine()
        appendLine("[1. Category] Select EXACTLY 1 (use the exact English key):")
        appendLine("- Article: Articles, blog posts, editorials, news, technical explainers, opinions.")
        appendLine("- Media: Illustrations, artwork, photos, videos, music.")
        appendLine("- Tool: Web applications, utilities, SaaS, code repositories, productivity tools.")
        appendLine("- Commerce: E-commerce, online stores, product sales, pricing pages.")
        appendLine("- Community: Social networks, discussion forums, Q&A, online communities.")
        appendLine("- Official: Company official portals, product landing pages, corporate overviews.")
        appendLine("- Reference: Official documentation, API references, dictionaries, wikis, specifications.")
        appendLine()
        appendLine("[2. Subcategory] Select EXACTLY 1 (use the exact English key):")
        appendLine("- Tech: Software, hardware, AI, programming, IT gadgets, engineering.")
        appendLine("- Business: Startups, finance, marketing, management, careers, economy.")
        appendLine("- Society: News, politics, law, environment, culture, public affairs.")
        appendLine("- Life: Daily living, housing, health, relationships, parenting, personal finance.")
        appendLine("- Food: Recipes, cooking, restaurants, beverages, food culture.")
        appendLine("- Travel: Tourism, local guides, hotels, transport, outdoor adventures.")
        appendLine("- Game: Video games, board games, esports, game development.")
        appendLine("- Entertainment: Movies, TV, anime, manga, pop music, celebrities, humor.")
        appendLine("- Hobby: Crafts, photography, DIY, fitness, collecting, pets, cars.")
        appendLine("- Adult: NSFW or age-restricted (18+) content.")
        appendLine("- Education: Academic subjects, language learning, tutorials, courses.")
        appendLine()
        appendLine("[3. Entities] Extract 2 to 10 specific noun keywords (products, companies, technologies, titles).")
        appendLine("- Do NOT include dates, years, or temporal terms (e.g., \"2026\", \"latest\", \"today\").")
        appendLine("- Do NOT include subjective words (e.g., \"best\", \"recommended\") or generic formats (e.g., \"overview\", \"for beginners\", \"how-to\").")
        appendLine("- Do NOT include generic abstract nouns (e.g., \"settings\", \"features\", \"list\").")
        appendLine("- Keep the notation used in the content; do NOT translate or transliterate.")
        if (!structured) {
            appendLine()
            appendLine("[Output Format] Respond with ONLY a JSON object, no markdown:")
            appendLine("{\"category\": \"key\", \"subcategory\": \"key\", \"entities\": [\"entity1\", \"entity2\"]}")
        }
        appendLine()
    }
    val suffix = buildString {
        if (vocabulary.isNotEmpty()) {
            appendLine("Preferred spellings: when the page is about one of these, reuse it exactly: ${vocabulary.joinToString(", ")}")
            appendLine()
        }
        appendLine("[Web Page]")
        appendLine("URL: ${article.url}")
        appendLine("Site: ${article.siteName}")
        appendLine("Title: ${article.title}")
        appendLine("Description: ${article.description}")
        append("Content: ${article.bodySnippet}")
    }
    return TaggingPrompt(prefix, suffix)
}

/** Parses a text response; null when no JSON object can be read. */
fun parseTaggingJson(raw: String): TaggingProposal? {
    val json = GeminiTaggingService.extractJsonSubstring(raw).takeIf { it.isNotBlank() } ?: return null
    val obj = runCatching { JSONObject(json) }.getOrNull() ?: return null
    val entities = obj.optJSONArray("entities")?.let { arr -> (0 until arr.length()).map(arr::optString) }.orEmpty()
    return proposalOf(entities, obj.optString("category"), obj.optString("subcategory"))
}

fun SessionTagging.toProposal(): TaggingProposal = proposalOf(entities, category, subcategory)

private fun proposalOf(entities: List<String>, category: String, subcategory: String) = TaggingProposal(
    entities = EntityTagPolicy.filterAutomatic(entities),
    category = Category.entries.firstOrNull { it.id.equals(category.trim(), ignoreCase = true) }?.id,
    subcategory = Subcategory.entries.firstOrNull { it.id.equals(subcategory.trim(), ignoreCase = true) }?.id
)
