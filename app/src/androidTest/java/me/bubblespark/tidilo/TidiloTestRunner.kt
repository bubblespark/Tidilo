package me.bubblespark.tidilo

import android.app.Application
import androidx.test.runner.AndroidJUnitRunner
import me.bubblespark.tidilo.data.AiCoreStatusStore
import me.bubblespark.tidilo.data.cache.IconDownloadResult
import me.bubblespark.tidilo.data.cache.IconHtmlDiscoveryResult
import me.bubblespark.tidilo.data.cache.MediaCacheStore
import me.bubblespark.tidilo.data.changelog.WhatsNewNotice

/**
 * Installs an offline media cache before the app starts, so no test reaches the network for
 * og:image or favicon bytes. Tests that need specific bytes build their own [MediaCacheStore].
 * Also installs an empty, read-only [AiCoreStatusStore], so every test sees the Detail AI action
 * whatever the device reports and no launch check writes the device's preferences.
 * Also installs a [WhatsNewNotice] whose version is already seen, so its sheet never covers an app under test.
 */
class TidiloTestRunner : AndroidJUnitRunner() {
    override fun callApplicationOnCreate(app: Application) {
        MediaCacheStore.initialize(
            MediaCacheStore(
                cacheRootDir = app.cacheDir,
                ogImageDownloader = { null },
                iconHttpDownloader = { IconDownloadResult(null, hasServerContact = true) },
                iconHtmlDiscoverer = { IconHtmlDiscoveryResult(emptyList(), hasServerContact = true) }
            )
        )
        AiCoreStatusStore.initialize(AiCoreStatusStore(initial = null, persist = null))
        WhatsNewNotice.initialize(
            WhatsNewNotice(
                currentVersion = BuildConfig.VERSION_NAME,
                readSeenVersion = { BuildConfig.VERSION_NAME },
                writeSeenVersion = {},
                isFreshInstallation = { false },
                readChangelog = { "" }
            )
        )
        super.callApplicationOnCreate(app)
    }
}
