package me.bubblespark.tidilo.parser

import java.io.ByteArrayInputStream
import me.bubblespark.tidilo.data.DomainIconCandidate
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** A saveable article extracted from one page fetch. */
internal data class WebArticle(
    /** Prepared fields; `url` is the resolved URL and `isPrivate` is the page's own signal, without Domain Private Policy. */
    val article: PreparedArticle,
    val classification: StandardClassification,
    /** Raw publisher keywords, unfiltered and unsplit, in [PAGE_TAG_META_KEYS] order followed by JSON-LD `keywords`. */
    val pageTagSources: List<String>,
    val appleTouchIconUrl: String?,
    val faviconUrl: String?,
    val iconCandidates: List<DomainIconCandidate>?
)

/** Acquires, parses once, prepares, and classifies an article for every ingestion path. */
internal object WebArticleExtractor {
    private const val MAX_HTML_BYTES = 2 * 1024 * 1024
    private val PAGE_TAG_META_KEYS = listOf("article:tag", "parsely-tags", "news_keywords", "keywords")

    suspend fun extract(url: String, network: ArticleNetwork): WebArticle {
        val normalized = WebPageParser.normalizeUrl(url) ?: throw IllegalArgumentException("Invalid article URL")
        val response = network.fetch(normalized)
        if (response.status != 200) throw ArticleHttpFailure(response.status)
        require(response.bytes.size <= MAX_HTML_BYTES) { "Article HTML exceeds 2 MB" }
        require(response.contentType == null || response.contentType.contains("html", ignoreCase = true)) { "Article is not HTML" }
        val charset = CHARSET_REGEX.find(response.contentType.orEmpty())?.groupValues?.get(1)
        return extractDocument(normalized, Jsoup.parse(ByteArrayInputStream(response.bytes), charset, response.url))
    }

    fun extractHtml(url: String, html: String, finalUrl: String = url): WebArticle =
        extractDocument(url, Jsoup.parse(html, finalUrl))

    fun extractDocument(
        requestedUrl: String,
        doc: Document,
        readability: (String, Document) -> ExtractedArticle? = WebPageParser::extractReadabilityArticle
    ): WebArticle {
        val finalUrl = doc.location()
        val page = WebPageParser.readPageMetadata(doc, finalUrl)
        WebPageParser.removeAdBlocks(doc)
        val article = if (doc.body().text().isBlank()) null else readability(finalUrl, doc)
        val jsoupText = WebPageParser.extractJsoupCleanText(doc)
        val body = article?.textContent?.takeIf { it.isNotBlank() } ?: jsoupText

        val resolvedUrl = page.resolvedUrl(requestedUrl, finalUrl)
        val meta = page.meta
        val prepared = preparedArticle(resolvedUrl, page.title, meta.ogpTags, meta.twitterTags, meta.standardMetaTags,
            body, page.imageBaseUrl, page.isPrivateSignal())
        if (page.isChallengePage(body)) throw ArticleAccessBlocked()
        if (prepared.bodySnippet.isBlank() && prepared.description.isBlank()) throw ArticleContentUnavailable()

        return WebArticle(
            article = prepared,
            classification = classifyStandardMetadata(resolvedUrl, requestedUrl, page.jsonLd, page.openGraphType),
            pageTagSources = pageTagSources(page),
            appleTouchIconUrl = page.appleTouchIconUrl,
            faviconUrl = page.faviconUrl,
            iconCandidates = page.iconCandidates
        )
    }

    private fun pageTagSources(page: PageMetadata): List<String> {
        val metaValues = PAGE_TAG_META_KEYS.flatMap { key ->
            page.meta.metaTags.filter { (it.keyType == "property" || it.keyType == "name") && it.keyName.equals(key, ignoreCase = true) }
                .map { it.content }
        }
        val jsonLdValues = page.jsonLdNodes.flatMap { node ->
            when (val keywords = node.opt("keywords")) {
                is String -> listOf(keywords)
                is JSONArray -> (0 until keywords.length()).mapNotNull { keywords.opt(it) as? String }
                else -> emptyList()
            }
        }
        return (metaValues + jsonLdValues).map { it.trim() }.filter { it.isNotEmpty() }
    }
}
