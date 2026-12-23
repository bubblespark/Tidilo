package me.bubblespark.tidilo.data

import android.content.Intent
import android.os.SystemClock
import android.view.MotionEvent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ShareReceiverActivity
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.withAppLanguage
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
        val description = hasContentDescription(context.withAppLanguage().getString(text))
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
