package me.bubblespark.tidilo.data

import android.content.ContextWrapper
import java.io.File
import java.lang.reflect.Proxy
import java.nio.file.Files
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.cache.MediaCacheStore
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.db.RssDao
import me.bubblespark.tidilo.data.db.RssImageCleanupEntity
import me.bubblespark.tidilo.data.maintenance.LibraryMaintenanceRepository
import me.bubblespark.tidilo.data.maintenance.RETENTION_DAY_MS
import me.bubblespark.tidilo.data.maintenance.RSS_READ_DAYS
import me.bubblespark.tidilo.data.maintenance.RSS_UNREAD_DAYS
import me.bubblespark.tidilo.data.maintenance.ogImageExpired
import org.junit.Assert.*
import org.junit.Test

class RetentionPolicyTest {
    private val day = 86_400_000L

    @Test fun expireRssBookmarksPassesUnreadAndReadCutoffsAndDeletesRows() = runBlocking {
        val tempRoot = Files.createTempDirectory("retention_policy_test").toFile()
        try {
            val now = 60 * day
            val recordedCutoffs = mutableListOf<Pair<Long, Long>>()
            val enqueuedCleanups = mutableListOf<RssImageCleanupEntity>()
            val deletedIds = mutableListOf<String>()
            val expiredRow = BookmarkEntity(
                id = "rss-1", title = "Feed Post", url = "https://example.com/post", description = "",
                createdAt = day, updatedAt = day, ogImageUrl = "https://example.com/og.png", rssFeedId = "feed-1"
            )
            val rssDao = Proxy.newProxyInstance(
                RssDao::class.java.classLoader,
                arrayOf(RssDao::class.java)
            ) { _, method, args ->
                when (method.name) {
                    "expiredRssBookmarks" -> {
                        val unreadCutoff = args[0] as Long
                        val readCutoff = args[1] as Long
                        recordedCutoffs += unreadCutoff to readCutoff
                        if (recordedCutoffs.size == 1) listOf(expiredRow) else emptyList<BookmarkEntity>()
                    }
                    "enqueueCleanup" -> {
                        enqueuedCleanups += args[0] as RssImageCleanupEntity
                        Unit
                    }
                    else -> error("Unexpected RssDao call: ${method.name}")
                }
            } as RssDao
            val bookmarkDao = object : StubBookmarkDao() {
                override suspend fun deleteById(id: String) {
                    deletedIds += id
                }
            }
            val repository = LibraryMaintenanceRepository(
                context = ContextWrapper(null),
                database = fakeAppDatabase(bookmarkDao = bookmarkDao, rssDao = rssDao),
                mediaCacheStore = MediaCacheStore(cacheRootDir = File(tempRoot, "cache")),
                transactionRunner = directTransactionRunner()
            )

            repository.expireRssBookmarks(now)

            val expectedCutoffs = (now - RSS_UNREAD_DAYS * RETENTION_DAY_MS) to (now - RSS_READ_DAYS * RETENTION_DAY_MS)
            assertEquals(listOf(expectedCutoffs, expectedCutoffs), recordedCutoffs)
            assertEquals(listOf("rss-1"), deletedIds)
            assertEquals(listOf(RssImageCleanupEntity("https://example.com/og.png", "https://example.com/post")), enqueuedCleanups)
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test fun futureTimesAreProtected() {
        assertFalse(ogImageExpired(20 * day, null, day))
    }

    @Test fun imagesRequireBothSevenDayConditions() {
        assertTrue(ogImageExpired(day, day, 8 * day))
        assertFalse(ogImageExpired(day + 1, day, 8 * day))
        assertFalse(ogImageExpired(day, day + 1, 8 * day))
        assertTrue(ogImageExpired(day, null, 8 * day))
        assertFalse(ogImageExpired(0, null, 8 * day))
    }
}
