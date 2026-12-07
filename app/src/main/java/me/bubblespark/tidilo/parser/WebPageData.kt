package me.bubblespark.tidilo.parser

/**
 * Metadata tags inside an HTML document.
 */
data class WebMetaTag(
    val keyType: String, // "name", "property", "http-equiv", "itemprop", "charset"
    val keyName: String, // e.g. "og:title", "description", "twitter:card"
    val content: String
)

/**
 * Content extraction result from Readability / main body parser.
 */
data class ExtractedArticle(
    val title: String?,
    val byline: String?,
    val excerpt: String?,
    val textContent: String,
    val charCount: Int
)
