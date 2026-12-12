package me.bubblespark.tidilo.parser

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Structured data extracted from JSON-LD (schema.org) for the debug workbench. */
internal data class JsonLdItem(
    val rawJson: String,
    val type: String?, // e.g. "NewsArticle", "WebPage", "TechArticle"
    val context: String?,
    val headlineOrName: String?,
    val description: String?
)

/** Debug workbench snapshot of one page; ingestion reads [WebArticle] instead. */
internal data class ParsedWebPage(
    val finalUrl: String,
    val statusCode: Int,
    val htmlLang: String?,
    val title: String?,
    val canonicalUrl: String?,
    val metaTags: List<WebMetaTag>,
    val ogpTags: Map<String, String>,
    val twitterTags: Map<String, String>,
    val standardMetaTags: Map<String, String>,
    val jsonLdList: List<JsonLdItem>,
    val h1List: List<String>,
    val h2List: List<String>,
    /** Readability output before boilerplate filtering, kept for comparison with [promptBodyText]. */
    val readabilityArticle: ExtractedArticle?,
    val jsoupBodyText: String,
    /** Full filtered body (ads and MediaWiki boilerplate removed) that Direct save truncates into its snippet. */
    val promptBodyText: String,
    val fetchLatencyMs: Long,
    val parseLatencyMs: Long,
    val rawHtmlSizeBytes: Int
)

/** Inspects pages for the Debug Web Parser over the same fetch and helpers as [WebArticleExtractor]. */
internal object WebPageInspector {

    suspend fun inspect(url: String, network: ArticleNetwork): Result<ParsedWebPage> = withContext(Dispatchers.IO) {
        try {
            val start = System.currentTimeMillis()
            val fetched = WebArticleExtractor.fetchPage(url, network)
            val fetchLatency = System.currentTimeMillis() - start
            Result.success(inspectDocument(fetched.document, fetched.response.status, fetched.response.bytes.size, fetchLatency))
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun inspectHtml(url: String, html: String): ParsedWebPage =
        inspectDocument(Jsoup.parse(html, url), 200, html.toByteArray(Charsets.UTF_8).size, 0)

    private fun inspectDocument(doc: Document, statusCode: Int, rawHtmlSizeBytes: Int, fetchLatencyMs: Long): ParsedWebPage {
        val startParse = System.currentTimeMillis()
        val finalUrl = doc.location()
        val htmlLang = doc.selectFirst("html")?.let { htmlEl ->
            htmlEl.attr("lang").takeIf { it.isNotBlank() }
                ?: htmlEl.attr("xml:lang").takeIf { it.isNotBlank() }
        }
        val page = WebPageParser.readPageMetadata(doc, finalUrl)
        val jsonLdList = page.jsonLd.flatMap { block ->
            if (block.error != null) {
                listOf(JsonLdItem(rawJson = block.raw, type = "ParseError", context = null, headlineOrName = null, description = block.error))
            } else {
                jsonLdNodes(listOf(block)).map(::extractSingleJsonLd)
            }
        }
        val h1List = doc.select("h1").mapNotNull { it.text().trim().takeIf { t -> t.isNotBlank() } }
        val h2List = doc.select("h2").mapNotNull { it.text().trim().takeIf { t -> t.isNotBlank() } }

        // Keep the unfiltered extraction for comparison; production runs Readability only after boilerplate filtering.
        val readabilityArticle = WebPageParser.extractReadabilityArticle(finalUrl, doc)
        val blocksRemoved = WebPageParser.removeBoilerplateBlocks(doc)
        val cleanedArticle = when {
            doc.body().text().isBlank() -> null
            !blocksRemoved -> readabilityArticle
            else -> WebPageParser.extractReadabilityArticle(finalUrl, doc)
        }
        val jsoupBodyText = WebPageParser.extractJsoupCleanText(doc)

        return ParsedWebPage(
            finalUrl = finalUrl,
            statusCode = statusCode,
            htmlLang = htmlLang,
            title = page.title,
            canonicalUrl = page.canonicalUrl,
            metaTags = page.meta.metaTags,
            ogpTags = page.meta.ogpTags,
            twitterTags = page.meta.twitterTags,
            standardMetaTags = page.meta.standardMetaTags,
            jsonLdList = jsonLdList,
            h1List = h1List,
            h2List = h2List,
            readabilityArticle = readabilityArticle,
            jsoupBodyText = jsoupBodyText,
            promptBodyText = cleanedArticle?.textContent?.takeIf { it.isNotBlank() } ?: jsoupBodyText,
            fetchLatencyMs = fetchLatencyMs,
            parseLatencyMs = System.currentTimeMillis() - startParse,
            rawHtmlSizeBytes = rawHtmlSizeBytes
        )
    }

    private fun extractSingleJsonLd(obj: JSONObject): JsonLdItem {
        val type = when {
            obj.has("@type") -> {
                val t = obj.get("@type")
                if (t is JSONArray) {
                    (0 until t.length()).joinToString(", ") { t.optString(it) }
                } else {
                    t.toString()
                }
            }
            else -> null
        }
        val context = obj.optString("@context").takeIf { it.isNotBlank() }
        val name = obj.optString("name").takeIf { it.isNotBlank() }
            ?: obj.optString("headline").takeIf { it.isNotBlank() }
        val description = obj.optString("description").takeIf { it.isNotBlank() }

        val prettyJson = try {
            obj.toString(2)
        } catch (_: Exception) {
            obj.toString()
        }

        return JsonLdItem(
            rawJson = prettyJson,
            type = type,
            context = context,
            headlineOrName = name,
            description = description
        )
    }
}
