package me.bubblespark.tidilo.data

import android.animation.ValueAnimator
import android.os.ParcelFileDescriptor
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.CollectionEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.CacheVisualSource
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.resolveInitialFeedVisual
import me.bubblespark.tidilo.ui.screens.library.LibraryFilterMode
import me.bubblespark.tidilo.ui.screens.library.LibraryScreen
import me.bubblespark.tidilo.ui.screens.library.LibraryViewModel
import me.bubblespark.tidilo.ui.screens.library.SearchScreen
import me.bubblespark.tidilo.ui.screens.library.cardItem
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

/** Library's views and Search light a moving background in card colors with the color their own card shows. */
class LibraryOverviewLightTest {
    @get:Rule val composeRule = createAndroidComposeRule<ComponentActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val lighting = AmbientLightingState()
    private val feed = RssFeedEntity("light-feed", "https://feed.example/rss", "Feed", enabled = false, siteUrl = "https://feed.example/")

    @Test fun eachViewUsesTheColorOfItsCard() = withLibrary { library, icons, vm ->
        fun light() = lighting.colorOf(AmbientLightingState.LIBRARY_ROOT_OWNER)
        composeRule.runOnUiThread { vm.setFilterMode(LibraryFilterMode.DOMAIN) }
        show(icons) { LibraryScreen(viewModel = vm) }
        val domainColor = icons.resolveInstantDomainAccentColor("saved.example")
        val feedColor = resolveInitialFeedVisual(feed, icons).color
        await("the domain's color") { light() == domainColor }

        composeRule.runOnUiThread { vm.setFilterMode(LibraryFilterMode.RSS) }
        await("the feed's color") { light() == feedColor }

        composeRule.runOnUiThread { vm.setFilterMode(LibraryFilterMode.COLLECTION) }
        await("no color without a collection") { light() == null }
        library.db.collectionDao().insertAll(listOf(CollectionEntity("light-amber", "Amber", "", "folder", null, 6, 1, 1)))
        await("the collection's card") { vm.collectionState.value.rows.isNotEmpty() }
        val collectionColor = vm.collectionState.value.rows.single().cardItem().accentColor
        await("the collection's color") { light() == collectionColor }
        assertEquals("the views need different colors", 3, setOf(domainColor, feedColor, collectionColor).size)

        composeRule.runOnUiThread { AppConfig.setBackgroundMotion(BackgroundMotion.NONE) }
        await("no light without a motion") { light() == null }
    }

    @Test fun clearingASearchDropsTheColorOfItsResults() = withLibrary { _, icons, vm ->
        fun light() = lighting.colorOf(AmbientLightingState.SEARCH_OWNER)
        composeRule.runOnUiThread { vm.onSearchQueryChanged("article") }
        show(icons) { SearchScreen(viewModel = vm) }
        await("the result's color") { light() == icons.resolveInstantDomainAccentColor("saved.example") }

        composeRule.runOnUiThread { vm.clearSearchQuery() }
        await("no color beside the history") { light() == null }
    }

    private fun show(icons: CacheVisualSource, content: @Composable () -> Unit) = composeRule.setContent {
        TidiloTheme(darkTheme = true, dynamicColor = false, blurEnabled = false) {
            CompositionLocalProvider(LocalAmbientLighting provides lighting, LocalCacheVisualSource provides icons, content = content)
        }
    }

    private fun withLibrary(test: suspend (InMemoryLibrary, CacheVisualSource, LibraryViewModel) -> Unit): Unit = runBlocking {
        val context = composeRule.activity
        val motion = AppConfig.backgroundMotion.value
        val palette = AppConfig.backgroundPalette.value
        val animatorScale = Settings.Global.getString(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE)
        val library = InMemoryLibrary(context)
        val caches = TestMediaCache(context)
        try {
            // The background follows cards only while the device allows animations.
            shell("settings put global animator_duration_scale 1")
            await("animations on") { ValueAnimator.areAnimatorsEnabled() }
            library.awaitReady()
            library.db.withTransaction {
                library.db.rssDao().putFeed(feed)
                library.db.bookmarkDao().insertAll(listOf(
                    BookmarkEntity("light-domain", "Domain article", "https://saved.example/a", "", createdAt = 1, updatedAt = 1),
                    BookmarkEntity("light-rss", "Feed article", "https://saved.example/b", "", createdAt = 1, updatedAt = 1, rssFeedId = feed.id)
                ))
            }
            AppConfig.setBackgroundMotion(BackgroundMotion.AURORA)
            AppConfig.setBackgroundPalette(BackgroundPalette.CARDS)
            test(library, caches.source, library.viewModel())
        } finally {
            AppConfig.setBackgroundMotion(motion)
            AppConfig.setBackgroundPalette(palette)
            shell(if (animatorScale == null) "settings delete global animator_duration_scale" else "settings put global animator_duration_scale $animatorScale")
            caches.close()
            library.close()
        }
    }

    /** Steps the test clock: Compose draws no frame while a test only sleeps. */
    private fun await(what: String, condition: () -> Boolean) = composeRule.waitUntil(what, 10_000) { condition() }

    private fun shell(command: String): String =
        ParcelFileDescriptor.AutoCloseInputStream(instrumentation.uiAutomation.executeShellCommand(command))
            .bufferedReader().use { it.readText().trim() }
}
