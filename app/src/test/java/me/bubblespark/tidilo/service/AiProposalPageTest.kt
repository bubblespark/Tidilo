package me.bubblespark.tidilo.service

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.LibraryVocabulary
import me.bubblespark.tidilo.parser.ArticleNetwork
import me.bubblespark.tidilo.parser.ArticleResponse
import me.bubblespark.tidilo.parser.WebArticleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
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

    private fun prepare(network: ArticleNetwork) =
        runBlocking { GeminiTaggingService.prepareProposal(url, network) { LibraryVocabulary(emptyList(), emptyMap()) } }

    private fun article(html: String) = WebArticleExtractor.extractHtml(url, html).article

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

    @Test fun publisherSiteNameIgnoresHostFallback() {
        assertEquals("Publisher", GeminiTaggingService.publisherSiteName(
            article("<meta property=\"og:site_name\" content=\"Publisher\"><p>Body</p>")))
        assertNull(GeminiTaggingService.publisherSiteName(article("<p>Body</p>")))
    }

    @Test fun proposalCarriesSelectedPageTagsIndependentOfTheModel() {
        val input = prepare(network("""<html><head><title>T</title>
            <meta name="keywords" content="Kotlin, News, Compose"></head><body><p>Body</p></body></html>"""))
        assertEquals(listOf("Kotlin", "Compose"), GeminiTaggingService.proposalResult(input, TaggingProposal(emptyList(), null, null), emptyMap()).pageTags)
    }
}
