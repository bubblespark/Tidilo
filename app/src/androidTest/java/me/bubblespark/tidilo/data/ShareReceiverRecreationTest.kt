package me.bubblespark.tidilo.data

import android.content.Intent
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ShareReceiverActivity
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.withAppLanguage
import me.bubblespark.tidilo.data.db.AppDatabase
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Rule
import org.junit.Test

class ShareReceiverRecreationTest {
    @get:Rule val composeRule = createEmptyComposeRule()

    @Test fun recreationWhileSavingFetchesThePageOnce() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val bookmarks = AppDatabase.getInstance(context).bookmarkDao()
        val animation = AppConfig.shareAnimationEnabled.value
        val server = SharedPageServer()
        fun awaitShown(text: Int) {
            val description = hasContentDescription(context.withAppLanguage().getString(text))
            composeRule.waitUntil(8_000) { composeRule.onAllNodes(description).fetchSemanticsNodes().isNotEmpty() }
        }
        try {
            AppConfig.setShareAnimationEnabled(true)
            ActivityScenario.launch<ShareReceiverActivity>(
                Intent(context, ShareReceiverActivity::class.java).setAction(Intent.ACTION_SEND).setType("text/plain")
                    .putExtra(Intent.EXTRA_TEXT, server.url)).use { scenario ->
                server.awaitRequest()
                scenario.recreate()
                awaitShown(R.string.discover_saving)
                server.release()
                awaitShown(R.string.share_saved)
                composeRule.waitUntil(8_000) { scenario.state == Lifecycle.State.DESTROYED }
            }
            assertEquals(1, server.articleRequests)
            assertNotNull(runBlocking { bookmarks.getBookmarkByUrl(server.url) })
        } finally {
            server.close()
            AppConfig.setShareAnimationEnabled(animation)
            runBlocking { bookmarks.getBookmarkByUrl(server.url)?.let { bookmarks.deleteById(it.id) } }
        }
    }
}
