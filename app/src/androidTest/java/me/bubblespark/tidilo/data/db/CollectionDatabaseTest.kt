package me.bubblespark.tidilo.data.db

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.CollectionDraft
import me.bubblespark.tidilo.data.CollectionField
import me.bubblespark.tidilo.data.CollectionRepository
import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class CollectionDatabaseTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private fun collection(id: String) = CollectionEntity(id, id, "", "folder", null, 0, 1, 1)
    private fun bookmark(id: String, isPrivate: Boolean = false, feed: String? = null) = BookmarkEntity(
        id, id, "https://example.com/$id", "", createdAt = 1, updatedAt = 1,
        isPrivate = isPrivate, rssFeedId = feed, isLiked = true)

    @Test fun emptyCollectionsRemainVisible() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.collectionDao().insert(collection("empty"))
            assertEquals(0, db.collectionDao().observeCollections(false).first().single().count)
        } finally { db.close() }
    }

    @Test fun countsAndPagesAgreeAcrossSourcesAndVisibility() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.collectionDao()
            dao.insert(collection("a")); dao.insert(collection("b"))
            db.bookmarkDao().insertAll(listOf(bookmark("manual"), bookmark("rss", feed = "feed"), bookmark("hidden", true), bookmark("other")))
            dao.insertMembership(BookmarkCollectionCrossRef("manual", "a"))
            dao.insertMembership(BookmarkCollectionCrossRef("rss", "a"))
            dao.insertMembership(BookmarkCollectionCrossRef("hidden", "a"))
            dao.insertMembership(BookmarkCollectionCrossRef("manual", "b"))
            assertEquals(2, dao.observeCount("a", false).first())
            assertEquals(3, dao.observeCount("a", true).first())
            assertEquals(mapOf("a" to 2, "b" to 1), dao.observeCollections(false).first().associate { it.collection.id to it.count })
            val page = dao.bookmarks("a", false).load(PagingSource.LoadParams.Refresh(null, 30, false))
            assertEquals(listOf("rss", "manual"), (page as PagingSource.LoadResult.Page).data.map { it.id })
        } finally { db.close() }
    }

    @Test fun foreignKeysRejectOrphansAndCascadeOnDelete() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val dao = db.collectionDao()
            dao.insert(collection("a")); db.bookmarkDao().insertOrUpdate(bookmark("one"))
            var rejected = false
            try { dao.insertMembership(BookmarkCollectionCrossRef("missing", "a")) } catch (_: android.database.sqlite.SQLiteConstraintException) { rejected = true }
            assertTrue(rejected)
            dao.insertMembership(BookmarkCollectionCrossRef("one", "a"))
            dao.delete("a")
            assertTrue(dao.observeMembershipIds("one").first().isEmpty())
            assertNotNull(db.bookmarkDao().getBookmarkById("one"))
            dao.insert(collection("b")); dao.insertMembership(BookmarkCollectionCrossRef("one", "b"))
            db.bookmarkDao().deleteById("one")
            assertEquals(0, dao.observeCount("b", true).first())
        } finally { db.close() }
    }

    @Test fun pinningStopsAtTheLimitAndFreesPlaces() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repository = CollectionRepository(db)
            suspend fun pins() = listOf("a", "b", "c", "d", "e").associateWith { db.collectionDao().getById(it)?.pinnedAt }.filterValues { it != null }
            db.collectionDao().insertAll(listOf("a", "b", "c", "d", "e").map(::collection))
            listOf("a", "b", "c", "d").forEachIndexed { index, id -> repository.setPinned(id, true, 10L + index) }
            assertEquals(mapOf("a" to 10L, "b" to 11L, "c" to 12L), pins())
            repository.setPinned("a", true, 99)
            assertEquals("Pinning again keeps its place", 10L, pins()["a"])
            repository.setPinned("b", false, 20)
            repository.setPinned("d", true, 21)
            assertEquals(mapOf("a" to 10L, "c" to 12L, "d" to 21L), pins())
            repository.delete("a")
            repository.setPinned("e", true, 22)
            assertEquals(mapOf("c" to 12L, "d" to 21L, "e" to 22L), pins())
        } finally { db.close() }
    }

    @Test fun otherWritesKeepThePin() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            val repository = CollectionRepository(db)
            val id = UUID.randomUUID().toString()
            db.bookmarkDao().insertOrUpdate(bookmark("one"))
            db.collectionDao().insert(collection(id))
            repository.setPinned(id, true, 50)
            assertEquals("Pinning changes nothing else", collection(id).copy(pinnedAt = 50), db.collectionDao().getById(id))
            repository.update(id, CollectionDraft("Renamed"), 60)
            repository.updateFields(id, CollectionDraft("Again"), setOf(CollectionField.TITLE), 61)
            assertEquals("Again" to 50L, db.collectionDao().getById(id)!!.let { it.title to it.pinnedAt })
            repository.updateFields(id, CollectionDraft("Outdated", "Edited"), setOf(CollectionField.DESCRIPTION), 62)
            assertEquals("Only the edited field is written", "Again" to "Edited",
                db.collectionDao().getById(id)!!.let { it.title to it.description })
            repository.createAndAssign(id, CollectionDraft("Retried"), listOf("one"), 63)
            assertEquals("Repeating a create keeps the pin and the creation time", collection(id).copy(title = "Retried", pinnedAt = 50, updatedAt = 63),
                db.collectionDao().getById(id))
            assertEquals(listOf(id), db.collectionDao().observeMembershipIds("one").first())
        } finally { db.close() }
    }

    @Test fun migration15To16PreservesExistingTables() = runBlocking {
        val name = "collection-migration-${UUID.randomUUID()}.db"
        try {
            val counts: Map<String, Int>
            val before = Room.databaseBuilder(context, AppDatabase::class.java, name).build()
            try {
                before.bookmarkDao().insertOrUpdate(bookmark("kept"))
                val sql = before.openHelper.writableDatabase
                val tables = sql.query("SELECT name FROM sqlite_master WHERE type='table' AND name NOT LIKE 'sqlite_%' AND name NOT IN ('collections','bookmark_collection_cross_ref')").use { c ->
                    buildList { while (c.moveToNext()) add(c.getString(0)) }
                }
                counts = tables.associateWith { table -> sql.query("SELECT COUNT(*) FROM `$table`").use { it.moveToFirst(); it.getInt(0) } }
                removeStandardClassificationColumns(sql::execSQL)
                restoreLegacyAiSkippedColumns(sql::execSQL)
                rewindPrivateColumnsToLegacyNsfw(sql::execSQL, includeDomainPolicies = false)
                sql.execSQL("DROP TABLE bookmark_collection_cross_ref")
                sql.execSQL("DROP TABLE collections")
                sql.version = 15
            } finally {
                before.close()
            }
            val after = openMigratedDatabase(context, name)
            try {
                assertTrue(after.bookmarkDao().getBookmarkById("kept")?.isLiked == true)
                assertTrue(after.collectionDao().observeCollections(true).first().isEmpty())
                assertEquals("The liked fixture becomes one migrated LIKE event",
                    listOf(me.bubblespark.tidilo.data.engagement.EngagementType.LIKE.code),
                    after.engagementDao().eventsFor("kept").map { it.type })
                counts.filterKeys { it != "room_master_table" && it != "engagement_events" }.forEach { (table, count) ->
                    assertEquals(table, count, after.openHelper.readableDatabase.query("SELECT COUNT(*) FROM `$table`").use { it.moveToFirst(); it.getInt(0) })
                }
                assertEquals(0, after.openHelper.readableDatabase.query("PRAGMA foreign_key_check").use { it.count })
            } finally { after.close() }
        } finally { context.deleteDatabase(name) }
    }
}
