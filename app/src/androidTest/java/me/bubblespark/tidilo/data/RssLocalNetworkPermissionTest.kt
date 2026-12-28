package me.bubblespark.tidilo.data

import androidx.compose.ui.test.performClick
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_REQUIRED
import me.bubblespark.tidilo.data.rss.RssLocalNetworkPermissionRequired
import org.junit.Assert.assertEquals
import org.junit.Test

/** Feeds in the home network, which Android 17 blocks until the user allows access. */
class RssLocalNetworkPermissionTest : RssSettingsTestBase() {
    private val old = "http://192.168.1.10/old"
    private val new = "http://192.168.1.10/new"

    @Test fun localNetworkPermissionIsAskedAndTheFeedWorksAfterwards() {
        runBlocking {
            db.rssDao().putFeed(RssFeedEntity("old", old, title(old), enabled = false, error = LOCAL_NETWORK_PERMISSION_REQUIRED))
        }
        val requests = CopyOnWriteArrayList<String>()
        respond = { url ->
            requests += url
            if (requests.size == 1) throw RssLocalNetworkPermissionRequired()
            feedPage(url)
        }
        show()
        find(button(string(R.string.rss_local_network_permission_allow))).performClick()
        waitFor("the blocked feed to be fetched") { feedFetches.toList() == listOf("old") && activeFeeds().singleOrNull()?.enabled == true }

        addFeed(new)
        awaitSubscribed(old, new)
        assertEquals(listOf(new, new), requests.toList())
        assertEquals(List(2) { android.Manifest.permission.ACCESS_LOCAL_NETWORK }, permissionRequests.toList())
    }
}
