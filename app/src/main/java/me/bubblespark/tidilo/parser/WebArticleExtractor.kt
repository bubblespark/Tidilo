package me.bubblespark.tidilo.parser

import java.io.ByteArrayInputStream
import java.net.URI
import me.bubblespark.tidilo.data.DomainIconCandidate
import me.bubblespark.tidilo.data.PublishedDate
import org.json.JSONArray
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/** Content failure is local to one article and must not stop an unrelated AI batch. */
class ArticleContentUnavailable : IllegalArgumentException(MESSAGE) {
    companion object {
        const val MESSAGE = "Article contains no extracted content"
    }
}

/** Anti-bot or JS-challenge interstitials cannot be saved as articles. */
class ArticleAccessBlocked : IllegalArgumentException(MESSAGE) {
    companion object {
        const val MESSAGE = "Site requires interactive verification"
    }
}

/** Source-independent metadata used by both manual and feed article ingestion. */
data class PreparedArticle(
    val url: String,
    val title: String,
    val siteName: String,
    val description: String,
    val bodySnippet: String,
    val ogImageUrl: String?,
    val isPrivate: Boolean,
    val published: PublishedDate? = null
)

/** Source-independent field fallbacks shared by every acquisition path. */
internal fun preparedArticle(
    url: String,
    title: String?,
    ogpTags: Map<String, String>,
    twitterTags: Map<String, String>,
    standardMetaTags: Map<String, String>,
    body: String,
    imageBaseUrl: String,
    isPrivate: Boolean,
    preferredTitle: String? = null
): PreparedArticle {
    val host = runCatching { URI(url).host }.getOrNull().orEmpty().ifBlank { url }
    fun String?.nonblank() = this?.trim()?.takeIf { it.isNotEmpty() }
    return PreparedArticle(url,
        preferredTitle.nonblank() ?: ogpTags["og:title"].nonblank() ?: title.nonblank() ?: host,
        ogpTags["og:site_name"].nonblank() ?: host,
        ogpTags["og:description"].nonblank() ?: standardMetaTags["description"].nonblank().orEmpty(),
        body.take(800).replace("\n", " "),
        (ogpTags["og:image"].nonblank() ?: twitterTags["twitter:image"].nonblank())?.let {
            runCatching { URI(imageBaseUrl).resolve(it).toString() }.getOrNull()
        }, isPrivate)
}

/** One validated response and its decoded document. */
internal class FetchedPage(val requestedUrl: String, val response: ArticleResponse, val document: Document)

/** One raw publisher keyword value; [delimited] values hold several tags separated by commas. */
data class PageTagSource(val value: String, val delimited: Boolean)

/** A saveable article extracted from one page fetch. */
internal data class WebArticle(
    /** Prepared fields; `url` is the resolved URL and `isPrivate` is the page's own signal, without Domain Private Policy. */
    val article: PreparedArticle,
    val classification: StandardClassification,
    /** Raw publisher keywords, unfiltered and unsplit, in [PAGE_TAG_META_KEYS] order followed by JSON-LD `keywords`. */
    val pageTagSources: List<PageTagSource>,
    val appleTouchIconUrl: String?,
    val faviconUrl: String?,
    val iconCandidates: List<DomainIconCandidate>?
)

/** Acquires, parses once, prepares, and classifies an article for every ingestion path. */
internal object WebArticleExtractor {
    /** Messages of [fetchPage], stored as article errors, so the values must not change. */
    const val TOO_LARGE_MESSAGE = "Article HTML exceeds 2 MB"
    const val NOT_HTML_MESSAGE = "Article is not HTML"
    private const val MAX_HTML_BYTES = 2 * 1024 * 1024
    private val PAGE_TAG_META_KEYS = listOf("article:tag", "parsely-tags", "news_keywords", "keywords")

    suspend fun extract(url: String, network: ArticleNetwork): WebArticle =
        fetchPage(url, network).let { extractDocument(it.requestedUrl, it.document) }

    /** Normalizes, fetches, validates, and decodes once; [WebPageInspector] reuses it to see what Direct save sees. */
    suspend fun fetchPage(url: String, network: ArticleNetwork): FetchedPage {
        val normalized = WebPageParser.normalizeUrl(url) ?: throw IllegalArgumentException("Invalid article URL")
        val response = network.fetch(normalized)
        if (response.status != 200) throw ArticleHttpFailure(response.status)
        require(response.bytes.size <= MAX_HTML_BYTES) { TOO_LARGE_MESSAGE }
        require(response.contentType == null || response.contentType.contains("html", ignoreCase = true)) { NOT_HTML_MESSAGE }
        val charset = CHARSET_REGEX.find(response.contentType.orEmpty())?.groupValues?.get(1)
        return FetchedPage(normalized, response, Jsoup.parse(ByteArrayInputStream(response.bytes), charset, response.url))
    }

    fun extractHtml(url: String, html: String, finalUrl: String = url): WebArticle =
        extractDocument(url, Jsoup.parse(html, finalUrl))

    fun extractDocument(
        requestedUrl: String,
        doc: Document,
        now: Long = System.currentTimeMillis(),
        readability: (String, Document) -> ExtractedArticle? = WebPageParser::extractReadabilityArticle
    ): WebArticle {
        val finalUrl = doc.location()
        val page = WebPageParser.readPageMetadata(doc, finalUrl)
        val resolvedUrl = page.resolvedUrl(requestedUrl, finalUrl)
        val published = readPublishedDate(doc, page, resolvedUrl, now)
        WebPageParser.removeBoilerplateBlocks(doc)
        val article = if (doc.body().text().isBlank()) null else readability(finalUrl, doc)
        val body = article?.textContent?.takeIf { it.isNotBlank() } ?: WebPageParser.extractJsoupCleanText(doc)

        val meta = page.meta
        val prepared = preparedArticle(resolvedUrl, page.title, meta.ogpTags, meta.twitterTags, meta.standardMetaTags,
            body, page.imageBaseUrl, page.isPrivateSignal()).copy(published = published)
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

    private fun pageTagSources(page: PageMetadata): List<PageTagSource> {
        val metaValues = PAGE_TAG_META_KEYS.flatMap { key ->
            // article:tag declares one tag per element; the other keys hold delimited lists.
            val delimited = !key.equals("article:tag", ignoreCase = true)
            page.meta.metaTags.filter { (it.keyType == "property" || it.keyType == "name") && it.keyName.equals(key, ignoreCase = true) }
                .map { PageTagSource(it.content, delimited) }
        }
        val jsonLdValues = page.jsonLdNodes.flatMap { node ->
            when (val keywords = node.opt("keywords")) {
                is String -> listOf(PageTagSource(keywords, delimited = true))
                is JSONArray -> (0 until keywords.length()).mapNotNull { index ->
                    (keywords.opt(index) as? String)?.let { PageTagSource(it, delimited = false) }
                }
                else -> emptyList()
            }
        }
        return (metaValues + jsonLdValues).map { it.copy(value = it.value.trim()) }.filter { it.value.isNotEmpty() }
    }
}
