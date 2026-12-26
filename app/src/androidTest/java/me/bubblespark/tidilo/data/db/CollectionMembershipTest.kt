package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import me.bubblespark.tidilo.data.CollectionDraft
import me.bubblespark.tidilo.data.CollectionRepository
import org.junit.Assert.*
import org.junit.Test

class CollectionMembershipTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private suspend fun fixture(block: suspend (AppDatabase) -> Unit) {
        val db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build()
        try {
            db.collectionDao().insert(CollectionEntity("a", "Alpha", "", "folder", null, 0, 1, 1))
            db.collectionDao().insert(CollectionEntity("b", "Beta", "", "star", null, 1, 1, 1))
            db.bookmarkDao().insertOrUpdate(BookmarkEntity("one", "One", "https://example.com/one", "", createdAt = 1, updatedAt = 1, isLiked = true, lastInteractedAt = 7))
            db.collectionDao().insertMembership(BookmarkCollectionCrossRef("one", "a"))
            db.collectionDao().insertMembership(BookmarkCollectionCrossRef("one", "b"))
            block(db)
        } finally { db.close() }
    }

    @Test fun sameIdWritesRetainMemberships() = runBlocking { fixture { db ->
        val dao = db.bookmarkDao()
        val row = requireNotNull(dao.getBookmarkById("one"))
        dao.insertOrUpdate(row.copy(description = "Changed"))
        assertEquals(listOf("a", "b"), db.collectionDao().observeMembershipIds("one").first())
        dao.insertAll(listOf(row.copy(note = "Batch")))
        dao.updateDescriptionAndTag("one", "Edited", me.bubblespark.tidilo.ui.screens.library.Tag(null, null, listOf("Tag")), 2)
        dao.updateTagAndPrivate("one", null, null, listOf("Tag"), false, 2)
        dao.updateNote("one", "Autosaved", 2)
        dao.replaceEntitySpellings(mapOf(me.bubblespark.tidilo.data.entitySkeletonKey("Tag") to "TAG"), 3)
        assertEquals(listOf("a", "b"), db.collectionDao().observeMembershipIds("one").first())
    } }

    @Test fun urlReplacementTransfersMembershipsToSurvivingId() = runBlocking { fixture { db ->
        val row = requireNotNull(db.bookmarkDao().getBookmarkById("one"))
        db.bookmarkDao().insertReplacingUrl(row.copy(id = "two"))
        assertEquals(listOf("a", "b"), db.collectionDao().observeMembershipIds("two").first())
        assertNull(db.bookmarkDao().getBookmarkById("one"))
    } }

    @Test fun trashClearsMembershipsAndLikedAtomically() = runBlocking { fixture { db ->
        assertTrue(BookmarkRepository(db, autoInitialize = false).moveToTrash("one", 9, 100))
        assertTrue(db.collectionDao().observeMembershipIds("one").first().isEmpty())
        val trash = db.trashDao().getAllTrash().single()
        assertFalse(trash.isLiked)
        assertEquals(7L, trash.lastInteractedAt)
        assertEquals(0, db.collectionDao().observeCount("a", true).first())
    } }

    @Test fun collectionAddRecordedOnceForNewMembership() = runBlocking { fixture { db ->
        val repo = CollectionRepository(db, clock = { 50 })
        suspend fun adds() = db.engagementDao().eventsFor("one").count { it.type == EngagementType.COLLECTION_ADD.code }
        repo.removeMembership("one", "a")
        repo.addMembership("one", "a")
        repo.addMembership("one", "a")
        assertEquals("Re-adding an existing membership is not a new signal", 1, adds())
        repo.setMemberships("one", setOf("a"))
        repo.setMemberships("one", setOf("a", "b"))
        assertEquals(2, adds())
        repo.toggleMembership("one", "a")
        repo.toggleMembership("one", "a")
        assertEquals(3, adds())
        assertTrue(db.engagementDao().eventsFor("one").all { it.at == 50L && it.surface == EngagementSurface.DETAIL.code })
    } }

    @Test fun membershipSetIsAtomicAndIdempotent() = runBlocking { fixture { db ->
        val repo = CollectionRepository(db)
        assertTrue(repo.setMemberships("one", setOf("b")))
        assertTrue(repo.setMemberships("one", setOf("b")))
        assertEquals(listOf("b"), db.collectionDao().observeMembershipIds("one").first())
        assertTrue(repo.addMembership("one", "b"))
        assertTrue(repo.removeMembership("one", "a"))
        assertTrue(repo.setMemberships("one", emptySet()))
        assertTrue(db.collectionDao().observeMembershipIds("one").first().isEmpty())
    } }

    @Test fun missingTargetDoesNotPartiallySave() = runBlocking { fixture { db ->
        val repo = CollectionRepository(db)
        assertFalse(repo.setMemberships("one", setOf("b", "missing")))
        assertFalse(repo.setMemberships("missing", setOf("a")))
        assertEquals(listOf("a", "b"), db.collectionDao().observeMembershipIds("one").first())
    } }

    @Test fun concurrentToggleIsSerialized() = runBlocking { fixture { db ->
        val repo = CollectionRepository(db)
        coroutineScope { (1..20).map { async { repo.toggleMembership("one", "a") } }.awaitAll() }
        assertEquals(listOf("a", "b"), db.collectionDao().observeMembershipIds("one").first())
    } }

    @Test fun failedWriteRollsBack() = runBlocking { fixture { db ->
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_membership BEFORE INSERT ON bookmark_collection_cross_ref BEGIN SELECT RAISE(ABORT, 'injected failure'); END")
        var rejected = false
        try { CollectionRepository(db).setMemberships("one", setOf("b")) } catch (_: android.database.sqlite.SQLiteException) { rejected = true }
        assertTrue(rejected)
        assertEquals(listOf("a", "b"), db.collectionDao().observeMembershipIds("one").first())
    } }

    private suspend fun addTwoAndThree(db: AppDatabase) = db.bookmarkDao().insertAll(listOf("two", "three").map {
        BookmarkEntity(it, it, "https://example.com/$it", "", createdAt = 1, updatedAt = 1)
    })

    private suspend fun addEvents(db: AppDatabase, id: String) =
        db.engagementDao().eventsFor(id).count { it.type == EngagementType.COLLECTION_ADD.code }

    @Test fun bulkAddRecordsOnlyNewMembersAndMembershipsFollow() = runBlocking { fixture { db ->
        addTwoAndThree(db)
        val repo = CollectionRepository(db, clock = { 50 })
        val ids = listOf("one", "two", "three", "missing")
        assertEquals(mapOf("a" to false, "b" to false), repo.observeMemberships(ids).first())
        assertNotNull(repo.setMembership(ids, "a", true, EngagementSurface.LIBRARY_SELECTION))
        assertEquals(mapOf("a" to true, "b" to false), withTimeout(5_000) { repo.observeMemberships(ids).first { it["a"] == true } })
        assertEquals(listOf(0, 1, 1), listOf("one", "two", "three").map { addEvents(db, it) })
        assertEquals(EngagementSurface.LIBRARY_SELECTION.code, db.engagementDao().eventsFor("two").single().surface)
        assertNull(repo.setMembership(ids, "gone", true, EngagementSurface.LIBRARY_SELECTION))
        db.bookmarkDao().deleteById("two")
        db.bookmarkDao().deleteById("three")
        assertEquals("b holds all that are left", true, withTimeout(5_000) { repo.observeMemberships(ids).first { it["b"] == true } }["b"])
        assertNull(repo.setMembership(listOf("missing"), "a", true, EngagementSurface.LIBRARY_SELECTION))
    } }

    @Test fun bulkRemoveKeepsOtherCollections() = runBlocking { fixture { db ->
        val repo = CollectionRepository(db)
        assertNotNull(repo.setMembership(listOf("one"), "a", false, EngagementSurface.LIBRARY_SELECTION))
        assertEquals(listOf("b"), db.collectionDao().observeMembershipIds("one").first())
    } }

    private suspend fun members(db: AppDatabase, vararg ids: String) =
        ids.associateWith { db.collectionDao().membershipIds(it).toSet() }

    @Test fun undoTakesBackExactlyWhatEachWriteDid() = runBlocking { fixture { db ->
        addTwoAndThree(db)
        val repo = CollectionRepository(db, clock = { 50 }) // One clock value: Undo must not depend on time.
        val ids = listOf("one", "two", "three")
        repo.setMembership(listOf("two"), "b", true, EngagementSurface.LIBRARY_SELECTION)
        val before = members(db, "one", "two", "three")
        val added = requireNotNull(repo.setMembership(ids, "a", true, EngagementSurface.DETAIL))
        val removed = requireNotNull(repo.setMembership(ids, "b", false, EngagementSurface.LIBRARY_SELECTION))
        assertEquals(setOf("two", "three"), added.added.map { it.bookmarkId }.toSet())
        assertEquals(setOf("one", "two"), removed.removed.map { it.bookmarkId }.toSet())
        repo.setMembership(listOf("three"), "b", true, EngagementSurface.DETAIL) // Another action after both.

        repo.undoMemberships(added)
        repo.undoMemberships(removed)
        assertEquals(before + ("three" to setOf("b")), members(db, "one", "two", "three"))
        assertEquals("Only the undone add loses its events", listOf(0, 1, 1), ids.map { addEvents(db, it) })
    } }

    @Test fun undoSkipsDeletedCollectionAndBookmark() = runBlocking { fixture { db ->
        addTwoAndThree(db)
        val repo = CollectionRepository(db)
        db.collectionDao().insertMembership(BookmarkCollectionCrossRef("two", "a"))
        val changes = listOf("a", "b").map { requireNotNull(repo.setMembership(listOf("one", "two"), it, false, EngagementSurface.LIBRARY_SELECTION)) }
        db.bookmarkDao().deleteById("two")
        db.collectionDao().delete("b")
        changes.forEach { repo.undoMemberships(it) }
        assertEquals(mapOf("one" to setOf("a"), "two" to emptySet()), members(db, "one", "two"))
    } }

    @Test fun createAndAssignSeveralRollsBackOnFailure() = runBlocking { fixture { db ->
        addTwoAndThree(db)
        val repo = CollectionRepository(db)
        val id = java.util.UUID.randomUUID().toString()
        val ids = listOf("one", "two", "missing")
        db.openHelper.writableDatabase.execSQL("CREATE TRIGGER fail_two BEFORE INSERT ON bookmark_collection_cross_ref WHEN NEW.bookmarkId = 'two' BEGIN SELECT RAISE(ABORT, 'injected'); END")
        assertTrue(runCatching { repo.createAndAssign(id, CollectionDraft("New"), ids, 9) }.isFailure)
        assertNull(db.collectionDao().getById(id))
        db.openHelper.writableDatabase.execSQL("DROP TRIGGER fail_two")
        assertNotNull(repo.createAndAssign(id, CollectionDraft("New"), ids, 9, EngagementSurface.LIBRARY_SELECTION))
        assertEquals(2, db.collectionDao().observeCount(id, true).first())
        val orphan = java.util.UUID.randomUUID().toString()
        assertNull(repo.createAndAssign(orphan, CollectionDraft("Orphan"), listOf("missing"), 10))
        assertNull("Without any bookmark, no collection is created", db.collectionDao().getById(orphan))
    } }
}
