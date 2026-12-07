package me.bubblespark.tidilo.parser

import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.DomainPolicyManager
import org.jsoup.Jsoup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class WebArticleExtractorTest {
    private val article = "<html><head><title>Title</title></head><body><article><p>Article body.</p></article></body></html>"

    private fun network(status: Int = 200, contentType: String? = "text/html", bytes: ByteArray = article.toByteArray()) =
        object : ArticleNetwork {
            override val scopeKey = "fixture"
            override suspend fun fetch(url: String) = ArticleResponse(url, status, bytes, contentType)
        }

    private fun extract(network: ArticleNetwork, url: String = "https://example.com/post") =
        runBlocking { WebArticleExtractor.extract(url, network) }

    @Test fun non200StatusesThrowArticleHttpFailureWithRetryRule() {
        for ((status, retryable) in listOf(404 to false, 204 to false, 429 to true, 503 to true)) {
            val failure = assertThrows(ArticleHttpFailure::class.java) { extract(network(status)) }
            assertEquals(status, failure.code)
            assertEquals(retryable, failure.retryable)
        }
    }

    @Test fun oversizedBodyIsRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) {
            extract(network(bytes = ByteArray(2 * 1024 * 1024 + 1) { 'a'.code.toByte() }))
        }
        assertEquals("Article HTML exceeds 2 MB", error.message)
    }

    @Test fun exactlyTwoMegabytesIsAccepted() {
        val padding = " ".repeat(2 * 1024 * 1024 - article.length)
        assertEquals("Title", extract(network(bytes = (article + padding).toByteArray())).article.title)
    }

    @Test fun nonHtmlContentTypeIsRejectedAndMissingContentTypeIsAccepted() {
        val error = assertThrows(IllegalArgumentException::class.java) { extract(network(contentType = "application/json")) }
        assertEquals("Article is not HTML", error.message)
        assertEquals("Title", extract(network(contentType = null)).article.title)
    }

    @Test fun invalidUrlIsRejected() {
        val error = assertThrows(IllegalArgumentException::class.java) { extract(network(), url = "   ") }
        assertEquals("Invalid article URL", error.message)
    }

    @Test fun challengePageThrowsArticleAccessBlocked() {
        val html = """<html><head><title>Just a moment...</title></head><body><p>Checking</p>
            <form id="challenge-form" action="/cdn-cgi/challenge"></form></body></html>"""
        assertThrows(ArticleAccessBlocked::class.java) { extract(network(bytes = html.toByteArray())) }
    }

    @Test fun emptyPageThrowsArticleContentUnavailable() {
        val html = "<html><head><title>Empty</title></head><body><script>var x = 1;</script></body></html>"
        assertThrows(ArticleContentUnavailable::class.java) { extract(network(bytes = html.toByteArray())) }
    }

    @Test fun charsetFromContentTypeHeader() {
        val html = "<html><head><title>日本語の記事</title></head><body><p>本文です。</p></body></html>"
        val result = extract(network(contentType = "text/html; charset=Shift_JIS", bytes = html.toByteArray(charset("Shift_JIS"))))
        assertEquals("日本語の記事", result.article.title)
    }

    @Test fun charsetFromMetaTagOnly() {
        val html = """<html><head><meta charset="Shift_JIS"><title>日本語の記事</title></head><body><p>本文です。</p></body></html>"""
        val result = extract(network(contentType = "text/html", bytes = html.toByteArray(charset("Shift_JIS"))))
        assertEquals("日本語の記事", result.article.title)
    }

    @Test fun utf8BomIsStripped() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "<html><head><title>日本語の記事</title></head><body><p>本文です。</p></body></html>".toByteArray()
        assertEquals("日本語の記事", extract(network(contentType = "text/html", bytes = bytes)).article.title)
    }

    @Test fun pageTagSourcesFollowSourceOrderAndKeepJsonLdArrays() {
        val html = """<html><head><title>Tags</title>
            <meta name="keywords" content="kw1, kw2">
            <meta property="article:tag" content="Tag A">
            <meta name="news_keywords" content="News">
            <meta property="article:tag" content="Tag B">
            <meta name="parsely-tags" content="p1,p2">
            <meta property="article:tag" content=" ">
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"NewsArticle","keywords":["Kotlin", "Compose", 3]}</script>
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"WebPage","keywords":"alpha, beta"}</script>
            </head><body><p>Body</p></body></html>"""
        assertEquals(
            listOf(
                PageTagSource("Tag A", delimited = false), PageTagSource("Tag B", delimited = false),
                PageTagSource("p1,p2", delimited = true), PageTagSource("News", delimited = true),
                PageTagSource("kw1, kw2", delimited = true), PageTagSource("Kotlin", delimited = false),
                PageTagSource("Compose", delimited = false), PageTagSource("alpha, beta", delimited = true)
            ),
            WebArticleExtractor.extractHtml("https://example.com/post", html).pageTagSources
        )
    }

    @Test fun jsonLdWithTrailingTextFeedsSignalsButNotClassification() {
        val url = "https://example.com/post"
        val html = """<html><head><title>Tech</title>
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"TechArticle","url":"$url","contentRating":"R18"} trailing</script>
            </head><body><p>Body</p></body></html>"""
        val result = WebArticleExtractor.extractHtml(url, html)
        assertTrue(result.article.isPrivate)
        assertEquals(StandardClassification(), result.classification)
    }

    @Test fun readabilityRunsOnceAfterAdFiltering() {
        val html = """<html><head><title>Review</title></head><body><article>
            <p>${"Editorial text about the device. ".repeat(20)}</p>
            <div class="ad-slot"><p>Promotion</p></div></article></body></html>"""
        var calls = 0
        WebArticleExtractor.extractDocument("https://example.com/review", Jsoup.parse(html, "https://example.com/review")) { url, doc ->
            calls++
            assertFalse(doc.outerHtml().contains("ad-slot"))
            WebPageParser.extractReadabilityArticle(url, doc)
        }
        assertEquals(1, calls)
    }

    @Test fun jsoupFallbackRunsOnlyWhenReadabilityHasNoText() {
        val html = "<html><head><title>T</title></head><body><nav>Menu</nav><p>Body text.</p></body></html>"
        val url = "https://example.com/post"
        val readable = Jsoup.parse(html, url)
        WebArticleExtractor.extractDocument(url, readable) { _, _ -> ExtractedArticle(title = "T", byline = null, excerpt = null, textContent = "Readable text.", charCount = 14) }
        assertNotNull(readable.selectFirst("nav"))

        val fallback = Jsoup.parse(html, url)
        val result = WebArticleExtractor.extractDocument(url, fallback) { _, _ -> null }
        assertEquals(null, fallback.selectFirst("nav"))
        assertTrue(result.article.bodySnippet.contains("Body text."))
    }

    @Test fun privateSignalComesFromPageOnly() {
        val adult = "<html><head><title>R-18 作品</title></head><body><p>Body</p></body></html>"
        assertTrue(WebArticleExtractor.extractHtml("https://example.com/post", adult).article.isPrivate)

        val domain = "private-domain.example"
        DomainPolicyManager.registerDomain(domain, isPrivate = true)
        DomainPolicyManager.setDomainPrivate(domain, true)
        try {
            assertFalse(WebArticleExtractor.extractHtml("https://$domain/post", article).article.isPrivate)
        } finally {
            DomainPolicyManager.setDomainPrivate(domain, false)
        }
    }

    @Test fun resultCarriesResolvedUrlIconsAndClassification() {
        val html = """<html><head><title>News</title>
            <link rel="canonical" href="https://example.com/canonical">
            <link rel="icon" href="/favicon.ico"><link rel="apple-touch-icon" href="/touch.png">
            <script type="application/ld+json">{"@context":"https://schema.org","@type":"NewsArticle","url":"https://example.com/canonical"}</script>
            </head><body><p>Body</p></body></html>"""
        val result = WebArticleExtractor.extractHtml("https://example.com/post?utm=1", html)
        assertEquals("https://example.com/canonical", result.article.url)
        assertEquals("https://example.com/touch.png", result.appleTouchIconUrl)
        assertEquals("https://example.com/favicon.ico", result.faviconUrl)
        assertTrue(assertNotNullList(result.iconCandidates).isNotEmpty())
        assertEquals(Category.ARTICLE, result.classification.category)
    }

    private fun <T> assertNotNullList(value: List<T>?): List<T> {
        assertNotNull(value)
        return value!!
    }
}
