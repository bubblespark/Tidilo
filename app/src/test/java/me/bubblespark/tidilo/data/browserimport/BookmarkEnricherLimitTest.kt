package me.bubblespark.tidilo.data.browserimport

import kotlinx.coroutines.delay
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.StubBookmarkDao
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentDao
import me.bubblespark.tidilo.data.db.BookmarkEnrichmentEntity
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.fakeAppDatabase
import me.bubblespark.tidilo.data.unusedDaoProxy
import me.bubblespark.tidilo.parser.ArticleHttpFailure
import org.junit.Assert.assertEquals
import org.junit.Test

/** How many pages of added browser bookmarks are fetched at the same time. */
class BookmarkEnricherLimitTest {
    private val rows = List(10) { BookmarkEnrichmentEntity("b$it") }.associateBy { it.bookmarkId }.toMutableMap()

    private val queue = object : BookmarkEnrichmentDao by unusedDaoProxy() {
        override suspend fun due(now: Long, limit: Int) =
            rows.values.filter { it.state == BookmarkEnrichmentEntity.WAITING }.take(limit)
        override suspend fun update(row: BookmarkEnrichmentEntity) { rows[row.bookmarkId] = row }
    }

    private val bookmarks = object : StubBookmarkDao() {
        override suspend fun getBookmarkById(id: String) =
            BookmarkEntity(id, "Title $id", "https://$id.example/", "", createdAt = 1, updatedAt = 1)
    }

    @Test fun atMostFourPagesAreFetchedAtOnce() = runTest {
        var running = 0
        var most = 0
        val fetched = mutableSetOf<String>()
        val database = fakeAppDatabase(bookmarkDao = bookmarks, bookmarkEnrichmentDao = queue)

        BookmarkEnricher(database, fetch = { url ->
            fetched += url
            most = maxOf(most, ++running)
            delay(50)
            running--
            // A page that is gone ends its row without the Room transaction that fills a bookmark.
            throw ArticleHttpFailure(404)
        }, clock = { 0 }).run()

        assertEquals(4, most)
        assertEquals(10, fetched.size)
        assertEquals(setOf(BookmarkEnrichmentEntity.FAILED), rows.values.map { it.state }.toSet())
    }
}
