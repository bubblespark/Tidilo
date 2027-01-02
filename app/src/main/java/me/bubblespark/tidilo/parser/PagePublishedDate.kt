package me.bubblespark.tidilo.parser

import java.util.Locale
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource
import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.nodes.Document
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node
import org.jsoup.nodes.TextNode
import org.jsoup.select.NodeVisitor

private val META_KEYS = listOf("article:published_time", "og:article:published_time", "datePublished", "parsely-pub-date", "pubdate",
    "publishdate", "DC.date.issued", "DCTERMS.issued", "citation_publication_date")
/** Written by readers about the page, unless the page itself is one review. */
private val READER_CONTENT_TYPES = setOf("Comment", "Review")
private val URL_DATE = Regex("""/((?:199|2\d\d)\d)([/-])(\d{1,2})\2(\d{1,2})(?=[/_.-]|$)""")

/** How much other text may stand between the title and a date that belongs to it. */
private const val MAX_TITLE_DISTANCE = 200
private val LIST_TAGS = setOf("ul", "ol", "li", "footer")
private val OTHER_AREA_TAGS = setOf("a", "nav", "aside", "template")
private val OTHER_AREA_WORDS = setOf("comment", "comments", "related", "recommend", "recommended", "sidebar", "widget", "ranking",
    "popular", "breadcrumb", "breadcrumbs")
private val UPDATE_WORDS = setOf("update", "updated", "modified", "lastmod")
private val WORD_BREAK = Regex("""[\s_-]+|(?<=[a-z])(?=[A-Z])""")
private val WHITESPACE = Regex("""\s+""")

/** "Update" alone can be a category, such as "Product update". */
private const val UPDATE_LABEL = """(?:updated|last\s+update|update(?=\s*[:：])|modified|revised|(?:更新|改訂)(?:日時?)?)"""
private const val PUBLICATION_LABEL = """(?:published|posted|(?:公開|投稿|掲載|配信)(?:日時?)?)"""
private const val LABEL_END = """(?:\s+(?:on|at))?[\s:：]*$"""
private val ENDS_IN_UPDATE = Regex(UPDATE_LABEL + LABEL_END, RegexOption.IGNORE_CASE)
private val ENDS_IN_PUBLICATION = Regex(PUBLICATION_LABEL + LABEL_END, RegexOption.IGNORE_CASE)
private val HAS_UPDATE = Regex(UPDATE_LABEL, RegexOption.IGNORE_CASE)
private val HAS_PUBLICATION = Regex(PUBLICATION_LABEL, RegexOption.IGNORE_CASE)
/** Japanese puts the word behind the date: `2026/12/31に更新`. */
private val STARTS_WITH_UPDATED_ON = Regex("""^に(?:最終)?(?:更新|改訂)""")
private val ONLY_UPDATE = Regex("""^[\s(（【|・/]*(?:last\s+|最終)?$UPDATE_LABEL[\s)）】|・/:：]*$""", RegexOption.IGNORE_CASE)

/**
 * When the page says it was published (`docs/data_models.md`). The first source with a valid date wins; dates are not
 * compared. A date that may belong to an update or to another article is skipped. Reads only; run it before the document
 * is cleaned.
 */
internal fun readPublishedDate(doc: Document, page: PageMetadata, url: String, now: Long): PublishedDate? {
    fun stated(values: Sequence<String>) = values.firstNotNullOfOrNull { parsePublishedDate(it, PublishedSource.PAGE, now) }
    stated(metaDates(page) + jsonLdDates(page.jsonLdNodes))?.let { return it }
    val title = titleHeading(doc, page)
    stated(microdataDates(doc, title))?.let { return it }
    val nearby = title?.let { DatesNearTitle(doc.body(), it, now) }
    return nearby?.let { stated(it.timeElements()) }
        ?: stated(urlDates(url))
        ?: nearby?.texts()?.firstNotNullOfOrNull { parsePublishedDate(it, PublishedSource.TEXT, now) }
}

private fun metaDates(page: PageMetadata): Sequence<String> = META_KEYS.asSequence().flatMap { key ->
    page.meta.metaTags.asSequence()
        .filter { (it.keyType == "property" || it.keyType == "name") && it.keyName.equals(key, ignoreCase = true) }
        .map { it.content }
}

/** Articles first, then other objects, then a single `review` or `mainEntity` inside them or a single review of its own. */
private fun jsonLdDates(nodes: List<JSONObject>): Sequence<String> {
    fun JSONObject.date() = opt("datePublished") as? String
    val own = nodes.filter { node -> node.typeNames().none { it in READER_CONTENT_TYPES } }
    val (articles, others) = own.partition { node ->
        node.typeNames().any { it.endsWith("Article") || it.endsWith("Posting") || it == "Report" }
    }
    val nested = own.asSequence().flatMap { node ->
        sequenceOf("review", "mainEntity").mapNotNull { key ->
            when (val value = node.opt(key)) {
                is JSONObject -> value
                is JSONArray -> if (value.length() == 1) value.optJSONObject(0) else null
                else -> null
            }
        }
    }
    val review = nodes.filter { "Review" in it.typeNames() }.singleOrNull()
    return ((articles + others).asSequence() + nested + listOfNotNull(review)).mapNotNull { it.date() }
}

private fun JSONObject.typeNames(): List<String> = when (val type = opt("@type")) {
    is String -> listOf(type)
    is JSONArray -> (0 until type.length()).mapNotNull { type.opt(it) as? String }
    else -> emptyList()
}.map { it.substringAfterLast('/').substringAfterLast(':') }

private fun microdataDates(doc: Document, title: Element?): Sequence<String> =
    doc.select("[itemprop~=(?i)datePublished]").asSequence()
        .filter { element ->
            val names = element.attr("itemprop").split(WHITESPACE)
            names.any { it.equals("datePublished", ignoreCase = true) } && names.none { it.equals("dateModified", ignoreCase = true) }
        }
        .filterNot { element ->
            element.parents().any { it.hasAttr("itemscope") && it.attr("itemtype").substringAfterLast('/') in READER_CONTENT_TYPES }
        }
        .filterNot { it.isInOtherArea(title, OTHER_AREA_TAGS) }
        // Themes put an article's own date into a list or footer; there, an item of its own is another article.
        .filterNot { it.closest("[itemscope]")?.isInOtherArea(title, LIST_TAGS) == true }
        .flatMap { sequenceOf(it.attr("content"), it.attr("datetime"), it.text()) }

private fun urlDates(url: String): Sequence<String> = URL_DATE
    .findAll("/" + url.substringBefore('?').substringBefore('#').substringAfter("://").substringAfter('/', ""))
    .map { match -> match.groupValues.let { "${it[1]}-${it[3]}-${it[4]}" } }

/**
 * The heading that the page's own title contains. The site's name can be both a heading and the end of that title, so a
 * heading at its start is preferred, then the longest. Otherwise the only `h1`.
 */
private fun titleHeading(doc: Document, page: PageMetadata): Element? {
    fun normalized(text: String) = text.replace(WHITESPACE, " ").trim().lowercase(Locale.ROOT)
    val siteName = page.meta.ogpTags["og:site_name"]?.let(::normalized)
    val headings = doc.body().select("h1, h2").filter { it.closest("template") == null }
        .map { it to normalized(it.text()) }.filter { (_, text) -> text.isNotEmpty() && text != siteName }
    return listOfNotNull(page.meta.ogpTags["og:title"], page.title).map(::normalized).firstNotNullOfOrNull { name ->
        headings.filter { (_, text) -> text in name }
            .maxWithOrNull(compareBy({ (_, text) -> name.startsWith(text) }, { (_, text) -> text.length }))
    }?.first ?: headings.singleOrNull { (heading, _) -> heading.normalName() == "h1" }?.first
}

/** This element and its ancestors, without those that also hold [title]. */
private fun Element.areas(title: Element?): Sequence<Element> {
    val shared = title?.let { it.parents() + it }.orEmpty()
    return generateSequence(this) { it.parent() }.takeWhile { it.normalName() != "body" && it !in shared }
}

private fun Element.words(vararg attributes: String): List<String> =
    attributes.flatMap { attr(it).split(WORD_BREAK) }.map { it.lowercase(Locale.ROOT) }

private fun Element.isInOtherArea(title: Element?, tags: Set<String>): Boolean = areas(title).any { area ->
    area.normalName() in tags || area.words("class", "id", "role").any { it in OTHER_AREA_WORDS }
}

/** Dates within [MAX_TITLE_DISTANCE] of [title], the nearest first, without updates and dates of other articles. */
private class DatesNearTitle(body: Element, private val title: Element, private val now: Long) {
    /** A part of the page and the amount of text before its start and its end. */
    private class Part(val node: Node, val start: Int, val end: Int)

    private val texts = mutableListOf<Part>()
    private val times = mutableListOf<Part>()
    private lateinit var heading: Part

    init {
        var length = 0
        val starts = HashMap<Node, Int>()
        body.traverse(object : NodeVisitor {
            override fun head(node: Node, depth: Int) {
                if (node is TextNode && !node.isBlank) {
                    val start = length
                    length += node.text().trim().length
                    texts += Part(node, start, length)
                } else if (node === title || node.nameIs("time")) {
                    starts[node] = length
                }
            }

            override fun tail(node: Node, depth: Int) {
                val part = Part(node, starts.remove(node) ?: return, length)
                if (node === title) heading = part else times += part
            }
        })
    }

    fun timeElements(): Sequence<String> = nearest(times).flatMap { part ->
        val element = part.node as Element
        sequenceOf(element.attr("datetime"), element.text())
    }

    fun texts(): Sequence<String> = nearest(texts.filter { part -> (part.node.parent() as? Element)?.closest("time") == null })
        .map { (it.node as TextNode).text() }

    private fun nearest(parts: List<Part>): Sequence<Part> = parts.asSequence()
        .filter { distance(it) <= MAX_TITLE_DISTANCE }
        .sortedBy { distance(it) }
        .filterNot { part -> part.element().isInOtherArea(title, OTHER_AREA_TAGS + LIST_TAGS) || isUpdate(part) }

    private fun distance(part: Part): Int = maxOf(part.start - heading.end, heading.start - part.end, 0)

    private fun Part.element(): Element = node as? Element ?: node.parent() as Element

    private fun isUpdate(part: Part): Boolean {
        for (area in part.element().areas(title)) {
            if (area.attr("itemprop").contains("dateModified", ignoreCase = true)) return true
            val words = area.words("class", "id")
            // Themes mark a date as "published updated" until the article has an update of its own.
            if ("published" !in words && words.any { it in UPDATE_WORDS }) return true
        }
        val own = (part.node as? Element)?.text().orEmpty()
        if (HAS_UPDATE.containsMatchIn(own)) return !HAS_PUBLICATION.containsMatchIn(own)

        val first = texts.indexOfFirst { it.end > part.start }.takeIf { it >= 0 } ?: texts.size
        val before = textAt(first - 1)
        val next = texts.indexOfFirst { it.start >= part.end }.takeIf { it >= 0 } ?: texts.size
        val after = textAt(next)
        return when {
            ENDS_IN_PUBLICATION.containsMatchIn(before) && !before.startsWith("に") -> false
            ENDS_IN_UPDATE.containsMatchIn(before) -> true
            STARTS_WITH_UPDATED_ON.containsMatchIn(after) -> true
            // In "30 Dec 2026 Updated 31 Dec 2026" the word belongs to the second date.
            else -> ONLY_UPDATE.matches(after) && parsePublishedDate(textAt(next + 1), PublishedSource.TEXT, now) == null
        }
    }

    /** The text at [index] unless it is the title, whose words are no label. */
    private fun textAt(index: Int): String = texts.getOrNull(index)
        ?.takeIf { it.start >= heading.end || it.end <= heading.start }
        ?.let { (it.node as TextNode).text().trim() }.orEmpty()
}
