package me.bubblespark.tidilo.ui.util

import android.content.Context
import android.content.res.Configuration
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.v2.runComposeUiTest
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Locale
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.CacheStorageSnapshot
import me.bubblespark.tidilo.data.CollectionCounts
import me.bubblespark.tidilo.ui.screens.settings.StorageContent
import me.bubblespark.tidilo.ui.screens.settings.StorageLoad
import me.bubblespark.tidilo.ui.theme.TidiloTheme
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * Verifies English singular/plural and Japanese localized plural resolution plus Storage caller wiring.
 * Lives in androidTest because Robolectric is not a dependency, so real Android Resources locale resolution requires a device.
 */
@OptIn(ExperimentalTestApi::class)
class ResourcePluralsTest {

    private fun localizedContext(locale: Locale): Context {
        val base = InstrumentationRegistry.getInstrumentation().targetContext
        val config = Configuration(base.resources.configuration).apply { setLocale(locale) }
        return base.createConfigurationContext(config)
    }

    @Test
    fun englishAndJapanesePluralsResolveExpectedText() {
        val en = localizedContext(Locale.US)
        val ja = localizedContext(Locale.JAPAN)

        assertEquals(
            "RSS import completed.\nSaved directly: 0 items.",
            en.resources.getQuantityString(R.plurals.notification_rss_complete_body, 0, 0)
        )
        assertEquals(
            "RSS import completed.\nSaved directly: 1 item.",
            en.resources.getQuantityString(R.plurals.notification_rss_complete_body, 1, 1)
        )
        assertEquals(
            "RSS import completed.\nSaved directly: 2 items.",
            en.resources.getQuantityString(R.plurals.notification_rss_complete_body, 2, 2)
        )
        assertEquals(
            "RSSの取得が完了しました。\n直接保存: 0件",
            ja.resources.getQuantityString(R.plurals.notification_rss_complete_body, 0, 0)
        )
        assertEquals(
            "RSSの取得が完了しました。\n直接保存: 1件",
            ja.resources.getQuantityString(R.plurals.notification_rss_complete_body, 1, 1)
        )
        assertEquals(
            "RSSの取得が完了しました。\n直接保存: 2件",
            ja.resources.getQuantityString(R.plurals.notification_rss_complete_body, 2, 2)
        )

        for (count in listOf(0, 1, 2)) {
            assertEquals("$count selected", en.resources.getQuantityString(R.plurals.tag_selection_subtitle, count, count))
            assertEquals("${count}件選択中", ja.resources.getQuantityString(R.plurals.tag_selection_subtitle, count, count))
        }

        assertEquals("0 image files", en.resources.getQuantityString(R.plurals.summary_files, 0, 0))
        assertEquals("1 image file", en.resources.getQuantityString(R.plurals.summary_files, 1, 1))
        assertEquals("2 image files", en.resources.getQuantityString(R.plurals.summary_files, 2, 2))
        assertEquals("0個の画像ファイル", ja.resources.getQuantityString(R.plurals.summary_files, 0, 0))
        assertEquals("1個の画像ファイル", ja.resources.getQuantityString(R.plurals.summary_files, 1, 1))
        assertEquals("2個の画像ファイル", ja.resources.getQuantityString(R.plurals.summary_files, 2, 2))

        assertEquals(
            "This feed has 0 saved articles. Re-registering resumes the same feed.",
            en.resources.getQuantityString(R.plurals.rss_register_existing_count, 0, 0)
        )
        assertEquals(
            "This feed has 1 saved article. Re-registering resumes the same feed.",
            en.resources.getQuantityString(R.plurals.rss_register_existing_count, 1, 1)
        )
        assertEquals(
            "This feed has 2 saved articles. Re-registering resumes the same feed.",
            en.resources.getQuantityString(R.plurals.rss_register_existing_count, 2, 2)
        )
        assertEquals(
            "保存済み記事が0件あります。再登録すると同じフィードとして継続します。",
            ja.resources.getQuantityString(R.plurals.rss_register_existing_count, 0, 0)
        )
        assertEquals(
            "保存済み記事が1件あります。再登録すると同じフィードとして継続します。",
            ja.resources.getQuantityString(R.plurals.rss_register_existing_count, 1, 1)
        )
        assertEquals(
            "保存済み記事が2件あります。再登録すると同じフィードとして継続します。",
            ja.resources.getQuantityString(R.plurals.rss_register_existing_count, 2, 2)
        )

        val now = 1_792_500_000_000L
        assertEquals("1 minute ago", TimeFormatter.formatRelativeTime(now - TimeFormatter.ONE_MINUTE_MS, en, now))
        assertEquals("2 minutes ago", TimeFormatter.formatRelativeTime(now - 2 * TimeFormatter.ONE_MINUTE_MS, en, now))
        assertEquals("1 hour ago", TimeFormatter.formatRelativeTime(now - TimeFormatter.ONE_HOUR_MS, en, now))
        assertEquals("2 hours ago", TimeFormatter.formatRelativeTime(now - 2 * TimeFormatter.ONE_HOUR_MS, en, now))
        assertEquals("1 day ago", TimeFormatter.formatRelativeTime(now - TimeFormatter.ONE_DAY_MS, en, now))
        assertEquals("2 days ago", TimeFormatter.formatRelativeTime(now - 2 * TimeFormatter.ONE_DAY_MS, en, now))

        assertEquals("1分前", TimeFormatter.formatRelativeTime(now - TimeFormatter.ONE_MINUTE_MS, ja, now))
        assertEquals("2分前", TimeFormatter.formatRelativeTime(now - 2 * TimeFormatter.ONE_MINUTE_MS, ja, now))
        assertEquals("1時間前", TimeFormatter.formatRelativeTime(now - TimeFormatter.ONE_HOUR_MS, ja, now))
        assertEquals("2時間前", TimeFormatter.formatRelativeTime(now - 2 * TimeFormatter.ONE_HOUR_MS, ja, now))
        assertEquals("1日前", TimeFormatter.formatRelativeTime(now - TimeFormatter.ONE_DAY_MS, ja, now))
        assertEquals("2日前", TimeFormatter.formatRelativeTime(now - 2 * TimeFormatter.ONE_DAY_MS, ja, now))
    }

    @Test
    fun storageContentRendersSingularAndPluralFileCounts() = runComposeUiTest {
        val en = localizedContext(Locale.US)
        setContent {
            CompositionLocalProvider(
                LocalContext provides en,
                LocalConfiguration provides en.resources.configuration,
                LocalResources provides en.resources
            ) {
                TidiloTheme(blurEnabled = false, dynamicColor = false) {
                    StorageContent(
                        counts = StorageLoad.Ready(CollectionCounts(active = 1, trash = 0)),
                        cache = StorageLoad.Ready(
                            CacheStorageSnapshot(ogFiles = 1, ogBytes = 1024, iconFiles = 2, iconBytes = 512)
                        ),
                        onNavigateBack = {}
                    )
                }
            }
        }
        onNode(hasText("1 image file"), useUnmergedTree = true).assertExists()
        onNode(hasText("2 image files"), useUnmergedTree = true).assertExists()
    }
}
