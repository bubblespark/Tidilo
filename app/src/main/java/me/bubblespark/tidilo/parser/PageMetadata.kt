package me.bubblespark.tidilo.parser

import me.bubblespark.tidilo.data.DomainIconCandidate
import org.json.JSONArray
import org.json.JSONObject

/** Meta tags grouped the way metadata, Private detection, and page tags read them. */
internal class MetaCollection(
    val metaTags: List<WebMetaTag>,
    val ogpTags: Map<String, String>,
    val twitterTags: Map<String, String>,
    val standardMetaTags: Map<String, String>
)

/**
 * One JSON-LD script parsed once. [complete] is false when text follows the JSON value;
 * standard classification ignores such blocks while metadata signals still read them.
 */
internal class JsonLdBlock(val raw: String, val value: Any?, val complete: Boolean, val error: String?)

/** Non-destructive reads of a parsed document, shared by the article extractor and the debug parser. */
internal class PageMetadata(
    val title: String?,
    val canonicalUrl: String?,
    val appleTouchIconUrl: String?,
    val faviconUrl: String?,
    val meta: MetaCollection,
    val jsonLd: List<JsonLdBlock>,
    val iconCandidates: List<DomainIconCandidate>?,
    val imageBaseUrl: String,
    val openGraphType: String?,
    val hasChallengeMarkers: Boolean
) {
    val jsonLdNodes: List<JSONObject> by lazy { jsonLdNodes(jsonLd) }

    fun resolvedUrl(requestedUrl: String, finalUrl: String): String = WebPageParser.resolveRealUrl(
        requestedUrl = requestedUrl,
        finalUrl = finalUrl,
        canonicalUrl = canonicalUrl,
        ogUrl = meta.ogpTags["og:url"]
    )

    fun isPrivateSignal(): Boolean = WebPageParser.detectPrivateSignal(
        effectiveTitle = meta.ogpTags["og:title"]?.trim()?.takeIf { it.isNotBlank() } ?: title,
        standardMetaTags = meta.standardMetaTags,
        metaTags = meta.metaTags,
        ogpTags = meta.ogpTags,
        jsonLdProperties = jsonLdNodes.map(::scalarProperties)
    )

    fun isChallengePage(body: String): Boolean {
        val hasArticleMetadata = meta.ogpTags["og:description"]?.isNotBlank() == true ||
            meta.standardMetaTags["description"]?.isNotBlank() == true ||
            jsonLdNodes.any { it.has("@type") }
        val hasMetaRefresh = meta.metaTags.any { it.keyType == "http-equiv" && it.keyName.equals("refresh", ignoreCase = true) }
        // Bot-check interstitial (e.g. support.mozilla.org) with a fixed title and no article metadata.
        val isClientChallenge = title.equals("Client Challenge", ignoreCase = true)
        return hasChallengeMarkers || (!hasArticleMetadata && (isClientChallenge || (hasMetaRefresh && body.isBlank())))
    }
}

/** `@graph` members when present, else the object itself; arrays contribute their object elements. */
internal fun jsonLdNodes(blocks: List<JsonLdBlock>): List<JSONObject> = blocks.flatMap { block ->
    when (val value = block.value) {
        is JSONObject -> value.optJSONArray("@graph")?.objects() ?: listOf(value)
        is JSONArray -> value.objects()
        else -> emptyList()
    }
}

internal fun scalarProperties(obj: JSONObject): Map<String, String> {
    val props = mutableMapOf<String, String>()
    for (key in obj.keys()) {
        if (key == "@graph") continue
        val value = obj.opt(key)
        if (value != null && value !is JSONObject && value !is JSONArray) props[key] = value.toString()
    }
    return props
}

private fun JSONArray.objects(): List<JSONObject> = (0 until length()).mapNotNull { optJSONObject(it) }
