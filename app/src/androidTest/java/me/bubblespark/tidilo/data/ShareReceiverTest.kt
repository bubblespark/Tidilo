package me.bubblespark.tidilo.data

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ShareReceiverActivity
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.db.AppDatabase
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test

/** The share window over a page whose answer the test holds back. */
class ShareReceiverTest {
    @get:Rule val composeRule = createEmptyComposeRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val bookmarks = AppDatabase.getInstance(context).bookmarkDao()
    private val server = SharedPageServer()
    private var animation = true

    @Before fun remember() { animation = AppConfig.shareAnimationEnabled.value }

    @After fun clean(): Unit = runBlocking {
        server.close()
        AppConfig.setShareAnimationEnabled(animation)
        bookmarks.getBookmarkByUrl(server.url)?.let { bookmarks.deleteById(it.id) }
    }

    private fun share() = ActivityScenario.launch<ShareReceiverActivity>(
        Intent(context, ShareReceiverActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_TEXT, server.url))

    private fun awaitShown(text: Int) {
        val description = hasContentDescription(context.getString(text))
        composeRule.waitUntil(8_000) { composeRule.onAllNodes(description).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun ActivityScenario<*>.awaitClosed() =
        composeRule.waitUntil(8_000) { state == Lifecycle.State.DESTROYED }

    private fun awaitBookmark() = runBlocking {
        withTimeout(8_000) { while (bookmarks.getBookmarkByUrl(server.url) == null) delay(100) }
    }

    @Test fun indicatorBecomesTheCardAndTheWindowCloses() {
        AppConfig.setShareAnimationEnabled(true)
        share().use { scenario ->
            server.awaitRequest()
            awaitShown(R.string.discover_saving)
            server.release()
            awaitShown(R.string.share_saved)
            awaitBookmark()
            scenario.awaitClosed()
        }
        assertEquals(1, server.articleRequests)
    }

    @Test fun aTouchOutsideClosesTheWindowAndThePageIsStillSaved() {
        AppConfig.setShareAnimationEnabled(true)
        share().use { scenario ->
            server.awaitRequest()
            awaitShown(R.string.discover_saving)
            scenario.onActivity {
                val now = SystemClock.uptimeMillis()
                val touch = MotionEvent.obtain(now, now, MotionEvent.ACTION_OUTSIDE, 0f, 0f, 0)
                it.dispatchTouchEvent(touch)
                touch.recycle()
            }
            scenario.awaitClosed()
            server.release()
            awaitBookmark()
        }
    }

    @Test fun withoutTheAnimationNothingWaitsForTheSave() {
        AppConfig.setShareAnimationEnabled(false)
        share().use { scenario ->
            scenario.awaitClosed()
            server.awaitRequest()
            server.release()
            awaitBookmark()
        }
    }
}

/** Serves one article on this device and holds every answer to it until [release]. */
private class SharedPageServer : AutoCloseable {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val requested = CountDownLatch(1)
    private val released = CountDownLatch(1)
    private val count = AtomicInteger()
    val url = "http://127.0.0.1:${socket.localPort}/article-${UUID.randomUUID()}"
    val articleRequests: Int get() = count.get()

    private val worker = thread(isDaemon = true, name = "shared-page-server") {
        while (!socket.isClosed) {
            try {
                socket.accept().use { client ->
                    val input = client.getInputStream().bufferedReader()
                    val isArticle = "/article-" in input.readLine().orEmpty()
                    while (!input.readLine().isNullOrEmpty()) { /* Read through the HTTP headers. */ }
                    if (isArticle) {
                        count.incrementAndGet()
                        requested.countDown()
                        released.await(20, TimeUnit.SECONDS)
                    }
                    val body = if (isArticle) "<html><head><title>Shared</title></head><body><article><p>Shared page.</p></article></body></html>" else ""
                    val status = if (isArticle) "200 OK" else "404 Not Found"
                    client.getOutputStream().apply {
                        write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray())
                        flush()
                    }
                }
            } catch (_: IOException) { /* Closing the socket ends the loop. */ }
        }
    }

    fun awaitRequest() = check(requested.await(10, TimeUnit.SECONDS)) { "The page was not requested" }

    fun release() = released.countDown()

    override fun close() {
        release()
        socket.close()
        worker.join(1_000)
    }
}
