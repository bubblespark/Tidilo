package me.bubblespark.tidilo.parser

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class WebPageInspectorTest {
    private val url = "https://example.com/post"
    private val editorial = "This device review explains battery life, controls, performance, and practical usage. ".repeat(7)
    private val publisherBytes = javaClass.getResourceAsStream("/article-ingestion/publisher.html")!!.use { it.readBytes() }

    private fun network(status: Int = 200, contentType: String? = "text/html", bytes: ByteArray = "<title>T</title><p>Body</p>".toByteArray()) =
        object : ArticleNetwork {
            override val scopeKey = "fixture"
            override suspend fun fetch(url: String) = ArticleResponse(url, status, bytes, contentType)
        }

    private fun failing(error: Exception) = object : ArticleNetwork {
        override val scopeKey = "fixture"
        override suspend fun fetch(url: String): ArticleResponse = throw error
    }

    private fun inspect(net: ArticleNetwork, target: String = url) = runBlocking { WebPageInspector.inspect(target, net) }

    private fun ParsedWebPage.withoutTelemetry() = copy(fetchLatencyMs = 0, parseLatencyMs = 0, rawHtmlSizeBytes = 0)

    @Test fun networkInspectionMatchesHtmlInspection() {
        val fetched = inspect(network(contentType = "text/html; charset=utf-8", bytes = publisherBytes)).getOrThrow()
        val direct = WebPageInspector.inspectHtml(url, String(publisherBytes, Charsets.UTF_8))
        assertEquals(direct.withoutTelemetry(), fetched.withoutTelemetry())
        assertEquals(publisherBytes.size, fetched.rawHtmlSizeBytes)
        assertEquals(200, fetched.statusCode)
    }

    @Test fun promptBodyMatchesDirectSaveSnippet() {
        val adSlot = """
            <title>Device review</title><article><p>$editorial</p>
            <div class="ad-slot"><p>UnrelatedPromotion costs 100 dollars. Buy now.</p></div></article>
        """.trimIndent()
        val affiliate = """
            <title>Device review</title><article>
            <div class="af_box"><b>AffiliateWidget for sale</b></div>
            <p>${editorial.repeat(2)}</p></article>
        """.trimIndent()
        val wikipedia = """
            <title>Hexagonal architecture - Wikipedia</title><main id="content" class="mw-body"><div id="bodyContent" class="vector-body">
            <div id="siteSub" class="noprint">From Wikipedia, the free encyclopedia</div>
            <div id="mw-content-text" class="mw-body-content"><div class="mw-content-ltr mw-parser-output">
            <div class="shortdescription nomobile noexcerpt noprint searchaux" style="display:none">Software design pattern</div>
            <div role="note" class="hatnote">For other uses, see Hexagonal.</div>
            <table class="ambox"><tr><td>This article needs citations.</td></tr></table>
            <p>The <b>hexagonal architecture</b>, or <b>ports and adapters architecture</b>, is an architectural style used in software design. It aims at creating loosely coupled application components.</p>
            <p>This makes components exchangeable at any level and facilitates test automation.</p>
            </div></div></div></main>
        """.trimIndent()
        for (html in listOf(String(publisherBytes, Charsets.UTF_8), adSlot, affiliate, wikipedia)) {
            val page = WebPageInspector.inspectHtml(url, html)
            assertEquals(WebArticleExtractor.extractHtml(url, html).article.bodySnippet,
                page.promptBodyText.take(800).replace("\n", " "))
        }
        val page = WebPageInspector.inspectHtml(url, affiliate)
        assertTrue(page.readabilityArticle!!.textContent.contains("AffiliateWidget"))
        assertFalse(page.promptBodyText.contains("AffiliateWidget"))
        val wikiPage = WebPageInspector.inspectHtml(url, wikipedia)
        assertTrue(wikiPage.readabilityArticle!!.textContent.contains("Software design pattern"))
        assertTrue(wikiPage.readabilityArticle.textContent.contains("For other uses"))
        assertFalse(wikiPage.promptBodyText.contains("From Wikipedia"))
        assertFalse(wikiPage.promptBodyText.contains("Software design pattern"))
        assertFalse(wikiPage.promptBodyText.contains("For other uses"))
        assertFalse(wikiPage.promptBodyText.contains("needs citations"))
    }

    @Test fun fetchFailuresMatchDirectSave() {
        val cases = listOf(
            url to network(status = 404),
            url to network(status = 503),
            url to network(contentType = "application/pdf"),
            url to network(bytes = ByteArray(2 * 1024 * 1024 + 1) { 'a'.code.toByte() }),
            "https://" to network(),
            url to failing(IOException("Unable to resolve host"))
        )
        for ((target, net) in cases) {
            val direct = runBlocking { runCatching { WebArticleExtractor.extract(target, net) } }.exceptionOrNull()!!
            val inspected = inspect(net, target).exceptionOrNull()!!
            assertEquals(direct::class, inspected::class)
            assertEquals(direct.message, inspected.message)
        }
    }

    @Test fun cancellationIsNotWrapped() {
        assertThrows(CancellationException::class.java) { inspect(failing(CancellationException("cancelled"))) }
    }
}
