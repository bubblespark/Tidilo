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
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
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
import me.bubblespark.tidilo.data.rss.RssSettings
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsScreen
import me.bubblespark.tidilo.ui.screens.settings.RssSettingsViewModel
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.rules.RuleChain
import org.junit.runners.model.Statement

/**
 * RSS settings with its real ViewModel and repositories, on a database in memory. The network, background work, and
 * the screens Android opens (permissions, file pickers) are replaced. Buttons are touched as a user would.
 */
abstract class RssSettingsTestBase {
    protected val composeRule = createAndroidComposeRule<ComponentActivity>()
    /** The Activity, and with it the ViewModel, is gone before the state below it is restored. */
    @get:Rule val rules: RuleChain = RuleChain.outerRule { test, _ -> isolated(test) }.around(composeRule)
    protected val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    internal val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val preferences = RssPreferences.getInstance(context)
    private val notificationPrefs = context.getSharedPreferences(NOTIFICATION_PREFS_NAME, Context.MODE_PRIVATE)
    private val feeds by lazy { db.rssDao().observeFeeds().stateIn(scope, SharingStarted.Eagerly, emptyList()) }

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

    /** Each step is undone even if another one, or undoing it, fails. */
    private fun isolated(test: Statement) = object : Statement() {
        override fun evaluate() = try {
            withTestWorkManager(context) { withDefaultSettings { withPermissionNotRequested(test::evaluate) } }
        } finally {
            scope.cancel()
            db.close()
        }
    }

    private fun withDefaultSettings(block: () -> Unit) {
        val saved = runBlocking { preferences.initialize(); preferences.state.value }
        try {
            runBlocking { preferences.save(RssSettings(RssFetchInterval.OFF, wifiOnly = true)) }
            block()
        } finally {
            runBlocking { preferences.save(saved) }
        }
    }

    private fun withPermissionNotRequested(block: () -> Unit) {
        val key = KEY_NOTIFICATION_PERMISSION_REQUESTED
        val saved = if (notificationPrefs.contains(key)) notificationPrefs.getBoolean(key, false) else null
        try {
            assertTrue(notificationPrefs.edit().remove(key).commit())
            block()
        } finally {
            val restore = notificationPrefs.edit().remove(key)
            saved?.let { restore.putBoolean(key, it) }
            assertTrue(restore.commit())
        }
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
        val activity = composeRule.activity
        val model = ViewModelProvider(activity, viewModelFactory {
            initializer {
                RssSettingsViewModel(activity.application, SavedStateHandle(), rss,
                    networkStateOverride = { true to onWifi }, enqueueManualFetch = { manualFetches += it; null }, opml = opml)
            }
        })[RssSettingsViewModel::class.java]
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

    /** Kept current by Room, so a wait can check it on every frame without a query. */
    internal fun activeFeeds(): List<RssFeedEntity> = feeds.value.filterNot { it.deleted }
    protected fun awaitSubscribed(vararg urls: String) = waitFor("subscribed to ${urls.toList()}") {
        activeFeeds().map { it.url }.toSet() == urls.toSet()
    }

    internal fun awaitSaved(settings: RssSettings) {
        waitFor("$settings to be saved") { preferences.state.value == settings }
        assertEquals(settings, runBlocking { RssPreferences(context).run { initialize(); state.value } })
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
