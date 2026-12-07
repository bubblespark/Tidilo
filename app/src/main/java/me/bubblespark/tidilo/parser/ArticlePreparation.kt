package me.bubblespark.tidilo.parser

import java.net.URI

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
    val isPrivate: Boolean
)

object ArticlePreparation {
    fun prepare(parsed: ParsedWebPage, preferredTitle: String? = null): PreparedArticle {
        require(parsed.statusCode == 200) { "Article HTTP ${parsed.statusCode}" }
        return preparedArticle(parsed.resolvedUrl, parsed.title, parsed.ogpTags, parsed.twitterTags,
            parsed.standardMetaTags, parsed.promptBodyText, parsed.imageBaseUrl, parsed.isPrivateSignal, preferredTitle)
    }

    /** Validates that the acquired page is neither an anti-bot challenge nor devoid of saveable content. */
    fun prepareForImport(parsed: ParsedWebPage, preferredTitle: String? = null): PreparedArticle {
        val prepared = prepare(parsed, preferredTitle)
        if (parsed.isChallengePage) throw ArticleAccessBlocked()
        if (prepared.bodySnippet.isBlank() && prepared.description.isBlank()) throw ArticleContentUnavailable()
        return prepared
    }
}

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
