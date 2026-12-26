package me.bubblespark.tidilo.data

import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.rss.RssFetchInterval
import me.bubblespark.tidilo.data.rss.RssHttpFailure
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.RssSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Managing feeds, choosing when to fetch, and a failed action in RSS settings. */
class RssSettingsScreenTest : RssSettingsTestBase() {
    private val first = "https://rss-settings.example/first"
    private val second = "https://rss-settings.example/second"

    @Test fun feedIsAddedEditedTurnedOffAndDeleted() {
        allowPermissions = false
        show(notificationsAllowed = false)
        addFeed(first)
        await(inDialog(string(R.string.rss_fetch_now))).performClick()
        await(inDialog(string(R.string.rss_notification_permission_allow))).performClick()
        waitFor("the notification permission request") { permissionRequests.isNotEmpty() }
        awaitSubscribed(first)
        assertEquals(activeFeeds().map { it.id }, feedFetches.toList())

        find(button(title(first))).performClick()
        enterUrl(second)
        await(inDialog(string(R.string.rss_later))).performClick()
        awaitSubscribed(second)
        assertEquals(listOf(android.Manifest.permission.POST_NOTIFICATIONS), permissionRequests.toList())

        find(button(string(R.string.rss_enabled)) and isToggleable()).performClick()
        waitFor("the feed to be off") { !activeFeeds().single().enabled }

        find(button(title(second))).performTouchInput { longClick() }
        await(inDialog(string(R.string.rss_delete))).performClick()
        awaitSubscribed()
        await(hasText(string(R.string.rss_first_feed_title)))
    }

    @Test fun fetchScheduleIsSavedAndMobileDataNeedsConsent() {
        fun saved() = runBlocking { RssPreferences(context).run { initialize(); state.value } }
        runBlocking { db.rssDao().putFeed(RssFeedEntity("feed", first, "Feed")) }
        onWifi = false
        show()
        find(button(string(R.string.rss_auto_fetch))).performClick()
        await(button(plural(R.plurals.rss_fetch_interval_hours, 6)) and hasAnyAncestor(isPopup())).performClick()
        waitFor("the interval to be saved") { saved() == RssSettings(RssFetchInterval.HOURS_6, wifiOnly = true) }

        find(button(string(R.string.rss_fetch_now))).performClick()
        val useMobileData = await(inDialog(string(R.string.rss_manual_use_mobile)))
        assertTrue("Mobile data needs consent", manualFetches.isEmpty())
        useMobileData.performClick()
        waitFor("one fetch with mobile data") { manualFetches.toList() == listOf(true) }

        find(button(string(R.string.rss_wifi_only)) and isToggleable()).performClick()
        waitFor("Wi-Fi only to be off") { saved() == RssSettings(RssFetchInterval.HOURS_6, wifiOnly = false) }
        find(button(string(R.string.rss_fetch_now))).performClick()
        waitFor("a fetch without a question") { manualFetches.size == 2 }
    }

    @Test fun failedActionShowsWhyInsideTheScreen() {
        runBlocking { (1..12).forEach { db.rssDao().putFeed(RssFeedEntity("feed$it", "$first$it", "Feed $it")) } }
        respond = { throw RssHttpFailure(404) }
        show()
        find(button(string(R.string.rss_opml_save)))
        addFeed(second)
        val message = await(hasText(string(R.string.notification_failure_not_found))).fetchSemanticsNode()
        val addButton = await(button(string(R.string.rss_add_feed))).fetchSemanticsNode()
        assertTrue("The whole message must be on the screen", isWhole(message))
        assertTrue("The message must not lie under the Add button", message.boundsInRoot.bottom <= addButton.boundsInRoot.top)
        assertEquals(12, activeFeeds().size)
    }

    private fun isWhole(node: SemanticsNode) =
        node.boundsInRoot.height >= node.size.height - 1 && node.boundsInRoot.width >= node.size.width - 1
}
