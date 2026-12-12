package me.bubblespark.tidilo.parser

import net.dankito.readability4j.Readability4J
import org.json.JSONTokener
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import java.net.URI
import java.net.URLDecoder

object WebPageParser {

    internal const val USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    private val AD_MARKER_REGEX = Regex(
        "(^|[\\s_-])(ad|ads|advert|advertisement|advertising|adsbygoogle)(?=$|[\\s_-])",
        RegexOption.IGNORE_CASE
    )
    private val PROTECTED_CONTENT_TAGS = setOf("html", "body", "main", "article")

    internal val REQUEST_HEADERS = mapOf(
        "Accept" to "text/html,application/xhtml+xml,application/xml;q=0.9,image/avif,image/webp,image/apng,*/*;q=0.8,application/signed-exchange;v=b3;q=0.7",
        "Accept-Language" to "ja,en-US;q=0.9,en;q=0.8",
        "sec-ch-ua" to "\"Chromium\";v=\"131\", \"Google Chrome\";v=\"131\", \"Not_A Brand\";v=\"24\"",
        "sec-ch-ua-mobile" to "?0",
        "sec-ch-ua-platform" to "\"Windows\"",
        "sec-fetch-dest" to "document",
        "sec-fetch-mode" to "navigate",
        "sec-fetch-site" to "none",
        "sec-fetch-user" to "?1",
        "upgrade-insecure-requests" to "1"
    )

    /** Non-destructive reads; run before [removeBoilerplateBlocks], Readability, or [extractJsoupCleanText] mutate [doc]. */
    internal fun readPageMetadata(doc: Document, finalUrl: String): PageMetadata {
        fun linkHref(selector: String) = doc.selectFirst(selector)?.let { link ->
            link.attr("abs:href").takeIf { it.isNotBlank() } ?: link.attr("href").takeIf { it.isNotBlank() }
        }
        return PageMetadata(
            title = doc.title().trim().takeIf { it.isNotBlank() }
                ?: doc.selectFirst("title")?.text()?.trim()?.takeIf { it.isNotBlank() },
            canonicalUrl = linkHref("link[rel=canonical]"),
            // apple-touch-icon / fluid-icon (high-resolution icon such as 180x180)
            appleTouchIconUrl = linkHref("link[rel~=(?i)apple-touch-icon]") ?: linkHref("link[rel~=(?i)fluid-icon]"),
            faviconUrl = linkHref("link[rel~=(?i)icon]"),
            meta = collectMeta(doc),
            jsonLd = parseJsonLdBlocks(doc),
            iconCandidates = me.bubblespark.tidilo.data.DomainIconResolver.parseHtml(doc, finalUrl),
            imageBaseUrl = doc.baseUri(),
            openGraphType = doc.head().selectFirst("> meta[property=og:type]")?.attr("content")?.trim(),
            // Challenge forms must be read before Readability/cleaning strips <form> and <script> nodes.
            hasChallengeMarkers = doc.selectFirst("form input[name=js_challenge], form input[name=jsc_token]") != null ||
                doc.selectFirst("form#challenge-form, #cf-challenge-running, #challenge-running") != null
        )
    }

    private fun collectMeta(doc: Document): MetaCollection {
        val metaTags = mutableListOf<WebMetaTag>()
        val ogpTags = mutableMapOf<String, String>()
        val twitterTags = mutableMapOf<String, String>()
        val standardMetaTags = mutableMapOf<String, String>()

        for (el in doc.select("meta")) {
            val name = el.attr("name").trim()
            val property = el.attr("property").trim()
            val httpEquiv = el.attr("http-equiv").trim()
            val itemprop = el.attr("itemprop").trim()
            val charset = el.attr("charset").trim()
            val content = el.attr("content").trim()

            when {
                charset.isNotBlank() -> {
                    metaTags.add(WebMetaTag(keyType = "charset", keyName = "charset", content = charset))
                }
                property.isNotBlank() -> {
                    metaTags.add(WebMetaTag(keyType = "property", keyName = property, content = content))
                    if (property.startsWith("og:", ignoreCase = true)) {
                        ogpTags[property] = content
                    } else if (property.startsWith("twitter:", ignoreCase = true)) {
                        twitterTags[property] = content
                    }
                }
                name.isNotBlank() -> {
                    metaTags.add(WebMetaTag(keyType = "name", keyName = name, content = content))
                    if (name.startsWith("twitter:", ignoreCase = true)) {
                        twitterTags[name] = content
                    } else if (name.startsWith("og:", ignoreCase = true)) {
                        ogpTags[name] = content
                    } else {
                        standardMetaTags[name.lowercase()] = content
                    }
                }
                httpEquiv.isNotBlank() -> {
                    metaTags.add(WebMetaTag(keyType = "http-equiv", keyName = httpEquiv, content = content))
                }
                itemprop.isNotBlank() -> {
                    metaTags.add(WebMetaTag(keyType = "itemprop", keyName = itemprop, content = content))
                }
            }
        }
        return MetaCollection(metaTags, ogpTags, twitterTags, standardMetaTags)
    }

    /** Parses each JSON-LD script exactly once; consumers share the parsed values. */
    private fun parseJsonLdBlocks(doc: Document): List<JsonLdBlock> =
        doc.select("script[type=application/ld+json]").mapNotNull { script ->
            val raw = script.data().trim().ifBlank { script.html().trim() }
            if (raw.isBlank()) return@mapNotNull null
            try {
                val tokens = JSONTokener(raw)
                val value = tokens.nextValue()
                JsonLdBlock(raw, value, complete = tokens.nextClean() == '\u0000', error = null)
            } catch (e: Exception) {
                JsonLdBlock(raw, null, complete = false, error = e.message)
            }
        }

    private fun isMediaWikiDocument(doc: Document): Boolean =
        doc.selectFirst("#mw-content-text, .mw-parser-output") != null ||
            doc.select("meta[name=generator]").any { it.attr("content").trim().startsWith("MediaWiki", ignoreCase = true) }

    private fun isMediaWikiBoilerplate(element: Element): Boolean =
        element.id() == "siteSub" ||
            element.hasClass("shortdescription") ||
            element.hasClass("hatnote") ||
            element.hasClass("ambox") ||
            element.classNames().any { it.startsWith("mbox-", ignoreCase = true) }

    /** Removes common ad blocks and MediaWiki boilerplate after metadata extraction, before preparing the body. Returns whether any were removed. */
    internal fun removeBoilerplateBlocks(doc: Document): Boolean {
        val mediaWiki = isMediaWikiDocument(doc)
        val removed = doc.body().select("[class], [id]")
            .filter { element ->
                element.normalName() !in PROTECTED_CONTENT_TAGS &&
                    (element.hasClass("af_box") || element.id() == "af_box" ||
                        (mediaWiki && isMediaWikiBoilerplate(element)) ||
                        AD_MARKER_REGEX.containsMatchIn(element.className()) ||
                        AD_MARKER_REGEX.containsMatchIn(element.id()))
            }
        removed.forEach { it.remove() }
        return removed.isNotEmpty()
    }

    internal fun extractReadabilityArticle(finalUrl: String, doc: Document): ExtractedArticle? =
        try {
            val readability = Readability4J(finalUrl, doc.clone())
            val article = readability.parse()
            val text = article.textContent?.trim().orEmpty()
            ExtractedArticle(
                title = article.title?.trim()?.takeIf { it.isNotBlank() },
                byline = article.byline?.trim()?.takeIf { it.isNotBlank() },
                excerpt = article.excerpt?.trim()?.takeIf { it.isNotBlank() },
                textContent = text,
                charCount = text.length
            )
        } catch (_: Exception) {
            null
        }

    /**
     * Determines whether the page itself signals Private content from R-18/adult metadata.
     * Domain Private Policy is applied by callers, not here.
     * 1. Effective title (og:title or <title>) containing adult/R-18 keywords
     * 2. Meta rating tag containing: "R-18", "R18", "18+", "RTA-5042-1996-1400-1577-RTA", "adult", "mature"
     * 3. Schema.org / JSON-LD properties:
     *    - isFamilyFriendly: false
     *    - contentRating: "R18", "R-18", "18+"
     *    - typicalAgeRange: "18+"
     */
    fun detectPrivateSignal(
        effectiveTitle: String?,
        standardMetaTags: Map<String, String>,
        metaTags: List<WebMetaTag>,
        ogpTags: Map<String, String>,
        jsonLdProperties: List<Map<String, String>>
    ): Boolean {
        // 1. Title keyword check (from og:title or title)
        if (!effectiveTitle.isNullOrBlank()) {
            val titleKeywords = listOf("R-18", "R18", "18禁", "成人向け", "成年コミック")
            if (titleKeywords.any { effectiveTitle.contains(it, ignoreCase = true) }) {
                return true
            }
        }

        // 2. Rating meta tag check
        val ratingContent = standardMetaTags["rating"]
            ?: metaTags.firstOrNull { it.keyName.equals("rating", ignoreCase = true) }?.content
            ?: ogpTags["og:rating"]
        if (!ratingContent.isNullOrBlank()) {
            val ratingKeywords = listOf("R-18", "R18", "18+", "RTA-5042-1996-1400-1577-RTA", "adult", "mature")
            if (ratingKeywords.any { ratingContent.contains(it, ignoreCase = true) }) {
                return true
            }
        }

        // 3. Schema.org / JSON-LD check
        for (properties in jsonLdProperties) {
            val isFamilyFriendly = properties["isFamilyFriendly"]
            if (isFamilyFriendly != null && isFamilyFriendly.trim().equals("false", ignoreCase = true)) {
                return true
            }

            val contentRating = properties["contentRating"]
            if (!contentRating.isNullOrBlank()) {
                val crKeywords = listOf("R18", "R-18", "18+")
                if (crKeywords.any { contentRating.contains(it, ignoreCase = true) }) {
                    return true
                }
            }

            val typicalAgeRange = properties["typicalAgeRange"]
            if (!typicalAgeRange.isNullOrBlank()) {
                if (typicalAgeRange.contains("18+", ignoreCase = true)) {
                    return true
                }
            }
        }

        return false
    }

    /**
     * Extracts main body text from Jsoup DOM after stripping boilerplate tags (navigation, ads, footer, etc.).
     */
    internal fun extractJsoupCleanText(doc: Document): String {
        return try {
            // Strip non-content elements like scripts, styles, navigation, headers, footers
            doc.select(
                "script, style, noscript, nav, header, footer, aside, form, svg, iframe, " +
                "[role=banner], [role=navigation], [role=complementary], .sidebar, .menu"
            ).remove()

            // Prefer <article> or <main> if available
            val mainEl = doc.selectFirst("article")
                ?: doc.selectFirst("main")
                ?: doc.selectFirst("[role=main]")
                ?: doc.body()

            // Join paragraphs with double newlines
            val paragraphs = mainEl.select("p, h1, h2, h3, h4, h5, h6, li, blockquote")
            if (paragraphs.isNotEmpty()) {
                paragraphs.map { it.text().trim() }
                    .filter { it.isNotBlank() }
                    .joinToString("\n\n")
            } else {
                mainEl.text().trim()
            }
        } catch (_: Exception) {
            ""
        }
    }

    internal fun normalizeUrl(raw: String): String? {
        val trimmed = raw.trim()
        if (trimmed.isBlank()) return null
        val withScheme = if (!trimmed.startsWith("http://", ignoreCase = true) &&
            !trimmed.startsWith("https://", ignoreCase = true)
        ) {
            "https://$trimmed"
        } else {
            trimmed
        }
        return try {
            val uri = URI(withScheme)
            if (uri.host.isNullOrBlank()) null else uri.toASCIIString().substringBefore('#')
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Derives the most reliable destination Web page URL from shorteners or share wrappers
     * (such as share.google, google.com/url, etc.).
     */
    fun resolveRealUrl(
        requestedUrl: String,
        finalUrl: String,
        canonicalUrl: String?,
        ogUrl: String?
    ): String {
        // 1. Use canonicalUrl with highest priority if present and not a shortener/wrapper
        if (!canonicalUrl.isNullOrBlank() && isValidHttpUrl(canonicalUrl) && !isWrapperUrl(canonicalUrl)) {
            return canonicalUrl.trim()
        }

        // 2. Use og:url if present and not a shortener/wrapper
        if (!ogUrl.isNullOrBlank() && isValidHttpUrl(ogUrl) && !isWrapperUrl(ogUrl)) {
            return ogUrl.trim()
        }

        // 3. Use Jsoup HTTP redirect target (finalUrl) if not a shortener/wrapper
        if (isValidHttpUrl(finalUrl) && !isWrapperUrl(finalUrl)) {
            return finalUrl.trim()
        }

        // 4. Check if redirect target URL is embedded in query parameters (q, url, u)
        val fromFinalQuery = extractUrlFromQuery(finalUrl)
        if (fromFinalQuery != null && !isWrapperUrl(fromFinalQuery)) {
            return fromFinalQuery
        }
        val fromReqQuery = extractUrlFromQuery(requestedUrl)
        if (fromReqQuery != null && !isWrapperUrl(fromReqQuery)) {
            return fromReqQuery
        }

        // 5. Fallback
        return if (finalUrl.isNotBlank()) finalUrl.trim() else requestedUrl.trim()
    }

    private val WRAPPER_HOSTS = setOf(
        "share.google",
        "t.co",
        "bit.ly",
        "tinyurl.com",
        "is.gd",
        "buff.ly",
        "ow.ly",
        "ift.tt",
        "goo.gl"
    )

    fun isWrapperUrl(url: String): Boolean {
        return try {
            val uri = URI(url.trim())
            val host = uri.host?.lowercase().orEmpty()
            if (host in WRAPPER_HOSTS) return true
            if (host == "google.com" || host.endsWith(".google.com")) {
                val path = uri.path?.lowercase().orEmpty()
                if (path.startsWith("/share.google") || path.startsWith("/url")) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    private fun extractUrlFromQuery(url: String): String? {
        return try {
            val uri = URI(url.trim())
            val query = uri.rawQuery ?: return null
            val pairs = query.split('&')
            for (pair in pairs) {
                val parts = pair.split('=', limit = 2)
                if (parts.size == 2) {
                    val key = parts[0]
                    if (key == "q" || key == "url" || key == "u") {
                        val decoded = runCatching { URLDecoder.decode(parts[1], "UTF-8") }.getOrNull()
                        if (!decoded.isNullOrBlank() && isValidHttpUrl(decoded)) {
                            return decoded
                        }
                    }
                }
            }
            null
        } catch (_: Exception) {
            null
        }
    }

    private fun isValidHttpUrl(url: String): Boolean {
        return try {
            val uri = URI(url.trim())
            (uri.scheme?.equals("http", ignoreCase = true) == true ||
             uri.scheme?.equals("https", ignoreCase = true) == true) &&
             !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }
}
