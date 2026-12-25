package me.bubblespark.tidilo.ui.screens.settings

import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.notifications.FailureText
import me.bubblespark.tidilo.data.rss.RssAlreadySubscribed
import me.bubblespark.tidilo.data.rss.RssHttpFailure
import me.bubblespark.tidilo.data.rss.RssInvalidFeedUrl
import me.bubblespark.tidilo.data.rss.RssRegistrationNotSaved
import me.bubblespark.tidilo.data.rss.RssSubscriptionChanged
import me.bubblespark.tidilo.data.rss.RssWifiUnavailable
import me.bubblespark.tidilo.data.rss.savingRegistration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Test

class RegistrationErrorTextTest {
    @Test
    fun everyKnownFailureHasLocalizedText() {
        mapOf(
            RssAlreadySubscribed() to R.string.rss_error_already_registered,
            RssInvalidFeedUrl() to R.string.rss_error_invalid_url,
            RssSubscriptionChanged() to R.string.common_action_failed,
            RssHttpFailure(404) to R.string.notification_failure_not_found,
            RssWifiUnavailable() to R.string.notification_failure_network,
            java.net.UnknownHostException("example.invalid") to R.string.notification_failure_network,
            IllegalArgumentException("Expected RSS, Atom, or RDF XML") to R.string.notification_failure_not_a_feed
        ).forEach { (error, text) -> assertEquals(error.toString(), FailureText(text), registrationErrorText(error)) }
    }

    @Test
    fun aLocalFailureIsNotExplainedAsOneOfTheSite() {
        listOf("connection pool has been closed", "database or disk is full", "timeout waiting for lock").forEach { message ->
            for (cause in listOf(IllegalStateException(message), java.net.SocketException(message))) {
                val error = assertThrows(RssRegistrationNotSaved::class.java) { savingRegistration { throw cause } }
                assertEquals(message, FailureText(R.string.notification_failure_feed_not_saved), registrationErrorText(error))
            }
        }
    }

    @Test
    fun refusalsAndCancellationPassThrough() {
        for (error in listOf(RssAlreadySubscribed(), RssSubscriptionChanged(), kotlinx.coroutines.CancellationException("Stopped"))) {
            assertSame(error, assertThrows(error.javaClass) { savingRegistration { throw error } })
        }
    }
}
