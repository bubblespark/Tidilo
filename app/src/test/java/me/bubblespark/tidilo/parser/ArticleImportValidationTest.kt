package me.bubblespark.tidilo.parser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class ArticleImportValidationTest {

    @Test fun redditJsChallengeFormWithShortBodyIsDetectedAndRejected() {
        val html = """
            <html>
            <head><title>Reddit</title></head>
            <body>
                <p>Please wait...</p>
                <form hidden method="GET" action="/">
                    <input type="hidden" name="solution" />
                    <input type="hidden" name="js_challenge" value="1" />
                    <input type="hidden" name="jsc_token" value="abc" />
                </form>
                <script>/* challenge */</script>
            </body>
            </html>
        """.trimIndent()
        val url = "https://www.reddit.com/r/test/comments/123/"
        try {
            WebArticleExtractor.extractHtml(url, html).article
            fail("Expected ArticleAccessBlocked")
        } catch (expected: ArticleAccessBlocked) {
            assertEquals(ArticleAccessBlocked.MESSAGE, expected.message)
        }
    }

    @Test fun cloudflareChallengeFormWithoutArticleMetadataIsRejected() {
        val html = """
            <html>
            <head><title>Just a moment...</title></head>
            <body>
                <div id="cf-challenge-running">Checking your browser</div>
                <form id="challenge-form" action="/cdn-cgi/challenge"></form>
            </body>
            </html>
        """.trimIndent()
        val url = "https://example.com/post"
        try {
            WebArticleExtractor.extractHtml(url, html).article
            fail("Expected ArticleAccessBlocked")
        } catch (expected: ArticleAccessBlocked) {
            assertEquals(ArticleAccessBlocked.MESSAGE, expected.message)
        }
    }

    @Test fun challengeFormTakesPrecedenceOverMetaDescriptionAndJsonLd() {
        val html = """
            <html>
            <head>
                <title>Just a moment...</title>
                <meta name="description" content="Verify your browser" />
                <meta property="og:description" content="Security check" />
                <script type="application/ld+json">{"@type":"WebPage","name":"Security"}</script>
            </head>
            <body>
                <p>Checking your browser</p>
                <form id="challenge-form" action="/cdn-cgi/challenge"></form>
            </body>
            </html>
        """.trimIndent()
        val url = "https://example.com/post"
        try {
            WebArticleExtractor.extractHtml(url, html).article
            fail("Expected ArticleAccessBlocked")
        } catch (expected: ArticleAccessBlocked) {
            assertEquals(ArticleAccessBlocked.MESSAGE, expected.message)
        }
    }

    @Test fun articleDiscussingJsChallengeInProseIsNotFlaggedAsChallenge() {
        val html = """
            <html>
            <head>
                <title>Understanding Anti-Bot Challenges</title>
                <meta name="description" content="How WAF challenge forms work." />
            </head>
            <body>
                <article>
                    <p>Reddit uses <code>js_challenge=1</code> and <code>jsc_token</code> query parameters in its interstitial.</p>
                </article>
            </body>
            </html>
        """.trimIndent()
        val url = "https://example.com/article"
        val prepared = WebArticleExtractor.extractHtml(url, html).article
        assertEquals("Understanding Anti-Bot Challenges", prepared.title)
        assertEquals("How WAF challenge forms work.", prepared.description)
    }

    @Test fun clientChallengePageIsRejected() {
        val html = javaClass.getResourceAsStream("/article-ingestion/client-challenge.html")!!.bufferedReader().use { it.readText() }
        assertThrows(ArticleAccessBlocked::class.java) {
            WebArticleExtractor.extractHtml("https://support.mozilla.org/en-US/kb/get-started-firefox-overview-main-features", html)
        }
    }

    @Test fun articleTitledClientChallengeWithMetadataIsSaved() {
        val html = """
            <html>
            <head>
                <title>Client Challenge</title>
                <meta name="description" content="A puzzle game about client work." />
            </head>
            <body><article><p>Client Challenge is a puzzle game about handling demanding clients.</p></article></body>
            </html>
        """.trimIndent()
        assertEquals("Client Challenge", WebArticleExtractor.extractHtml("https://example.com/game", html).article.title)
    }

    @Test fun articleMentioningClientChallengeIsSaved() {
        val html = """
            <html>
            <head><title>Why our login broke</title></head>
            <body><article><p>Our CDN showed a client challenge page to every visitor for an hour.</p></article></body>
            </html>
        """.trimIndent()
        assertEquals("Why our login broke", WebArticleExtractor.extractHtml("https://example.com/postmortem", html).article.title)
    }

    @Test fun emptyHttp200HtmlThrowsArticleContentUnavailable() {
        val html = "<html><head><title>Example</title></head><body><script>var x=1;</script></body></html>"
        val url = "https://example.com/empty"
        try {
            WebArticleExtractor.extractHtml(url, html).article
            fail("Expected ArticleContentUnavailable")
        } catch (expected: ArticleContentUnavailable) {
            assertEquals(ArticleContentUnavailable.MESSAGE, expected.message)
        }
    }

    @Test fun spaPageWithOgDescriptionAndEmptyBodyPassesPrepareForImport() {
        val html = """
            <html>
            <head>
                <meta property="og:title" content="App" />
                <meta property="og:description" content="Real summary" />
            </head>
            <body><div id="root"></div></body>
            </html>
        """.trimIndent()
        val url = "https://spa.example/app"
        val prepared = WebArticleExtractor.extractHtml(url, html).article
        assertEquals("App", prepared.title)
        assertEquals("Real summary", prepared.description)
    }

    @Test fun non200SuccessStatusesAreRejectedByWebArticleExtractor() = runBlocking {
        for (status in listOf(202, 204)) {
            val network = object : ArticleNetwork {
                override val scopeKey = "fixture"
                override suspend fun fetch(url: String) = ArticleResponse(
                    url = url,
                    status = status,
                    bytes = "<html><title>Accepted</title><p>Body</p></html>".toByteArray(),
                    contentType = "text/html"
                )
            }
            try {
                WebArticleExtractor.extract("https://example.com/status/$status", network)
                fail("Expected ArticleHttpFailure for HTTP $status")
            } catch (expected: ArticleHttpFailure) {
                assertEquals(status, expected.code)
            }
        }
    }
}
