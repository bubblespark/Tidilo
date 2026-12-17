package me.bubblespark.tidilo.data

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.rss.RssAlreadySubscribed
import me.bubblespark.tidilo.data.rss.RssHttpPage
import me.bubblespark.tidilo.data.rss.RssRepository
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/** Registration options used when adding feeds from an OPML file. */
class RssOpmlRegistrationTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val url = "https://opml-registration.example/feed"
    private var requests = 0
    private val xml = """<rss><channel><title>Fixture</title><link>https://opml-registration.example/</link></channel></rss>"""
    private val repository = RssRepository(context, db, requestOverride = { request, _, _ ->
        requests++
        RssHttpPage(200, request, xml)
    }, scheduleChanged = {}, enqueueInitial = { _, _, _ -> })

    @After fun close() = db.close()

    @Test fun enabledFalse_isSavedDisabled(): Unit = runBlocking {
        val id = repository.register(url, enabled = false)
        assertFalse(db.rssDao().feed(id)!!.enabled)
    }

    @Test fun anySavedCount_resubscribesWithoutConsent(): Unit = runBlocking {
        val feed = RssFeedEntity("old", url, "Old", deleted = true, revision = 3)
        db.rssDao().putFeed(feed)
        listOf(1, 2).forEach {
            db.bookmarkDao().insertOrUpdate(BookmarkEntity("b$it", "Saved $it", "https://opml-registration.example/$it", "",
                createdAt = it.toLong(), updatedAt = it.toLong(), rssFeedId = feed.id))
        }
        val id = repository.register(url, anySavedCount = true)
        assertEquals(feed.id, id)
        val stored = db.rssDao().feed(id)!!
        assertFalse(stored.deleted)
        assertEquals(4, stored.revision)
    }

    @Test fun alreadySubscribed_throwsTypedAndChangesNothing(): Unit = runBlocking {
        val feed = RssFeedEntity("current", url, "Current", enabled = false, revision = 5)
        db.rssDao().putFeed(feed)
        try {
            repository.register(url, anySavedCount = true)
            fail("Already subscribed")
        } catch (_: RssAlreadySubscribed) {
        }
        assertEquals(feed, db.rssDao().feed(feed.id))
        assertEquals(0, requests)
    }

    @Test fun onLockedThrowing_makesNoRequest(): Unit = runBlocking {
        try {
            repository.register(url, onLocked = { throw CancellationException("Stopped") })
            fail("Cancelled")
        } catch (_: CancellationException) {
        }
        assertEquals(0, requests)
        assertNull(db.rssDao().feedByUrl(url))
    }
}
