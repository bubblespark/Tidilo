package me.bubblespark.tidilo.data.notifications

import android.content.res.Resources
import androidx.annotation.StringRes
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.DuplicateUrlException
import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.ImportSaveException
import me.bubblespark.tidilo.data.ImportTaskErrorMessages
import me.bubblespark.tidilo.data.InvalidImportUrlException
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_MESSAGE
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_REQUIRED
import me.bubblespark.tidilo.data.rss.RSS_INVALID_REDIRECT
import me.bubblespark.tidilo.data.rss.RSS_REGISTRATION_NOT_SAVED
import me.bubblespark.tidilo.data.rss.RSS_TOO_LARGE_PREFIX
import me.bubblespark.tidilo.data.rss.RSS_TOO_MANY_REDIRECTS
import me.bubblespark.tidilo.parser.ArticleAccessBlocked
import me.bubblespark.tidilo.parser.ArticleContentUnavailable
import me.bubblespark.tidilo.parser.RssFeedParser
import me.bubblespark.tidilo.parser.TOO_MANY_ARTICLE_REDIRECTS
import me.bubblespark.tidilo.parser.WebArticleExtractor

/** User-facing cause of an unresolved import or feed failure, derived from its stored diagnostic text. */
enum class FailureReason(@StringRes val explanationRes: Int) {
    SERVER_UNAVAILABLE(R.string.notification_failure_server_unavailable),
    RATE_LIMITED(R.string.notification_failure_rate_limited),
    ACCESS_DENIED(R.string.notification_failure_access_denied),
    NOT_FOUND(R.string.notification_failure_not_found),
    HTTP_OTHER(R.string.notification_failure_http_other),
    SECURE_CONNECTION(R.string.notification_failure_secure_connection),
    NETWORK(R.string.notification_failure_network),
    LOCAL_NETWORK_PERMISSION(R.string.notification_failure_local_network_permission),
    NOT_A_FEED(R.string.notification_failure_not_a_feed),
    INCOMPLETE_FEED(R.string.notification_failure_incomplete_feed),
    TOO_LARGE(R.string.notification_failure_too_large),
    BROKEN_REDIRECT(R.string.notification_failure_broken_redirect),
    NO_CONTENT(R.string.notification_failure_no_content),
    FEED_NOT_SAVED(R.string.notification_failure_feed_not_saved),
    SAVE_FAILED(R.string.notification_failure_save_failed),
    UNKNOWN(R.string.notification_failure_unknown)
}

private val HTTP_STATUS = Regex("""\bHTTP(?: error)? (\d{3})\b""", RegexOption.IGNORE_CASE)

private val BROKEN_REDIRECT_MESSAGES = setOf(RSS_INVALID_REDIRECT, RSS_TOO_MANY_REDIRECTS, TOO_MANY_ARTICLE_REDIRECTS)

/**
 * Classifies the raw diagnostic stored with a failure. Rules are ordered: host-bearing network messages are
 * matched before SSL keywords so host names such as `ssl.example.com` cannot change the result.
 */
fun classifyFailure(raw: String?): FailureReason {
    val text = raw?.trim().orEmpty()
    if (text.isEmpty()) return FailureReason.UNKNOWN
    // The repository prefixes local save failures; the wrapped message must not change the explanation.
    if (text.startsWith(ImportTaskErrorMessages.SAVE_FAILURE_PREFIX)) return FailureReason.SAVE_FAILED
    if (text.startsWith(RSS_REGISTRATION_NOT_SAVED)) return FailureReason.FEED_NOT_SAVED
    if (text == LOCAL_NETWORK_PERMISSION_REQUIRED || text == LOCAL_NETWORK_PERMISSION_MESSAGE) {
        return FailureReason.LOCAL_NETWORK_PERMISSION
    }
    HTTP_STATUS.find(text)?.let { match ->
        return when (match.groupValues[1].toInt()) {
            500, 502, 503, 504 -> FailureReason.SERVER_UNAVAILABLE
            429 -> FailureReason.RATE_LIMITED
            401, 403 -> FailureReason.ACCESS_DENIED
            404, 410 -> FailureReason.NOT_FOUND
            else -> FailureReason.HTTP_OTHER
        }
    }
    if (text == ArticleAccessBlocked.MESSAGE) return FailureReason.ACCESS_DENIED
    if (text in RssFeedParser.NOT_A_FEED_MESSAGES) return FailureReason.NOT_A_FEED
    if (text == RssFeedParser.INCOMPLETE_MESSAGE) return FailureReason.INCOMPLETE_FEED
    if (text.startsWith(RSS_TOO_LARGE_PREFIX) || text == WebArticleExtractor.TOO_LARGE_MESSAGE) return FailureReason.TOO_LARGE
    if (text in BROKEN_REDIRECT_MESSAGES) return FailureReason.BROKEN_REDIRECT
    val lower = text.lowercase()
    return when {
        listOf(
            "unable to resolve host",
            "failed to connect",
            "unable to reach host",
            "no internet connection",
            "network request failed",
            "waiting for wi-fi",
            "connection refused",
            "connection reset",
            "err_name_not_resolved",
            "err_internet_disconnected",
            "err_address_unreachable",
            "err_network_changed",
            "err_connection_",
            "err_timed_out",
            "err_quic_protocol",
            "quic protocol connection failed"
        ).any { it in lower } -> FailureReason.NETWORK
        listOf("ssl", "certificat", "handshake", "trust anchor", "err_ssl_", "err_cert_").any { it in lower } -> FailureReason.SECURE_CONNECTION
        listOf("timed out", "timeout", "exceeded 30 seconds", "connection").any { it in lower } -> FailureReason.NETWORK
        text == ArticleContentUnavailable.MESSAGE || text == WebArticleExtractor.NOT_HTML_MESSAGE -> FailureReason.NO_CONTENT
        else -> FailureReason.UNKNOWN
    }
}

/** One localized sentence for a failure; [arg] fills the placeholder of [res], if it has one. */
data class FailureText(@StringRes val res: Int, val arg: Any? = null) {
    fun resolve(resources: Resources): String =
        if (arg == null) resources.getString(res) else resources.getString(res, arg)
}

/** The sentence for places that do not show the diagnostic itself, so it carries what [raw] adds to the reason. */
fun failureText(raw: String?): FailureText {
    val text = raw?.trim().orEmpty()
    return when (val reason = classifyFailure(text)) {
        FailureReason.HTTP_OTHER -> FailureText(R.string.failure_http_other, HTTP_STATUS.find(text)?.groupValues?.get(1))
        FailureReason.UNKNOWN ->
            if (text.isEmpty()) FailureText(R.string.failure_unknown) else FailureText(R.string.failure_unknown_detail, text)
        else -> FailureText(reason.explanationRes)
    }
}

/** The sentence for a page that could not be added at all. */
fun importErrorText(error: Throwable): FailureText = when {
    error is ImportSaveException -> FailureText(FailureReason.SAVE_FAILED.explanationRes)
    error is InvalidImportUrlException -> FailureText(R.string.notification_import_no_url)
    error is DuplicateUrlException && error.message == ImportNotificationMessages.DUPLICATE_IN_LIBRARY ->
        FailureText(R.string.notification_history_duplicate_library)
    error is DuplicateUrlException -> FailureText(R.string.notification_history_duplicate_queue)
    else -> failureText(notificationErrorDetail(error))
}
