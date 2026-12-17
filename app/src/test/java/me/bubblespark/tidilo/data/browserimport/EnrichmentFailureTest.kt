package me.bubblespark.tidilo.data.browserimport

import java.io.IOException
import java.net.SocketTimeoutException
import me.bubblespark.tidilo.parser.ArticleAccessBlocked
import me.bubblespark.tidilo.parser.ArticleContentUnavailable
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** How a failed page fetch of a queued bookmark is counted, and when it is tried again. */
class EnrichmentFailureTest {
    @Test fun permanentFailures() {
        listOf(ArticleHttpFailure(404), ArticleHttpFailure(410), ArticleHttpFailure(403), IOException("Unable to resolve host"),
            IllegalArgumentException("Article is not HTML"), ArticleAccessBlocked(), ArticleContentUnavailable()
        ).forEach { assertEquals(it.toString(), EnrichmentFailure.PERMANENT, enrichmentFailure(it)) }
    }

    @Test fun transientFailures() {
        listOf(ArticleHttpFailure(503), ArticleHttpFailure(429), ArticleHttpFailure(408), SocketTimeoutException(),
            IOException("Connection reset"), IllegalStateException("boom")
        ).forEach { assertEquals(it.toString(), EnrichmentFailure.TRANSIENT, enrichmentFailure(it)) }
    }

    @Test fun noAllowedNetwork_countsNoAttempt() {
        assertEquals(EnrichmentFailure.NO_ATTEMPT, enrichmentFailure(EnrichmentNetworkUnavailable()))
    }

    @Test fun retryTimes() {
        val now = 1_000_000L
        assertEquals(now + 15 * 60_000, nextRetryAt(attemptsBefore = 0, now))
        assertEquals(now + 60 * 60_000, nextRetryAt(attemptsBefore = 1, now))
        assertNull(nextRetryAt(attemptsBefore = 2, now))
    }
}
