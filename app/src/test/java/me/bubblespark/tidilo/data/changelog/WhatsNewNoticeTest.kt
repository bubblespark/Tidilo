package me.bubblespark.tidilo.data.changelog

import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.config.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

class WhatsNewNoticeTest {
    private var seen: String? = "1.0.0"
    private var fresh = false
    private var changelog: (AppLanguage) -> String = { language ->
        "## [1.1.0] - 2026-02-03\n\n### New\n\n- **Title ${language.code}**: Text.\n"
    }

    /** One process: the stored version outlives it, the rest does not. */
    private fun launch(version: String = "1.1.0") = WhatsNewNotice(
        currentVersion = version,
        readSeenVersion = { seen },
        writeSeenVersion = { seen = it },
        isFreshInstallation = { fresh },
        readChangelog = { changelog(it) },
        ioDispatcher = Dispatchers.Unconfined
    )

    private suspend fun WhatsNewNotice.loaded(language: AppLanguage = AppLanguage.ENGLISH): ChangelogRelease? {
        load(language)
        return release.value
    }

    @Test fun showsTheCurrentVersionAfterAnUpdate() = runTest {
        assertEquals("1.1.0", launch().loaded()?.version)
        assertEquals("1.0.0", seen)
    }

    @Test fun showsOnAnUpdateFromAVersionThatStoredNothing() = runTest {
        seen = null
        assertNotNull(launch().loaded())
    }

    @Test fun showsNothingForTheSeenVersion() = runTest {
        seen = "1.1.0"
        assertNull(launch().loaded())
    }

    @Test fun freshInstallationCountsAsSeen() = runTest {
        seen = null
        fresh = true
        assertNull(launch().loaded())
        assertEquals("1.1.0", seen)
    }

    @Test fun versionWithoutASectionCountsAsSeen() = runTest {
        assertNull(launch(version = "1.2.0").loaded())
        assertEquals("1.2.0", seen)
    }

    @Test fun unreadableFileStaysUnseen() = runTest {
        changelog = { throw IOException("missing") }
        assertNull(launch().loaded())
        assertEquals("1.0.0", seen)
    }

    @Test fun markSeenHidesItForGood() = runTest {
        val notice = launch()
        assertNotNull(notice.loaded())
        notice.markSeen()
        assertNull(notice.release.value)
        assertNull(notice.loaded())
        assertNull(launch().loaded())
    }

    @Test fun skipHidesItUntilALaterLaunch() = runTest {
        val notice = launch()
        assertNotNull(notice.loaded())
        notice.skipThisLaunch()
        assertNull(notice.release.value)
        assertNull(notice.loaded())
        assertNotNull(launch().loaded())
    }

    @Test fun reloadsInTheChosenLanguage() = runTest {
        val notice = launch()
        for (language in AppLanguage.entries) {
            assertEquals("Title ${language.code}", notice.loaded(language)?.sections?.single()?.entries?.single()?.title)
        }
    }
}
