package me.bubblespark.tidilo.data.browserimport

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import java.io.IOException
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.ImportNotificationMessages
import me.bubblespark.tidilo.data.PublishedSource
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity.Companion.FAILED
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.DiscoverSnapshotMetaEntity
import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import me.bubblespark.tidilo.parser.WebArticle
import me.bubblespark.tidilo.parser.WebArticleExtractor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** How the queue of added browser bookmarks is drained, filled, retried, and summarized. */
class BookmarkEnricherTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val db: AppDatabase = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
    private val queue = db.bookmarkEnrichmentDao()
    private var now = 1_800_000_000_000
    private val pages = mutableMapOf<String, suspend () -> WebArticle>()
    private val enricher = BookmarkEnricher(db, fetch = { url -> pages.getValue(url)() }, clock = { now })

    @After fun tearDown() = db.close()

    private fun page(description: String = "From the page", body: String = "A first sentence. A second one.") =
        WebArticleExtractor.extractHtml("https://a.example/", """<html><head><title>Page title</title>
            <meta name="description" content="$description"><meta property="og:image" content="https://a.example/i.png">
            <meta name="datePublished" content="2026-12-31"><meta name="keywords" content="Compose, Room"><meta property="og:type" content="article"></head>
            <body><article><p>$body</p></article></body></html>""")

    private suspend fun queued(id: String, url: String = "https://$id.example/", createdAt: Long = 10, description: String = ""): BookmarkEntity {
        val bookmark = BookmarkEntity(id, "Title $id", url, description, createdAt = createdAt, updatedAt = createdAt, note = "Note")
        db.bookmarkDao().insertAll(listOf(bookmark))
        queue.insertAll(listOf(BookmarkEnrichmentEntity(id)))
        return bookmark
    }

    private suspend fun row(id: String) = queue.all().singleOrNull { it.bookmarkId == id }

    @Test fun fillsEmptyFields_andKeepsTheRest(): Unit = runBlocking {
        val before = queued("a")
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("a", 0, "Kotlin"),
            EntityCandidateEntity("a", 0, "Acme", source = CandidateSource.MODEL, percentage = 0.8)))
        val article = page()
        pages[before.url] = { article }

        assertTrue(enricher.run())

        val after = db.bookmarkDao().getBookmarkById("a")!!
        assertEquals("From the page", after.description)
        assertEquals("https://a.example/i.png", after.ogImageUrl)
        assertEquals(article.classification.category?.id, after.category)
        assertTrue(after.category != null)
        assertEquals(before.copy(description = after.description, ogImageUrl = after.ogImageUrl, category = after.category,
            subcategory = after.subcategory, published = after.published).withSearchFields(), after)
        assertEquals(article.article.published, after.published)
        assertEquals(PublishedSource.PAGE, after.published?.source)
        val (pageTags, names) = db.entityCandidateDao().forBookmark("a").partition { it.source == CandidateSource.PAGE }
        assertEquals(listOf("Kotlin", "Compose", "Room"), pageTags.map { it.value })
        assertEquals(listOf("Acme"), names.map { it.value })
        assertNull(row("a"))
    }

    @Test fun noPageDescription_usesTheBodyLead(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = { page(description = "") }

        enricher.run()

        assertTrue(db.bookmarkDao().getBookmarkById("a")!!.description.startsWith("A first sentence."))
    }

    @Test fun editedDescriptionAndClassification_areKept(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = {
            // The user edits while the page is being fetched.
            db.bookmarkDao().insertOrUpdate(db.bookmarkDao().getBookmarkById("a")!!.copy(description = "Mine", category = "Tech"))
            page()
        }

        enricher.run()

        val after = db.bookmarkDao().getBookmarkById("a")!!
        assertEquals("Mine", after.description)
        assertEquals("Tech", after.category)
        assertEquals("https://a.example/i.png", after.ogImageUrl)
    }

    @Test fun deletedWhileFetching_isSkipped(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = {
            db.bookmarkDao().deleteById("a")
            page()
        }

        assertTrue(enricher.run())

        assertNull(db.bookmarkDao().getBookmarkById("a"))
        assertTrue(queue.all().isEmpty())
    }

    @Test fun transientFailures_retryTwiceThenFail(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = { throw IOException("Connection reset") }

        enricher.run()
        assertEquals(BookmarkEnrichmentEntity("a", attempts = 1, retryAt = now + 15 * 60_000), row("a"))
        enricher.run()
        assertEquals(1, row("a")!!.attempts)

        now += 15 * 60_000
        enricher.run()
        assertEquals(BookmarkEnrichmentEntity("a", attempts = 2, retryAt = now + 60 * 60_000), row("a"))
        now += 60 * 60_000
        enricher.run()
        assertEquals(FAILED, row("a")!!.state)
        assertEquals(3, row("a")!!.attempts)
    }

    @Test fun permanentFailure_failsAtOnce(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = { throw ArticleHttpFailure(404) }

        enricher.run()

        assertEquals(FAILED, row("a")!!.state)
        assertTrue(db.bookmarkDao().getBookmarkById("a") != null)
    }

    @Test fun noAllowedNetwork_countsNoAttemptAndStops(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = { throw EnrichmentNetworkUnavailable() }

        assertFalse(enricher.run())

        assertEquals(BookmarkEnrichmentEntity("a"), row("a"))
    }

    @Test fun dueRowsComeNewestFirst(): Unit = runBlocking {
        queued("middle", createdAt = 2)
        queued("newest", createdAt = 3)
        queued("oldest", createdAt = 1)

        assertEquals(listOf("newest", "middle"), queue.due(now, limit = 2).map { it.bookmarkId })
    }

    @Test fun onlyDueRowsAreFetched(): Unit = runBlocking {
        val later = queued("a")
        queue.update(BookmarkEnrichmentEntity("a", attempts = 1, retryAt = now + 1))
        pages[later.url] = { error("must not fetch before retryAt") }

        assertTrue(enricher.run())

        assertEquals(now + 1, queue.earliestRetryAt())
    }

    @Test fun marksDiscoverStale_onlyWhenSomethingWasFilled(): Unit = runBlocking {
        db.discoverDao().upsertMeta(DiscoverSnapshotMetaEntity(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10, 2, true, 5))
        val failing = queued("a")
        pages[failing.url] = { throw ArticleHttpFailure(404) }
        enricher.run()
        assertFalse(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10)!!.stale)

        val filled = queued("b")
        pages[filled.url] = { page() }
        enricher.run()
        assertTrue(db.discoverDao().meta(DiscoverSnapshotMetaEntity.SCOPE_DAILY, 10)!!.stale)
    }

    @Test fun failedRows_stayUntilNothingWaits(): Unit = runBlocking {
        val failing = queued("a")
        pages[failing.url] = { throw ArticleHttpFailure(404) }
        val waiting = queued("b")
        pages[waiting.url] = { throw IOException("Connection reset") }

        enricher.run()

        assertFalse(enricher.finishIfDone())
        assertEquals(FAILED, row("a")!!.state)
        assertTrue(db.importNotificationDao().observeNotifications().first().isEmpty())
    }

    @Test fun summary_isOneRowWithoutUrl_andDeletesFailedRows(): Unit = runBlocking {
        repeat(300) { index ->
            val bookmark = queued("f$index")
            pages[bookmark.url] = { throw ArticleHttpFailure(404) }
        }

        enricher.run()
        assertTrue(enricher.finishIfDone())
        assertFalse(enricher.finishIfDone())

        val row = db.importNotificationDao().observeNotifications().first().single()
        assertEquals(300, ImportNotificationMessages.browserDetailsFailedCount(row.message))
        assertEquals("", row.url)
        assertEquals("", row.domain)
        assertTrue(queue.all().isEmpty())
        assertEquals(300, db.bookmarkDao().getCount())
        assertTrue(db.importTaskDao().getAllTasks().isEmpty())
    }

    @Test fun noFailures_noSummary(): Unit = runBlocking {
        val bookmark = queued("a")
        pages[bookmark.url] = { page() }

        enricher.run()

        assertFalse(enricher.finishIfDone())
        assertTrue(db.importNotificationDao().observeNotifications().first().isEmpty())
    }
}
