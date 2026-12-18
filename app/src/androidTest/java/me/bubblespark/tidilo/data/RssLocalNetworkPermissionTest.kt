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
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.backup.BackupDestination
import me.bubblespark.tidilo.data.rss.OpmlRepository
import me.bubblespark.tidilo.data.rss.OpmlState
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

private const val LAN_0 = "http://192.168.1.12/feed"
private const val LAN_1 = "http://192.168.1.10/feed"
private const val LAN_2 = "http://192.168.1.11/feed"

/** The ACCESS_LOCAL_NETWORK prompt offered by feed registration, by a blocked feed's card, and after an OPML run. */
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

    private val settingsOpened = AtomicInteger()

    @After fun closeDb() = db.close()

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

    /** [rationale] is what Android reports: true after an ordinary denial, false when it suppresses the prompt. */
    private fun show(model: RssSettingsViewModel, granted: Boolean, rationale: Boolean = true) = composeRule.setContent {
        TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner(granted)) {
                // Forced on so the prompt path runs on every API level, including API 34.
                RssSettingsScreen(onNavigateBack = {}, model = model, isNotificationPermissionGranted = { true },
                    requiresLocalNetworkPermission = true, localNetworkRationale = { rationale },
                    onOpenAppSettings = { settingsOpened.incrementAndGet() })
            }
        }
    }

    private fun model(rss: RssRepository = repository(), opml: OpmlRepository? = null) = if (opml == null) {
        RssSettingsViewModel(activity.application, SavedStateHandle(), rss, networkStateOverride = { true to true })
    } else {
        RssSettingsViewModel(activity.application, SavedStateHandle(), rss, networkStateOverride = { true to true }, opml = opml)
    }

    private val opmlScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val requested = CopyOnWriteArrayList<String>()

    /** Two LAN feeds in an OPML file; the OS blocks the first request only. */
    private fun opmlRun(): Pair<RssRepository, OpmlRepository> {
        val rss = RssRepository(context, db, requestOverride = { url, _, _ ->
            requested += url
            if (requests.getAndIncrement() == 0) throw RssLocalNetworkPermissionRequired()
            RssHttpPage(200, url, "<rss version=\"2.0\"><channel><title>LAN</title></channel></rss>")
        }, scheduleChanged = {}, enqueueInitial = { _, _, _ -> })
        val opml = OpmlRepository(opmlScope, { url, enabled, onLocked ->
            rss.register(url, enabled = enabled, anySavedCount = true, onLocked = onLocked)
        }, rss::subscribedUrls, { emptyList() }, { emptySet() }, opmlStorage(), { false })
        return rss to opml
    }

    private fun opmlStorage() = object : BackupDestination {
        private val file = """<opml version="2.0"><head/><body><outline xmlUrl="$LAN_1"/><outline xmlUrl="$LAN_2"/></body></opml>"""
        override fun displayName(target: String) = "feeds.opml"
        override fun isEmpty(target: String) = false
        override fun open(target: String): OutputStream = throw UnsupportedOperationException()
        override fun read(target: String): InputStream = file.byteInputStream()
        override fun delete(target: String) = Unit
    }

    private suspend fun OpmlRepository.startFromFile() {
        open("file")
        assertNull(start())
    }

    private suspend fun awaitSubscribed(vararg urls: String) = withTimeout(5_000) {
        db.rssDao().observeFeeds().first { feeds -> urls.all { url -> feeds.any { it.url == url && !it.deleted } } }
    }

    @After fun stopOpml() = opmlScope.cancel()

    /** Holds each permission prompt until the test answers it with [answer]. */
    private val heldPrompts = CopyOnWriteArrayList<Int>()
    private val heldRegistry = object : ActivityResultRegistry() {
        override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
            options: ActivityOptionsCompat?) {
            launches.incrementAndGet()
            heldPrompts += requestCode
        }
    }
    private fun answer(granted: Boolean) = composeRule.runOnUiThread {
        heldRegistry.dispatchResult(heldPrompts.removeAt(0), granted)
    }

    @Test fun opmlLocalNetworkWaitsForAnOpenSingleFeedPrompt(): Unit = runBlocking {
        val allowed = java.util.concurrent.atomic.AtomicBoolean(false)
        val rss = RssRepository(context, db, requestOverride = { url, _, _ ->
            if (!allowed.get()) throw RssLocalNetworkPermissionRequired()
            RssHttpPage(200, url, "<rss version=\"2.0\"><channel><title>LAN</title></channel></rss>")
        }, scheduleChanged = {}, enqueueInitial = { _, _, _ -> })
        val sharedOpml = OpmlRepository(opmlScope, { url, enabled, onLocked ->
            rss.register(url, enabled = enabled, anySavedCount = true, onLocked = onLocked)
        }, rss::subscribedUrls, { emptyList() }, { emptySet() }, opmlStorage(), { false })
        val model = model(rss, sharedOpml)
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides object : ActivityResultRegistryOwner {
                    override val activityResultRegistry = heldRegistry
                }) {
                    RssSettingsScreen(onNavigateBack = {}, model = model, isNotificationPermissionGranted = { true },
                        requiresLocalNetworkPermission = true, localNetworkRationale = { true })
                }
            }
        }
        // The single-feed prompt is open while the OPML run ends with blocked feeds.
        model.saveFeed(null, LAN_0)
        composeRule.waitUntil(5_000) { launches.get() == 1 }
        sharedOpml.startFromFile()
        withTimeout(5_000) { sharedOpml.state.first { it is OpmlState.Finished && it.result.localNetwork.size == 2 } }
        composeRule.waitForIdle()
        assertEquals(1, launches.get())
        allowed.set(true)
        answer(true)
        composeRule.waitUntil(5_000) { launches.get() == 2 }
        answer(true)
        awaitSubscribed(LAN_0, LAN_1, LAN_2)
        assertEquals(2, launches.get())
    }

    @Test fun opmlLocalNetworkGranted_rerunsOnlyThoseFeeds(): Unit = runBlocking {
        val (rss, opml) = opmlRun()
        show(model(rss, opml), granted = true)
        opml.startFromFile()
        composeRule.waitUntil(5_000) { launches.get() == 1 }
        awaitSubscribed(LAN_1, LAN_2)
        assertEquals(listOf(LAN_1, LAN_2, LAN_1), requested.toList())
        assertEquals(1, launches.get())
    }

    @Test fun opmlLocalNetworkPending_requestsAfterRecreation(): Unit = runBlocking {
        val (rss, opml) = opmlRun()
        opml.startFromFile()
        // The run ends while no RSS Settings screen exists.
        withTimeout(5_000) { opml.state.first { it is OpmlState.Finished && it.result.localNetwork.isNotEmpty() } }
        assertEquals(0, launches.get())
        show(model(rss, opml), granted = true)
        composeRule.waitUntil(5_000) { launches.get() == 1 }
        awaitSubscribed(LAN_1, LAN_2)
        assertEquals(1, launches.get())
    }

    @Test fun grantedPermissionRetriesRegistration(): Unit = runBlocking {
        val model = model()
        show(model, granted = true)
        model.saveFeed(null, "http://192.168.1.10/feed")
        // The prompt is launched from composition, so frames must advance before suspending on Room.
        composeRule.waitUntil(5_000) { launches.get() == 1 }
        withTimeout(5_000) { db.rssDao().observeFeeds().first { feeds -> feeds.any { it.url == "http://192.168.1.10/feed" } } }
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
        assertEquals(0, settingsOpened.get())
    }

    @Test fun suppressedPromptOpensAppSettings(): Unit = runBlocking {
        val model = model()
        show(model, granted = false, rationale = false)
        model.saveFeed(null, "http://192.168.1.10/feed")
        val message = activity.getString(R.string.rss_local_network_permission_settings)
        composeRule.waitUntil(5_000) { model.error.value == message }
        assertEquals(1, settingsOpened.get())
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
