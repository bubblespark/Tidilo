package me.bubblespark.tidilo.data.notifications

import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.DuplicateUrlException
import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.ImportSaveException
import me.bubblespark.tidilo.data.ImportTaskErrorMessages
import me.bubblespark.tidilo.data.InvalidImportUrlException
import me.bubblespark.tidilo.data.notifications.FailureReason.*
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_REQUIRED
import me.bubblespark.tidilo.data.rss.RssLocalNetworkPermissionRequired
import me.bubblespark.tidilo.parser.ArticleAccessBlocked
import me.bubblespark.tidilo.parser.ArticleContentUnavailable
import me.bubblespark.tidilo.parser.RssFeedParser
import org.junit.Assert.assertEquals
import org.junit.Test

class FailureReasonTest {
    @Test fun httpCodesInEveryStoredForm() {
        val expected = mapOf(500 to SERVER_UNAVAILABLE, 502 to SERVER_UNAVAILABLE, 503 to SERVER_UNAVAILABLE,
            504 to SERVER_UNAVAILABLE, 429 to RATE_LIMITED, 401 to ACCESS_DENIED, 403 to ACCESS_DENIED,
            404 to NOT_FOUND, 410 to NOT_FOUND, 418 to HTTP_OTHER, 301 to HTTP_OTHER)
        listOf("Article HTTP %d", "HTTP %d", "HTTP error %d").forEach { form ->
            expected.forEach { (code, reason) ->
                val raw = form.format(code)
                assertEquals(raw, reason, classifyFailure(raw))
            }
        }
    }

    @Test fun numbersOutsideAnHttpTokenDoNotMatch() {
        assertEquals(TOO_LARGE, classifyFailure("Response exceeds limit of 503 bytes"))
    }

    @Test fun networkAndSecureConnection() {
        assertEquals(SECURE_CONNECTION, classifyFailure("SSL connection error"))
        assertEquals(SECURE_CONNECTION, classifyFailure("SSL handshake failed"))
        assertEquals(SECURE_CONNECTION, classifyFailure("Trust anchor for certification path not found."))
        listOf("Article acquisition timed out", "RSS request exceeded 30 seconds", "Connection failed",
            "Connection closed unexpectedly", "Unable to resolve host").forEach {
            assertEquals(it, NETWORK, classifyFailure(it))
        }
    }

    @Test fun hostNamesDoNotTriggerOtherReasons() {
        assertEquals(NETWORK, classifyFailure("Unable to resolve host: ssl.example.com"))
        assertEquals(NETWORK, classifyFailure("failed to connect to timeout.example.com/203.0.113.1 (port 443)"))
    }

    @Test fun contentAndSaveFailures() {
        assertEquals(ACCESS_DENIED, classifyFailure(ArticleAccessBlocked.MESSAGE))
        assertEquals(NO_CONTENT, classifyFailure(ArticleContentUnavailable.MESSAGE))
        assertEquals(SAVE_FAILED, classifyFailure("Bookmark persistence failed: disk I/O error"))
    }

    @Test fun cronetAndMappedNetworkDiagnostics() {
        listOf(
            "Exception in CronetUrlRequest: net::ERR_NAME_NOT_RESOLVED, ErrorCode=1, internalErrorCode=-105, Retryable=false",
            "Exception in CronetUrlRequest: net::ERR_INTERNET_DISCONNECTED, ErrorCode=2",
            "Exception in CronetUrlRequest: net::ERR_CONNECTION_TIMED_OUT, ErrorCode=6",
            "No internet connection",
            "Unable to reach host",
            "QUIC protocol connection failed",
            "Exception in CronetUrlRequest: net::ERR_QUIC_PROTOCOL_ERROR, ErrorCode=10"
        ).forEach { assertEquals(it, NETWORK, classifyFailure(it)) }

        listOf(
            "Exception in CronetUrlRequest: net::ERR_SSL_PROTOCOL_ERROR, ErrorCode=11",
            "Exception in CronetUrlRequest: net::ERR_CERT_AUTHORITY_INVALID, ErrorCode=11"
        ).forEach { assertEquals(it, SECURE_CONNECTION, classifyFailure(it)) }
    }

    @Test fun saveFailurePrefixWinsOverUnderlyingMessage() {
        listOf("connection pool has been closed", "timeout waiting for lock", "SSL error", "HTTP 503")
            .map { "${ImportTaskErrorMessages.SAVE_FAILURE_PREFIX}: $it" }
            .forEach { assertEquals(it, SAVE_FAILED, classifyFailure(it)) }
        assertEquals(NETWORK, classifyFailure("connection pool has been closed"))
        // Stored rows already carry this exact prefix.
        assertEquals("Bookmark persistence failed", ImportTaskErrorMessages.SAVE_FAILURE_PREFIX)
    }

    @Test fun localNetworkPermissionInBothStoredForms() {
        // Feeds store the sentinel; article tasks store the exception message.
        listOf(LOCAL_NETWORK_PERMISSION_REQUIRED, RssLocalNetworkPermissionRequired().message).forEach {
            assertEquals(it, LOCAL_NETWORK_PERMISSION, classifyFailure(it))
        }
    }

    @Test fun blankAndNullAreUnknown() {
        listOf(null, "", "   ", "RSS feed is unavailable", "Could not fetch article").forEach {
            assertEquals(it.toString(), UNKNOWN, classifyFailure(it))
        }
    }

    @Test fun pagesThatAreNotFeeds() {
        listOf("<html><body>Home</body></html>", "", "<rss></rss>").forEach { body ->
            val error = runCatching { RssFeedParser.parse(body, "https://example.com/") }.exceptionOrNull()
            assertEquals(body, NOT_A_FEED, classifyFailure(error?.message))
        }
    }

    @Test fun causesTheAppDetectedItself() {
        mapOf("Too many feed redirects" to BROKEN_REDIRECT, "Invalid feed redirect" to BROKEN_REDIRECT,
            "Too many article redirects" to BROKEN_REDIRECT, "Incomplete feed XML" to INCOMPLETE_FEED,
            "Response exceeds limit of 2097152 bytes" to TOO_LARGE, "Article HTML exceeds 2 MB" to TOO_LARGE
        ).forEach { (raw, reason) -> assertEquals(raw, reason, classifyFailure(raw)) }
    }

    @Test fun textWithoutTheDiagnosticKeepsWhatItAdds() {
        assertEquals(FailureText(R.string.notification_failure_not_found), failureText("HTTP 404"))
        assertEquals(FailureText(R.string.failure_http_other, "418"), failureText("Article HTTP 418"))
        assertEquals(FailureText(R.string.failure_unknown_detail, "Stream was reset"), failureText("Stream was reset"))
        listOf(null, "", "  ").forEach { assertEquals(FailureText(R.string.failure_unknown), failureText(it)) }
    }

    @Test fun importErrorsHaveTheirOwnText() {
        assertEquals(FailureText(R.string.notification_import_no_url), importErrorText(InvalidImportUrlException()))
        assertEquals(FailureText(R.string.notification_history_duplicate_library),
            importErrorText(DuplicateUrlException(ImportNotificationMessages.DUPLICATE_IN_LIBRARY)))
        assertEquals(FailureText(R.string.notification_history_duplicate_queue),
            importErrorText(DuplicateUrlException(ImportNotificationMessages.DUPLICATE_IN_QUEUE)))
        listOf("database or disk is full (code 13 SQLITE_FULL)", "connection pool has been closed", null).forEach {
            assertEquals(it, FailureText(R.string.notification_failure_save_failed), importErrorText(ImportSaveException(Exception(it))))
        }
        assertEquals(FailureText(R.string.notification_failure_network),
            importErrorText(java.net.SocketTimeoutException("Article acquisition timed out")))
    }

    @Test fun everyReasonHasItsOwnExplanation() {
        assertEquals(FailureReason.entries.size, FailureReason.entries.map { it.explanationRes }.toSet().size)
    }
}
