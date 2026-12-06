package me.bubblespark.tidilo.data

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.rss.LOCAL_NETWORK_PERMISSION_REQUIRED
import me.bubblespark.tidilo.data.rss.RssHttpPage
import me.bubblespark.tidilo.data.rss.RssLocalNetworkPermissionRequired
import me.bubblespark.tidilo.data.rss.RssRepository
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsScreen
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

/** The ACCESS_LOCAL_NETWORK prompt offered by feed registration and by a blocked feed's card. */
class RssLocalNetworkPermissionTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val activity get() = composeRule.activity
    private val context get() = activity.applicationContext
    private val db = Room.inMemoryDatabaseBuilder(
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java
    ).build()
    private val requests = AtomicInteger()
    private val launches = AtomicInteger()
    private val enqueued = CopyOnWriteArrayList<String>()

    @After fun closeDb() = db.close()

    // The runtime permission exists only on API 37+; below it access is implied and no prompt is launched.
    @Before fun requireApi37() = assumeTrue(android.os.Build.VERSION.SDK_INT >= 37)

    /** The first request is blocked by the OS; requests after the grant succeed. */
    private fun repository() = RssRepository(context, db, requestOverride = { url, _, _ ->
        if (requests.getAndIncrement() == 0) throw RssLocalNetworkPermissionRequired()
        RssHttpPage(200, url, "<rss version=\"2.0\"><channel><title>LAN feed</title><link>http://192.168.1.10</link>" +
            "<description>Feed</description></channel></rss>")
    }, scheduleChanged = {}, enqueueInitial = { id, _, _ -> enqueued += id })

    private fun registryOwner(granted: Boolean) = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                assertEquals(android.Manifest.permission.ACCESS_LOCAL_NETWORK, input)
                launches.incrementAndGet()
                dispatchResult(requestCode, granted)
            }
        }
    }

    private fun show(model: RssSettingsViewModel, granted: Boolean) = composeRule.setContent {
        TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner(granted)) {
                RssSettingsScreen(onNavigateBack = {}, model = model, isNotificationPermissionGranted = { true })
            }
        }
    }

    private fun model() = RssSettingsViewModel(activity.application, SavedStateHandle(), repository(),
        networkStateOverride = { true to true })

    @Test fun grantedPermissionRetriesRegistration(): Unit = runBlocking {
        val model = model()
        show(model, granted = true)
        model.saveFeed(null, "http://192.168.1.10/feed")
        composeRule.waitUntil(5_000) { runBlocking { db.rssDao().feedByUrl("http://192.168.1.10/feed") } != null }
        assertEquals(1, launches.get())
        assertEquals(2, requests.get())
    }

    @Test fun deniedPermissionShowsMessageWithoutRegistering(): Unit = runBlocking {
        val model = model()
        show(model, granted = false)
        model.saveFeed(null, "http://192.168.1.10/feed")
        val message = activity.getString(R.string.rss_local_network_permission_required)
        composeRule.waitUntil(5_000) { model.error.value == message }
        assertEquals(1, launches.get())
        assertEquals(1, requests.get())
        assertNull(db.rssDao().feedByUrl("http://192.168.1.10/feed"))
    }

    @Test fun cardAllowGrantsAndRefetchesBlockedFeed(): Unit = runBlocking {
        val feed = RssFeedEntity("lan", "http://192.168.1.10/feed", "LAN feed", enabled = false,
            error = LOCAL_NETWORK_PERMISSION_REQUIRED)
        db.rssDao().putFeed(feed)
        show(model(), granted = true)
        composeRule.awaitNode(hasText(activity.getString(R.string.rss_local_network_permission_required)))
        composeRule.clickNode(composeRule.revealRssRow(hasText(activity.getString(R.string.rss_local_network_permission_allow))))
        composeRule.waitUntil(5_000) { enqueued.contains(feed.id) }
        assertEquals(1, launches.get())
        assertTrue(requireNotNull(db.rssDao().feed(feed.id)).enabled)
    }
}
