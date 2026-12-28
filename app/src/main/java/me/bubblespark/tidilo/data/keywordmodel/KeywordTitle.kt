package me.bubblespark.tidilo.data.keywordmodel

import me.bubblespark.tidilo.data.entitySkeletonKey

/** White space for a character class. `\s` holds other characters on Android than on the JVM. */
internal const val WHITE = """\t-\r\p{Z}\uFEFF"""

private const val SIGN = """[$WHITE][-|–—»][$WHITE]"""
private const val SIGN_WITHOUT_SPACES = """[$WHITE]?[|｜：][$WHITE]?"""

/** The last sign, then text without another one. Possessive, or a very long title would overflow the stack. */
private val ENDING = Regex("""(?:$SIGN|$SIGN_WITHOUT_SPACES)((?:(?!$SIGN)[^|｜：])++)\z""")
private val SIGN_AT_END = Regex("""(?:$SIGN|$SIGN_WITHOUT_SPACES)\z""")

private val WHITE_ONLY = Regex("[$WHITE]")
private fun isWhite(char: Char) = WHITE_ONLY.matches(char.toString())
internal fun String.trimWhite() = trim(::isWhite)
internal fun String.trimWhiteStart() = trimStart(::isWhite)
private fun String.trimWhiteEnd() = trimEnd(::isWhite)

/**
 * The [title] without the site's own ending, for the model only. Positions of its marks count in the result.
 *
 * [siteName] is the stored name of the site or feed, or empty. [otherTitles] are titles of other bookmarks of the same
 * host and never hold this bookmark, because every title would lose its ending then.
 */
internal fun titleForKeywords(title: String, siteName: String, otherTitles: List<String>): String {
    val site = siteName.trimWhite()
    withoutSite(title, site)?.let { return it }
    val own = ENDING.find(title) ?: return title
    val rest = title.substring(0, own.range.first).trimWhiteEnd()
    if (rest.isEmpty()) return title
    val ending = entitySkeletonKey(own.groupValues[1])
    val belongsToSite = ending == entitySkeletonKey(site) || otherTitles.any { other ->
        // A title that ends in the whole stored name says nothing about a part of that name.
        withoutSite(other, site) == null && ENDING.find(other)?.let { entitySkeletonKey(it.groupValues[1]) } == ending
    }
    return if (belongsToSite) rest else title
}

/** Null when [title] does not end in [site], or holds nothing else. The name can hold a sign itself, so it has to match exactly. */
private fun withoutSite(title: String, site: String): String? {
    if (site.isEmpty() || !title.endsWith(site)) return null
    val before = title.dropLast(site.length)
    val sign = SIGN_AT_END.find(before) ?: return null
    return before.substring(0, sign.range.first).trimWhiteEnd().ifEmpty { null }
}
