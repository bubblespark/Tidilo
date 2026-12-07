package me.bubblespark.tidilo.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.parser.ArticleNetwork
import me.bubblespark.tidilo.parser.ArticleResponse
import me.bubblespark.tidilo.parser.WebArticleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class AiProposalPageTest {
    private val url = "https://example.com/post"

    private fun network(
        html: String = "<title>Title</title><p>Body</p>",
        status: Int = 200,
        contentType: String? = "text/html",
        bytes: ByteArray = html.toByteArray()
    ) = object : ArticleNetwork {
        override val scopeKey = "fixture"
        override suspend fun fetch(url: String) = ArticleResponse(url, status, bytes, contentType)
    }

    private fun failing(error: Exception) = object : ArticleNetwork {
        override val scopeKey = "fixture"
        override suspend fun fetch(url: String): ArticleResponse = throw error
    }

    private fun prepare(network: ArticleNetwork, language: AppLanguage = AppLanguage.ENGLISH) =
        runBlocking { GeminiTaggingService.prepareProposal(url, language, network) }

    private fun article(html: String) = WebArticleExtractor.extractHtml(url, html).article

    @Test fun promptIsBuiltFromExtractorArticle() {
        val publisher = String(javaClass.getResourceAsStream("/article-ingestion/publisher.html")!!.use { it.readBytes() }, Charsets.UTF_8)
        val editorial = "This device review explains battery life, controls, performance, and practical usage. ".repeat(7)
        val adFiltered = """
            <title>Device review</title><article><p>$editorial</p>
            <div class="ad-slot"><p>UnrelatedPromotion costs 100 dollars. Buy now.</p></div></article>
        """.trimIndent()
        val blankOg = """
            <title>Article title</title><meta property="og:title" content=" ">
            <meta property="og:site_name" content=" ">
            <meta property="og:description" content=" ">
            <meta name="description" content="Actual description">
            <article><p>Actual article content for analysis.</p></article>
        """.trimIndent()
        for (html in listOf(publisher, adFiltered, blankOg)) {
            for (language in listOf(AppLanguage.ENGLISH, AppLanguage.JAPANESE)) {
                val old = article(html)
                val expected = GeminiTaggingService.buildPromptWithSnippets(
                    old.url, old.siteName, old.title, old.description, old.bodySnippet, language)
                assertEquals(expected, prepare(network(html), language).prompt)
            }
        }
    }

    @Test fun pageFailuresMapToAiProposalPageExceptionLikeDirectSave() {
        val challenge = """<html><head><title>Just a moment...</title></head><body><p>Checking</p>
            <form id="challenge-form" action="/cdn-cgi/challenge"></form></body></html>"""
        val cases = listOf(
            network(status = 404), network(status = 503), network(status = 204),
            network(bytes = ByteArray(2 * 1024 * 1024 + 1) { 'a'.code.toByte() }),
            network(contentType = "application/pdf"),
            network(challenge),
            network("<html><body></body></html>"),
            failing(IOException("Unable to resolve host"))
        )
        for (net in cases) {
            val direct = runBlocking { runCatching { WebArticleExtractor.extract(url, net) } }.exceptionOrNull()!!
            val error = assertThrows(AiProposalPageException::class.java) { prepare(net) }
            val cause = error.cause!!
            assertEquals(direct::class, cause::class)
            assertEquals(direct.message, cause.message)
        }
    }

    @Test fun cancellationIsNotWrapped() {
        assertThrows(CancellationException::class.java) { prepare(failing(CancellationException("cancelled"))) }
    }

    @Test fun proposalTitleKeepsPageTitleBeforeSavedTitle() {
        val noTitle = article("<p>Body</p>")
        assertEquals("OG", GeminiTaggingService.proposalTitle(
            article("<title>T</title><meta property=\"og:title\" content=\"OG\"><p>Body</p>"), "Saved"))
        assertEquals("T", GeminiTaggingService.proposalTitle(article("<title>T</title><p>Body</p>"), "Saved"))
        assertEquals("Saved", GeminiTaggingService.proposalTitle(noTitle, "Saved"))
        assertEquals("example.com", GeminiTaggingService.proposalTitle(noTitle, url))
        assertEquals("example.com", GeminiTaggingService.proposalTitle(noTitle, "example.com"))
        assertEquals("example.com", GeminiTaggingService.proposalTitle(noTitle, null))
    }

    @Test fun publisherSiteNameIgnoresHostFallback() {
        assertEquals("Publisher", GeminiTaggingService.publisherSiteName(
            article("<meta property=\"og:site_name\" content=\"Publisher\"><p>Body</p>")))
        assertNull(GeminiTaggingService.publisherSiteName(article("<p>Body</p>")))
    }

    @Test fun invalidJsonFallbackUsesOnlyPublisherSiteName() {
        val result = GeminiTaggingService.parseAiResponse("Invalid JSON", "Title",
            article("<meta name=\"description\" content=\"Meta\"><p>Body</p>"))
        assertTrue(result.entities.isEmpty())
        assertEquals("Meta", result.summary)
    }

    @Test fun blankOgDescriptionFallsBackToMetaDescription() {
        val page = article("<meta property=\"og:description\" content=\" \"><meta name=\"description\" content=\"Meta\"><p>Body</p>")
        assertEquals("Meta", GeminiTaggingService.parseAiResponse("{\"summary\":\"\"}", "Title", page).summary)
    }

    @Test fun proposalCarriesSelectedPageTagsIndependentOfTheModel() {
        val page = WebArticleExtractor.extractHtml(url, """<html><head><title>T</title>
            <meta name="keywords" content="Kotlin, News, Compose"></head><body><p>Body</p></body></html>""")
        assertEquals(listOf("Kotlin", "Compose"), GeminiTaggingService.proposalResult(page, "Invalid JSON", null).pageTags)
    }

    @Test fun aiEntitiesPassTheAutomaticNoisePolicy() {
        val raw = """{"summary":"S","entities":["Kotlin","2026","News","Guidepost","pagetype:stream","Cyberpunk 2077"]}"""
        assertEquals(listOf("Kotlin", "Guidepost", "Cyberpunk 2077"),
            GeminiTaggingService.parseAiResponse(raw, "Title", article("<p>Body</p>")).entities)
    }

    @Test fun fallbackPublisherEntityPassesTheAutomaticNoisePolicy() {
        fun fallback(siteName: String) = GeminiTaggingService.parseAiResponse("Invalid JSON", "Title",
            article("<meta property=\"og:site_name\" content=\"$siteName\"><p>Body</p>")).entities
        assertEquals(listOf("Kotlin Digest"), fallback("Kotlin Digest"))
        assertTrue(fallback("News").isEmpty())
        assertTrue(fallback("ブログ").isEmpty())
        assertTrue(fallback("x".repeat(41)).isEmpty())
    }
}
