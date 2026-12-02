package me.bubblespark.tidilo.data

import android.graphics.Bitmap
import androidx.test.platform.app.InstrumentationRegistry
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.junit.Assert.*
import org.junit.After
import org.junit.Test

class OgImageRecoveryTest {
    private var downloader: suspend (String) -> ByteArray? = { error("Unexpected og:image download: $it") }
    private val cache = TestMediaCache(
        InstrumentationRegistry.getInstrumentation().targetContext,
        ogImage = { downloader(it) }
    )
    private val images = cache.store.ogImages
    private val layout = cache.store.layout

    @After
    fun cleanup() = cache.close()

    @Test fun restrictedRssRequestDoesNotBorrowConcurrentManualDownload() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val bytes = imageBytes()
        downloader = { entered.complete(Unit); release.await(); bytes }
        val page = "https://example.com/article"
        val image = "https://cdn.example.com/permission.png"
        val manual = async { images.loadOrFetchOgImage(page, "example.com", image) }
        entered.await()
        var restrictedCalls = 0
        val restricted = object : me.bubblespark.tidilo.parser.ArticleNetwork {
            override val scopeKey = "rss:wifi-only"
            override suspend fun fetch(url: String): me.bubblespark.tidilo.parser.ArticleResponse {
                restrictedCalls++
                throw me.bubblespark.tidilo.data.rss.RssWifiUnavailable()
            }
        }
        assertNull(withTimeout(5000) { images.loadOrFetchOgImage(page, "example.com", image, restricted) })
        assertEquals(1, restrictedCalls)
        release.complete(Unit)
        assertNotNull(withTimeout(5000) { manual.await() })
        // Once permission-independent cache data exists, the RSS caller may use it without networking.
        assertNotNull(images.loadOrFetchOgImage(page, "example.com", image, restricted))
        assertEquals(1, restrictedCalls)
    }

    private fun imageBytes(): ByteArray {
        val bitmap = Bitmap.createBitmap(40, 20, Bitmap.Config.ARGB_8888)
        bitmap.eraseColor(android.graphics.Color.BLUE)
        return ByteArrayOutputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
            bitmap.recycle()
            it.toByteArray()
        }
    }

    @Test
    fun retentionDeletionRejectsInflightImageAndPreservesUnrelatedLatest() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val bytes = imageBytes()
        val page = "https://example.com/rss"
        val image = "https://example.com/retained-cover"
        val key = OgImageManager.computeImageKey(image)
        downloader = { entered.complete(Unit); release.await(); bytes }
        val old = async { images.loadOrFetchOgImage(page, "example.com", image) }
        entered.await()
        images.deleteUnreferencedImage("example.com", key, true)
        release.complete(Unit)
        assertNull(withTimeout(5000) { old.await() })
        assertFalse(layout.ogImageFile(key).exists())
        downloader = { bytes }
        assertNotNull(images.loadOrFetchOgImage(page, "example.com", image))
        val latest = layout.domainLatestOgImageFile("example.com")
        latest.writeText("unrelated")
        images.deleteUnreferencedImage("example.com", key, true)
        assertEquals("unrelated", latest.readText())
        assertNull(images.getCachedOgImageBitmap("example.com", key))
    }

    @Test
    fun concurrentImportAndCardsShareOneCompressedImage() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val calls = AtomicInteger()
        val bytes = imageBytes()
        downloader = {
            calls.incrementAndGet(); entered.complete(Unit); release.await(); bytes
        }
        val page = "https://example.com/article"
        val image = "https://cdn.example.com/cover.png"
        val importing = async { images.processAndSaveOgImage(page, image) }
        entered.await()
        val cards = (0 until 5).map { async {
            images.loadOrFetchOgImage(page, "example.com", image)
        } }
        release.complete(Unit)
        assertTrue(withTimeout(5000) { importing.await() })
        cards.awaitAll().forEach { assertNotNull(it); assertEquals(40, it!!.width) }
        assertEquals(1, calls.get())
        val file = layout.ogImageFile(OgImageManager.computeImageKey(image))
        assertTrue(file.length() in 1 until 50 * 1024)
        images.clearMemoryCache()
        assertNotNull(images.loadOgImage("example.com", file.name))
        assertNull(images.getCachedOgImageBitmap("example.com", "different.webp"))
        assertNull(images.loadOgImage("example.com", "different.webp"))
    }

    @Test
    fun corruptDiskImageIsFetchedAgainAndBlankUrlNeverUsesLatest() = runBlocking {
        val image = "https://example.com/cover.png"
        val file = layout.ogImageFile(OgImageManager.computeImageKey(image))
        file.writeText("corrupt")
        val calls = AtomicInteger()
        val bytes = imageBytes()
        downloader = { calls.incrementAndGet(); bytes }
        assertNotNull(images.loadOrFetchOgImage("https://example.com/a", "example.com", image))
        assertEquals(1, calls.get())
        assertNull(images.loadOrFetchOgImage("https://example.com/b", "example.com", "  "))
    }

    @Test
    fun invalidImageIsSuppressedUntilCacheClear() = runBlocking {
        val calls = AtomicInteger()
        downloader = { calls.incrementAndGet(); byteArrayOf(1, 2, 3) }
        repeat(2) {
            assertNull(images.loadOrFetchOgImage("https://example.com/a", "example.com", "/broken"))
        }
        assertEquals(1, calls.get())
        images.clearImageCache()
        val bytes = imageBytes()
        downloader = { calls.incrementAndGet(); bytes }
        assertNotNull(images.loadOrFetchOgImage("https://example.com/a", "example.com", "/broken"))
        assertEquals(2, calls.get())
    }

    @Test
    fun clearWhileDownloadingPreventsOldFilesAndAllowsRetry() = runBlocking {
        val entered = CompletableDeferred<Unit>()
        val release = CompletableDeferred<Unit>()
        val bytes = imageBytes()
        downloader = {
            entered.complete(Unit)
            withContext(NonCancellable) { release.await() }
            bytes
        }
        val old = async { images.loadOrFetchOgImage("https://example.com/a", "example.com", "/cover") }
        entered.await()
        images.clearImageCache()
        release.complete(Unit)
        assertNull(withTimeout(5000) { old.await() })
        assertNull(images.getCachedOgImageBitmap("example.com", OgImageManager.computeImageKey("https://example.com/cover")))
        assertFalse(layout.ogImageFile(OgImageManager.computeImageKey("https://example.com/cover")).exists())
        downloader = { bytes }
        assertNotNull(images.loadOrFetchOgImage("https://example.com/a", "example.com", "/cover"))
    }

    @Test
    fun exactImageUpdatesEmittedOnCompletion() = runBlocking {
        val image = "https://example.com/revision.png"
        val key = OgImageManager.computeImageKey(image)
        val bytes = imageBytes()
        downloader = { bytes }
        val completed = async(start = CoroutineStart.UNDISPATCHED) {
            cache.store.revisionBus.observeExactImageUpdates(key).first()
        }
        assertNotNull(images.loadOrFetchOgImage("https://example.com/a", "example.com", image))
        assertEquals(key, withTimeout(5000) { completed.await() })
    }

    @Test
    fun specificMissNeverUsesAnotherBookmarksLatestImage() = runBlocking {
        val bitmap = Bitmap.createBitmap(16, 16, Bitmap.Config.ARGB_8888)
        layout.domainLatestOgImageFile("example.com").outputStream().use {
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)
        }
        bitmap.recycle()
        assertNull(images.loadOgImage("example.com", "missing.webp"))
    }
}
