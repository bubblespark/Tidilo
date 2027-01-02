package me.bubblespark.tidilo.parser

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.PublishedDate
import me.bubblespark.tidilo.data.PublishedSource
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PagePublishedDateTest {
    private val now = Instant.parse("2027-01-02T12:00:00Z").toEpochMilli()

    private fun article(body: String, head: String = "", url: String = "https://example.com/post", title: String = "A new thing"): WebArticle =
        WebArticleExtractor.extractDocument(url, Jsoup.parse("""<html><head><title>$title - Example Blog</title>$head</head>
            <body>$body<div><p>The text of the article.</p></div></body></html>""", url), now)

    private fun published(body: String, head: String = "", url: String = "https://example.com/post") = article(body, head, url).article.published

    private fun day(day: Int, source: PublishedSource = PublishedSource.PAGE) =
        PublishedDate(LocalDate.of(2026, 12, day).atStartOfDay().toInstant(ZoneOffset.UTC).toEpochMilli(), dateOnly = true, source)

    private fun jsonLd(json: String) = """<script type="application/ld+json">$json</script>"""

    private val heading = "<h1>A new thing</h1>"

    @Test fun theHighestSourceWithAValidDateWins() {
        fun page(from: Int, broken: String? = null): PublishedDate? {
            fun date(source: Int) = if (source == from && broken != null) broken else "2026-12-${10 + source}"
            return published(
                head = (if (from <= 1) """<meta property="article:published_time" content="${date(1)}">""" else "") +
                    (if (from <= 2) jsonLd("""{"@type":"NewsArticle","datePublished":"${date(2)}"}""") else ""),
                body = heading + (if (from <= 7) "<p>2026/12/17</p>" else "") +
                    (if (from <= 4) """<time datetime="${date(4)}">some day</time>""" else "") +
                    (if (from <= 3) """<span itemprop="datePublished" content="${date(3)}"></span>""" else ""),
                url = if (from <= 5) "https://example.com/2026/12/15/post" else "https://example.com/post"
            )
        }
        for (source in 1..5) assertEquals("source $source", day(10 + source), page(source))
        assertEquals(day(17, PublishedSource.TEXT), page(6))
        assertNull(page(8))
        for (broken in listOf("soon", "2027-12-31")) for (source in 1..4) {
            assertEquals("$broken in source $source", day(11 + source), page(source, broken))
        }
    }

    @Test fun everyMetaNameIsReadInItsOrder() {
        val names = listOf("article:published_time", "datePublished", "parsely-pub-date", "pubdate", "DC.date.issued")
        for ((index, name) in names.withIndex()) {
            val tags = names.drop(index).withIndex().reversed().joinToString("") { (place, it) -> """<meta name="$it" content="2026-12-${10 + index + place}">""" }
            assertEquals(name, day(10 + index), published(heading, tags))
        }
    }

    @Test fun jsonLdReadsArticlesThenOthersThenOneNestedObject() {
        fun read(json: String) = published(heading, jsonLd(json))
        assertEquals(day(11), read("""{"@graph":[{"@type":"WebPage","datePublished":"2026-12-10"},
            {"@type":["Thing","https://schema.org/BlogPosting"],"datePublished":"2026-12-11"}]}"""))
        assertEquals(day(10), read("""{"@type":"WebPage","datePublished":"2026-12-10"}"""))
        assertEquals(day(12), read("""{"@type":"Product","review":{"@type":"Review","datePublished":"2026-12-12"}}"""))
        assertEquals(day(12), read("""{"@type":"Product","review":[{"@type":"Review","datePublished":"2026-12-12"}]}"""))
        assertEquals(day(13), read("""{"@type":"WebPage","mainEntity":{"@type":"Article","datePublished":"2026-12-13"}}"""))
        assertNull("reviews of readers", read("""{"@type":"Product","review":[{"datePublished":"2026-12-12"},{"datePublished":"2026-12-13"}]}"""))
        assertNull(read("""[{"@type":"Comment","datePublished":"2026-12-12"}]"""))
        assertNull(read("""[{"@type":"Review","datePublished":"2026-12-12"},{"@type":"Review","datePublished":"2026-12-13"}]"""))
        val review = """{"@type":"Review","datePublished":"2026-12-12","itemReviewed":{"@type":"Product"}}"""
        assertEquals("a page that is a review", day(12), read(review))
        assertEquals(day(13), read("""[$review,{"@type":"WebPage","datePublished":"2026-12-13"}]"""))
    }

    @Test fun nestedJsonLdStaysOutOfPageTagsAndClassification() {
        val saved = article(heading, jsonLd("""{"@context":"https://schema.org","@type":"Product","url":"https://example.com/post","keywords":"Phone",
            "review":{"@type":"NewsArticle","keywords":"Nested","datePublished":"2026-12-12"}}"""))
        assertEquals(listOf(PageTagSource("Phone", delimited = true)), saved.pageTagSources)
        assertEquals(Category.COMMERCE, saved.classification.category)
        assertEquals(day(12), saved.article.published)
    }

    @Test fun anUpdateIsNeverAPublication() {
        for (update in listOf(
            """<meta itemprop="dateModified" content="2026-12-31">""",
            """<time itemprop="dateModified" datetime="2026-12-31">December 31, 2026</time>""",
            """<time itemprop="datePublished dateModified" datetime="2026-12-31"></time>""",
            """<time class="entry-date updated" datetime="2026-12-31">December 31, 2026</time>""",
            """<div class="post-lastModified"><span>2026/12/31</span></div>""",
            """<span>Last updated:</span> <span>December 31, 2026</span>""",
            """<p>Updated on <time datetime="2026-12-31">December 31, 2026</time></p>""",
            """<time datetime="2026-12-31">Updated December 31, 2026</time>""",
            """<span>更新日：</span><span>2026年12月31日</span>""",
            """<time datetime="2026-12-31">2026/12/31</time>に更新""",
            """<span>2026/12/31</span><span>（更新）</span>""",
            """<p>Last update: <time datetime="2026-12-31">December 31, 2026</time></p>""",
            """<span>Last update:</span> <span>December 31, 2026</span>""",
            """<span>Update: </span><time datetime="2026-12-31"></time>""",
            """<div class="update-date">2026/12/31</div>""",
            """<div class="post-update"><time datetime="2026-12-31"></time></div>""",
            """<span class="lastmod">2026-12-31</span>""",
            """<div class="published-meta"><span>Updated:</span> <time datetime="2026-12-31">2026/12/31</time></div>""",
            """<div class="post-updated"><time class="published" datetime="2026-12-31"></time></div>"""
        )) assertNull(update, published(heading + update, """<meta property="og:updated_time" content="2026-12-31">""" +
            jsonLd("""{"@type":"Article","dateModified":"2026-12-31"}""")))
    }

    @Test fun theLabelOfAnEmptyTimeElementAtTheEndOfThePageCounts() {
        val page = """<html><head><title>A new thing</title></head><body><p>The text of the article.</p>$heading
            <p>Updated: <time datetime="2026-12-31"></time></p></body></html>"""
        assertNull(WebArticleExtractor.extractDocument("https://example.com/post", Jsoup.parse(page), now).article.published)
    }

    @Test fun thePublicationBesideAnUpdateIsFound() {
        fun time(day: Int) = """<time datetime="2026-12-$day">2026/12/$day</time>"""
        for (dates in listOf(
            "${time(30)}に公開 ${time(31)}に更新",
            "公開 ${time(30)} 更新 ${time(31)}",
            "更新日：${time(31)} 公開日：${time(30)}",
            "${time(30)} <b>Updated</b> ${time(31)}",
            "${time(30)} Updated ${time(31)}",
            """<time class="updated" datetime="2026-12-31"></time><time class="entry-date published" datetime="2026-12-30"></time>""",
            """<time class="entry-date published updated" datetime="2026-12-30">December 30, 2026</time>""",
            """<span class="post-update"><i></i>${time(31)}</span>${time(30)}""",
            "<span>Product update</span> ${time(30)}"
        )) assertEquals(dates, day(30), published("$heading<div>$dates</div>"))
        assertEquals(day(30, PublishedSource.TEXT),
            published("""$heading<p class="published">公開日 <span>2026/12/30</span> 更新日 ${time(31)}</p>"""))
    }

    @Test fun datesOfOtherArticlesAreIgnored() {
        for (date in listOf("""<time datetime="2026-12-31">some day</time>""", "<span>December 31, 2026</span>")) {
            for (area in listOf("<ul><li>$date</li></ul>", "<a href='/other'>$date</a>", "<aside>$date</aside>", "<footer>$date</footer>",
                "<div class='post-comments'>$date</div>", "<section id='relatedPosts'>$date</section>",
                "<p>${"Long introduction. ".repeat(12)}</p>$date")) {
                assertNull(area, published(heading + area))
            }
        }
        assertNull(published("""$heading<div itemscope itemtype="https://schema.org/Comment"><meta itemprop="datePublished" content="2026-12-31"></div>"""))
        assertNull(published("""$heading<div class="comments"><time itemprop="datePublished" datetime="2026-12-31"></time></div>"""))
        assertNull("a date in a sentence", published("$heading<p>It came out on December 31, 2026.</p>"))
        val other = """<a href="/other">Other</a><time itemprop="datePublished" datetime="2026-12-31"></time>"""
        for (area in listOf("""<ul class="latest-posts"><li itemscope itemtype="https://schema.org/BlogPosting">$other</li></ul>""",
            """<footer><div itemscope itemtype="https://schema.org/BlogPosting">$other</div></footer>""")) {
            assertNull(area, published(heading + area))
            assertNull(area, published("""<article itemscope itemtype="https://schema.org/BlogPosting">$heading$area</article>"""))
        }
        assertEquals("microdata in the list of an article with a scope", day(31), published("""<article itemscope
            itemtype="https://schema.org/BlogPosting">$heading<ul class="post-meta"><li><time itemprop="datePublished" datetime="2026-12-31"></time></li></ul></article>"""))
        assertEquals("microdata in the article's own list", day(31),
            published("""$heading<ul class="post-meta"><li><time itemprop="datePublished" datetime="2026-12-31"></time></li></ul>"""))
    }

    @Test fun theTitleIsFoundBesideOtherHeadings() {
        val logo = "<header><h1>Example Blog</h1><span>2026/12/01</span></header><p>${"About this site. ".repeat(20)}</p>"
        assertEquals(day(31, PublishedSource.TEXT), published("$logo<h2>A new  Thing</h2><p>2026.12.31</p>"))
        assertEquals("the date can stand above the title", day(31, PublishedSource.TEXT), published("<p>2026/12/31</p>$heading"))
        assertNull(published("<h1>One</h1><p>2026/12/30</p><h1>Two</h1><p>2026/12/31</p>"))
        assertEquals("an enclosing sidebar layout is not a sidebar", day(31),
            published("""<div class="has-sidebar">$heading<time datetime="2026-12-31"></time></div>"""))
    }

    @Test fun aHeadingInATemplateIsNoTitle() {
        val template = "<template>$heading<time datetime='2026-12-01'></time></template>"
        val time = """<time datetime="2026-12-31"></time>"""
        assertEquals(day(31), published(heading + time, head = template))
        assertEquals(day(31), published(template + heading + time))
        assertNull(published("<p>No heading here</p>$time", head = template))
        assertNull(published("<p>No date here</p>", head = template))
    }

    @Test fun onlyAFullDateInThePathOfTheUrlCounts() {
        for (url in listOf("https://example.com/2026/12/31/", "https://example.com/blog/2026-12-31-post", "https://example.com/2026/12/31/post.html")) {
            assertEquals(url, day(31), published(heading, url = url))
        }
        for (url in listOf("https://example.com/2026/12/post", "https://example.com/p?d=/2026/12/31/", "https://example.com/20261231",
            "https://example.com/2026/13/31/", "https://example.com/1234/12/31/",
            "https://2026-12-31.example.com/post", "https://2026-12-31.example.com")) assertNull(url, published(heading, url = url))
    }

    @Test fun theDateIsReadBeforeTheDocumentIsCleaned() {
        assertEquals(day(31), published("""<div class="ad header">$heading<time datetime="2026-12-31"></time></div>"""))
    }
}
