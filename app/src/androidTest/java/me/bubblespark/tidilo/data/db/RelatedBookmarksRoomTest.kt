package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.RelatedBookmark
import me.bubblespark.tidilo.data.RelatedReason
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Related bookmarks over real SQL: ranking, exclusions, threshold, merged keys, and reloads. */
class RelatedBookmarksRoomTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
    private val dao = db.bookmarkDao()

    @After fun close() {
        scope.cancel()
        db.close()
    }

    private fun row(id: String, vararg entities: String, createdAt: Long = 1) =
        BookmarkEntity(id, id, "https://$id.example/", "", entities = entities.toList(), createdAt = createdAt, updatedAt = 1)

    /** Bookmarks without keywords, which only raise the library size. */
    private fun fillers(count: Int) = List(count) { row("filler$it") }

    private suspend fun related(id: String, showPrivate: Boolean = false, until: (List<RelatedBookmark>) -> Boolean = { true }) =
        withTimeout(5_000) { BookmarkRepository(db, repositoryScope = scope).observeRelated(id, showPrivate).first(until) }

    private fun List<RelatedBookmark>.ids() = map { it.item.id }

    @Test fun ranksByRarityThenSharedCountThenDateThenId() = runBlocking {
        // Fixed weights make one rare key (4.0) tie with two common ones (2.0 each), so the shared count decides.
        dao.insertAll(listOf(
            row("s", "Rare", "Ka", "Kb", "Kc"),
            row("rare", "Rare"),
            row("two", "Ka", "Kb"),
            row("newer", "Kc", createdAt = 9),
            row("older2", "Kc"),
            row("older1", "Kc"),
            row("x1", "Ka"), row("seventh", "Kc")
        ))
        val query = BookmarkQueries.related("s", mapOf("rare" to 4.0, "ka" to 2.0, "kb" to 2.0, "kc" to 1.9), showPrivate = true)
        val ranked = db.relatedBookmarkDao().ranked(query).map { it.id }
        assertEquals(listOf("two", "rare", "x1", "newer", "older1", "older2"), ranked)
    }

    @Test fun excludesSelfTrashAndHiddenPrivateButKeepsRss() = runBlocking {
        dao.insertAll(fillers(30) + listOf(row("s", "Kotlin"), row("open", "Kotlin"),
            row("private", "Kotlin").copy(isPrivate = true), row("feed", "Kotlin").copy(rssFeedId = "feed"), row("gone", "Kotlin")))
        BookmarkRepository(db, repositoryScope = scope).moveToTrash("gone")
        assertEquals(setOf("open", "feed"), related("s").ids().toSet())
        assertEquals(setOf("open", "feed", "private"), related("s", showPrivate = true).ids().toSet())
        // Hidden Private rows still count toward the frequency.
        assertEquals(listOf(EntityKeyFrequency("kotlin", 4)), db.relatedBookmarkDao().keyFrequencies(listOf("kotlin", "missing")))
    }

    @Test fun keepsAScoreAtTheThresholdAndDropsOneBelowIt() = runBlocking {
        dao.insertAll(fillers(7) + listOf(row("s", "Kotlin"), row("b", "Kotlin")))
        assertEquals("2 of 9", emptyList<String>(), related("s").ids())
        dao.insertOrUpdate(row("tenth"))
        assertEquals("2 of 10", listOf("b"), related("s").ids())
    }

    @Test fun mergedKeywordsMatch() = runBlocking {
        dao.insertAll(fillers(20) + listOf(row("s", "Kotlin"), row("b", "KT")))
        assertEquals(emptyList<String>(), related("s").ids())
        dao.rewriteEntityKey("kt", "Kotlin", 2)
        assertEquals(RelatedReason.Keywords("Kotlin", null, 0), related("s").single().reason)
    }

    @Test fun sameSiteFillSkipsShownBookmarksAndIsNewestFirst() = runBlocking {
        fun site(id: String, createdAt: Long, vararg entities: String) =
            row(id, *entities, createdAt = createdAt).copy(url = "https://site.example/$id")
        dao.insertAll(fillers(20) + listOf(site("s", 1, "Kotlin"), site("match", 9, "Kotlin"), site("old", 2), site("new", 3)))
        val picked = related("s")
        assertEquals(listOf("match", "new", "old"), picked.ids())
        assertEquals(listOf(false, true, true), picked.map { it.reason == RelatedReason.SameSite })
    }

    @Test fun bookmarksWithoutADomainAreNotCappedPerDomain() = runBlocking {
        dao.insertAll(fillers(30) + row("s", "Kotlin") + List(4) { row("n$it", "Kotlin").copy(url = "") })
        val picked = related("s")
        assertTrue(picked.all { it.item.domain == null })
        assertEquals(listOf("n0", "n1", "n2", "n3"), picked.ids())
    }

    @Test fun oneSiteNeverCrowdsOutAnotherSite() = runBlocking {
        val sameSite = List(45) { row("feed$it", "Rare", "Kotlin", createdAt = 9).copy(url = "https://feed.example/$it") }
        dao.insertAll(fillers(300) + sameSite + listOf(row("s", "Rare", "Kotlin"), row("other", "Kotlin")))
        assertEquals(listOf("feed0", "feed1", "other"), related("s").ids())
    }

    @Test fun reloadsWhenTheSourceLosesItsKeywords() = runBlocking {
        dao.insertAll(fillers(20) + listOf(row("s", "Kotlin"), row("b", "Kotlin")))
        val flow = BookmarkRepository(db, repositoryScope = scope).observeRelated("s", showPrivate = false)
        var edited = false
        withTimeout(5_000) {
            flow.first { rows ->
                if (!edited) {
                    assertEquals(listOf("b"), rows.ids())
                    edited = true
                    dao.updateTagAndPrivate("s", null, null, emptyList(), false, 2)
                    false
                } else rows.isEmpty()
            }
        }
        Unit
    }

    @Test fun scoringUsesTheSkeletonKeyIndex() {
        val query = BookmarkQueries.related("s", mapOf("kotlin" to 2.0, "room" to 2.0), showPrivate = false)
        val explain = object : androidx.sqlite.db.SupportSQLiteQuery by query {
            override val sql = "EXPLAIN QUERY PLAN ${query.sql}"
        }
        val plan = db.openHelper.readableDatabase.query(explain).use { cursor ->
            buildList { while (cursor.moveToNext()) add(cursor.getString(3)) }.joinToString("; ")
        }
        assertTrue(plan, plan.contains("index_bookmark_entities_skeletonKey"))
    }
}
