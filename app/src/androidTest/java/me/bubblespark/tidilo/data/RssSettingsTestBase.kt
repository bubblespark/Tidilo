package me.bubblespark.tidilo.data

import android.content.Context
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.lifecycle.SavedStateHandle
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.backup.ContentResolverBackupDestination
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.notifications.KEY_NOTIFICATION_PERMISSION_REQUESTED
import me.bubblespark.tidilo.data.notifications.NOTIFICATION_PREFS_NAME
import me.bubblespark.tidilo.data.rss.OpmlRepository
import me.bubblespark.tidilo.data.rss.RssFetchInterval
import me.bubblespark.tidilo.data.rss.RssHttpPage
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.RssRepository
import me.bubblespark.tidilo.data.rss.RssScheduler
import me.bubblespark.tidilo.data.rss.RssSettings
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsScreen
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule

/**
 * RSS settings with its real ViewModel and repositories, on a database in memory. The network, background work, and
 * the screens Android opens (permissions, file pickers) are replaced. Buttons are touched as a user would.
 */
abstract class RssSettingsTestBase {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    protected val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    internal val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences = RssPreferences.getInstance(context)
    private val notificationPrefs = context.getSharedPreferences(NOTIFICATION_PREFS_NAME, Context.MODE_PRIVATE)
    private var savedRequested: Boolean? = null
    private lateinit var savedSettings: RssSettings

    /** Answers a feed request; replaced by tests of a failing server. */
    internal var respond: (String) -> RssHttpPage = ::feedPage
    protected var onWifi = true
    /** Feed IDs whose articles were requested. */
    protected val feedFetches = CopyOnWriteArrayList<String>()
    /** Fetch now requests; true allows mobile data. */
    protected val manualFetches = CopyOnWriteArrayList<Boolean>()
    protected val permissionRequests = CopyOnWriteArrayList<String>()
    protected var allowPermissions = true
    /** What the file picker returns; null is a cancelled picker. */
    protected var pickedFile: Uri? = null
    protected val pickersOpened = AtomicInteger()

    @Before fun resetSettings(): Unit = runBlocking {
        if (notificationPrefs.contains(KEY_NOTIFICATION_PERMISSION_REQUESTED)) {
            savedRequested = notificationPrefs.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false)
        }
        preferences.initialize()
        savedSettings = preferences.state.value
        assertTrue(notificationPrefs.edit().remove(KEY_NOTIFICATION_PERMISSION_REQUESTED).commit())
        preferences.save(RssSettings(RssFetchInterval.OFF, wifiOnly = true))
    }

    @After fun restoreSettings(): Unit = runBlocking {
        scope.cancel()
        preferences.save(savedSettings)
        RssScheduler.reschedule(context)
        val restore = notificationPrefs.edit().remove(KEY_NOTIFICATION_PERMISSION_REQUESTED)
        savedRequested?.let { restore.putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, it) }
        assertTrue(restore.commit())
        db.close()
    }

    internal fun feedPage(url: String) = RssHttpPage(200, url, "<rss version=\"2.0\"><channel><title>${title(url)}</title></channel></rss>")
    protected fun title(url: String) = "Feed ${url.substringAfterLast('/')}"
    protected fun string(id: Int) = context.getString(id)
    protected fun plural(id: Int, count: Int) = context.resources.getQuantityString(id, count, count)

    private val registryOwner = object : ActivityResultRegistryOwner {
        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(requestCode: Int, contract: ActivityResultContract<I, O>, input: I,
                options: ActivityOptionsCompat?) {
                if (contract is ActivityResultContracts.RequestPermission) {
                    permissionRequests += input as String
                    dispatchResult(requestCode, allowPermissions)
                } else {
                    pickersOpened.incrementAndGet()
                    dispatchResult(requestCode, pickedFile)
                }
            }
        }
    }

    protected fun show(notificationsAllowed: Boolean = true) {
        val rss = RssRepository(context, db, requestOverride = { url, _, _ -> respond(url) }, scheduleChanged = {},
            enqueueInitial = { id, _, _ -> feedFetches += id })
        val opml = OpmlRepository(scope, { url, enabled, onLocked ->
            rss.register(url, enabled = enabled, anySavedCount = true, onLocked = onLocked)
        }, rss::subscribedUrls, { rss.feeds.first().filterNot { it.deleted } }, { emptySet() },
            ContentResolverBackupDestination(context.contentResolver), { false })
        val model = RssSettingsViewModel(composeRule.activity.application, SavedStateHandle(), rss,
            networkStateOverride = { true to onWifi }, enqueueManualFetch = { manualFetches += it; null }, opml = opml)
        composeRule.setContent {
            TidiloTheme(darkTheme = false, dynamicColor = false, blurEnabled = false) {
                CompositionLocalProvider(LocalActivityResultRegistryOwner provides registryOwner) {
                    // The permission exists from API 37; the same path runs on every version here.
                    RssSettingsScreen(onNavigateBack = {}, model = model,
                        isNotificationPermissionGranted = { notificationsAllowed }, requiresLocalNetworkPermission = true)
                }
            }
        }
    }

    internal fun activeFeeds(): List<RssFeedEntity> = runBlocking { db.rssDao().activeFeeds() }
    protected fun awaitSubscribed(vararg urls: String) = waitFor("subscribed to ${urls.toList()}") {
        activeFeeds().map { it.url }.toSet() == urls.toSet()
    }

    protected fun waitFor(what: String, condition: () -> Boolean) = composeRule.waitUntil(what, 8_000, condition)

    protected fun await(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        waitFor(matcher.description) { composeRule.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty() }
        return composeRule.onAllNodes(matcher).onFirst()
    }

    protected fun button(label: String) = hasClickAction() and isEnabled() and (hasText(label) or hasContentDescription(label))
    protected fun inDialog(label: String) = button(label) and hasAnyAncestor(isDialog())

    /** A test touch reaches the list even under an open dialog; a finger does not. */
    private fun awaitNoDialog() = waitFor("no open dialog") { composeRule.onAllNodes(isDialog()).fetchSemanticsNodes().isEmpty() }

    /** Scrolls the node to the middle of the settings list, where it can be touched, and returns it. */
    protected fun find(matcher: SemanticsMatcher): SemanticsNodeInteraction {
        awaitNoDialog()
        // Stops as soon as the node is composed, which can still be below the edge of the screen.
        waitFor("${matcher.description} in the list") {
            runCatching { await(hasScrollToIndexAction()).performScrollToNode(matcher) }.isSuccess
        }
        val list = await(hasScrollToIndexAction())
        val target = await(matcher)
        fun middle(node: SemanticsNode) = node.positionInRoot.y + node.size.height / 2f
        val distance = middle(target.fetchSemanticsNode()) - middle(list.fetchSemanticsNode())
        list.performSemanticsAction(SemanticsActions.ScrollBy) { val _ = it(0f, distance) }
        return target
    }

    protected fun enterUrl(url: String) {
        await(hasSetTextAction()).performTextReplacement(url)
        await(inDialog(string(R.string.rss_save))).performScrollTo().performClick()
    }

    /** Uses the button that stays on screen while there are feeds. */
    protected fun addFeed(url: String) {
        awaitNoDialog()
        await(button(string(R.string.rss_add_feed))).performClick()
        enterUrl(url)
    }
}
