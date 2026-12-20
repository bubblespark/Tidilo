package me.bubblespark.tidilo.data.db

import android.database.sqlite.SQLiteException
import androidx.paging.PagingSource
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.data.BookmarkListFilter
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.BookmarkSource
import me.bubblespark.tidilo.data.CollectionRepository
import me.bubblespark.tidilo.data.engagement.EngagementSurface
import me.bubblespark.tidilo.data.engagement.EngagementType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reads and writes for several bookmarks over real SQL: list ids, vanished rows, bulk changes, and rollback. */
class BookmarkSelectionRoomTest {
    private val db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    private val dao = db.bookmarkDao()
    private var now = NOW
    private val repo = BookmarkRepository(db, autoInitialize = false, clock = { now })

    @After fun close() = db.close()

    private fun row(id: String, createdAt: Long = 1, host: String = "a.example") =
        BookmarkEntity(id, id, "https://$host/$id", "", createdAt = createdAt, updatedAt = 1)

    private fun sql(statement: String) = db.openHelper.writableDatabase.execSQL(statement)

    private fun events(): List<Pair<Int, Int>> = db.openHelper.readableDatabase.query("SELECT type, surface FROM engagement_events").use {
        buildList { while (it.moveToNext()) add(it.getInt(0) to it.getInt(1)) }
    }

    private suspend fun paged(source: PagingSource<Int, BookmarkEntity>): List<String> {
        val page = source.load(PagingSource.LoadParams.Refresh(null, 100, false)) as PagingSource.LoadResult.Page
        return page.data.map { it.id }
    }

    @Test fun idsMatchPagedOrderAndFilters() = runBlocking {
        dao.insertAll(listOf(
            row("a1", createdAt = 5), row("a2", createdAt = 5), row("old", createdAt = 1), row("hidden", createdAt = 9).copy(isPrivate = true),
            row("other", createdAt = 7, host = "b.example"),
            row("tagged", createdAt = 8, host = "b.example").copy(entities = listOf("Kotlin")),
            row("feed", createdAt = 6, host = "c.example").copy(rssFeedId = "f")
        ))
        db.entityMergeDao().upsertAlias(EntityAliasEntity("kt", "KT", false, "kotlin", "Kotlin", 1))
        db.collectionDao().insert(CollectionEntity("c", "C", "", "folder", null, 0, 1, 1))
        db.collectionDao().insertMemberships(listOf("old", "hidden", "feed").map { BookmarkCollectionCrossRef(it, "c") })
        val domain = requireNotNull(dao.getBookmarkById("a1")?.domain)

        assertEquals(listOf("a2", "a1", "old"), repo.listIds(BookmarkListFilter(false, BookmarkSource.MANUAL, domain = domain)))
        assertEquals(paged(dao.search(BookmarkQueries.results("", true, domain, BookmarkSource.MANUAL))),
            repo.listIds(BookmarkListFilter(true, BookmarkSource.MANUAL, domain = domain)))
        assertEquals(listOf("feed"), repo.listIds(BookmarkListFilter(false, BookmarkSource.RSS, rssFeedId = "f")))
        for (visible in listOf(false, true)) {
            assertEquals(paged(db.collectionDao().bookmarks("c", visible)), repo.listIds(BookmarkListFilter(visible, collectionId = "c")))
            assertEquals(paged(dao.search(BookmarkQueries.results("a", visible))), repo.listIds(BookmarkListFilter(visible, query = "a")))
        }
        assertEquals(listOf("tagged"), repo.listIds(BookmarkListFilter(false, query = "#kt")))
    }

    @Test fun selectedRowsFollowTheList() = runBlocking {
        dao.insertAll(listOf("one", "two", "three", "unselected").map { row(it) })
        db.collectionDao().insert(CollectionEntity("c", "C", "", "folder", null, 0, 1, 1))
        db.collectionDao().insertMemberships(listOf("one", "two", "three", "unselected").map { BookmarkCollectionCrossRef(it, "c") })
        val seen = Channel<List<SelectedRow>>(Channel.UNLIMITED)
        val job = repo.observeSelected(BookmarkListFilter(false, collectionId = "c"), setOf("one", "two", "three")).onEach { seen.send(it) }.launchIn(this)
        suspend fun ids() = withTimeout(5_000) { seen.receive() }.mapTo(HashSet()) { it.id }
        assertEquals(setOf("one", "two", "three"), ids())
        dao.deleteById("unselected") // Not asked for, so nothing new is emitted.
        db.collectionDao().removeMembership("one", "c")
        assertEquals(setOf("two", "three"), ids())
        dao.deleteById("two")
        assertEquals(setOf("three"), ids())
        repo.setPrivate(listOf("three"), true)
        assertEquals(emptySet<String>(), ids())
        job.cancel()
    }

    /** A flow that observes the database never completes, so collecting to the end proves nothing is observed. */
    @Test fun emptyAndRepeatedIdsAreHandled() = runBlocking {
        dao.insertAll(listOf(row("x")))
        assertEquals(1, repo.observeSelected(BookmarkListFilter(true), List(501) { "x" }).first().size)
        withTimeout(5_000) {
            assertEquals(listOf(emptyList<SelectedRow>()), repo.observeSelected(BookmarkListFilter(true), emptyList()).toList())
            assertEquals(listOf(emptyMap<String, Int>()), CollectionRepository(db).observeMembershipCounts(emptyList()).toList())
        }
    }

    @Test fun bulkLikeChangesOnlyDifferingRows() = runBlocking {
        val ids = List(1_001) { "b%04d".format(it) }
        dao.insertAll(ids.map { row(it) } + row("outside"))
        dao.toggleLike("b0500", 5)
        val changed = repo.setLiked(ids + "missing", true, EngagementSurface.LIBRARY_SELECTION)
        assertEquals((ids - "b0500").toSet(), changed.previous.keys)
        assertEquals(List(1_000) { EngagementType.LIKE.code to 15 }, events())
        assertEquals(5L, dao.getBookmarkById("b0500")?.lastInteractedAt)
        assertEquals(NOW, dao.getBookmarkById("b0000")?.lastInteractedAt)
        assertEquals(false, dao.isLiked("outside"))
        assertTrue(repo.setLiked(ids, true, EngagementSurface.LIBRARY_SELECTION).previous.isEmpty())

        repo.undoLiked(changed)
        assertEquals(1_000, events().count { it == EngagementType.UNLIKE.code to 15 })
        assertEquals("Was liked before the action", true, dao.isLiked("b0500"))
    }

    @Test fun undoLikeRestoresInteractionTimes() = runBlocking {
        dao.insertAll(listOf(
            row("unread").copy(rssFeedId = "f"), row("read").copy(rssFeedId = "f", lastInteractedAt = 7),
            row("openedSince").copy(lastInteractedAt = 7), row("liked").copy(isLiked = true, lastInteractedAt = 3)
        ))
        suspend fun state(id: String) = requireNotNull(dao.getBookmarkById(id)).let { it.isLiked to it.lastInteractedAt }

        val like = repo.setLiked(listOf("unread", "read", "openedSince", "liked"), true, EngagementSurface.LIBRARY_SELECTION)
        dao.touch("openedSince", NOW + 5)
        now = NOW + 10
        repo.undoLiked(like)
        assertEquals("Unread RSS articles stay unread", false to null, state("unread"))
        assertEquals(false to 7L, state("read"))
        assertEquals("A later interaction is kept", false to NOW + 5, state("openedSince"))
        assertEquals(true to 3L, state("liked"))
        assertEquals(3, events().count { it == EngagementType.UNLIKE.code to 15 })

        repo.undoLiked(repo.setLiked(listOf("liked"), false, EngagementSurface.LIBRARY_SELECTION))
        assertEquals("Undoing an unlike is not a new interaction", true to 3L, state("liked"))
    }

    @Test fun failedBulkLikeRollsBack() = runBlocking {
        val ids = List(600) { "b%04d".format(it) }
        dao.insertAll(ids.map { row(it) })
        sql("CREATE TRIGGER fail_like BEFORE UPDATE ON bookmarks WHEN OLD.id = 'b0550' BEGIN SELECT RAISE(ABORT, 'injected'); END")
        assertThrows(SQLiteException::class.java) { runBlocking { repo.setLiked(ids, true, EngagementSurface.LIBRARY_SELECTION) } }
        assertEquals(false, dao.isLiked("b0000"))
        assertTrue(events().isEmpty())
    }

    @Test fun bulkPrivateChangesOnlyDifferingRows() = runBlocking {
        dao.insertAll(listOf(row("open"), row("private").copy(isPrivate = true)))
        assertEquals(listOf("open"), repo.setPrivate(listOf("open", "private"), true))
        assertEquals(NOW, dao.getBookmarkById("open")?.updatedAt)
        assertEquals(1L, dao.getBookmarkById("private")?.updatedAt)
        assertEquals(listOf("open"), repo.setPrivate(listOf("open"), false))
        assertEquals(true, dao.getBookmarkById("private")?.isPrivate)
    }

    @Test fun bulkTrashKeepsListOrderAndCapacity() = runBlocking {
        dao.insertAll(List(99) { row("t%02d".format(it)) })
        for (index in 0 until 99) repo.moveToTrash("t%02d".format(index), now = index.toLong())
        dao.insertAll(listOf(row("old", createdAt = 1), row("new", createdAt = 3).copy(isLiked = true), row("mid", createdAt = 2)))
        db.collectionDao().insert(CollectionEntity("c", "C", "", "folder", null, 0, 1, 1))
        db.collectionDao().insertMembership(BookmarkCollectionCrossRef("new", "c"))

        repo.moveAllToTrash(listOf("old", "new", "mid"))

        val trash = db.trashDao().observeTrash(true).first().map { it.item }
        assertEquals(100, trash.size)
        assertEquals(listOf("new", "mid", "old", "t98"), trash.take(4).map { it.id })
        assertEquals("The two oldest are evicted", "t02", trash.last().id)
        assertEquals(false, trash.first().isLiked)
        assertEquals(0, dao.getCount())
        assertEquals(0, db.collectionDao().observeCount("c", true).first())
    }

    @Test fun bulkTrashEvictsADeletionMadeMomentsBefore() = runBlocking {
        dao.insertAll(listOf("before", "a", "b", "c").map { row(it) })
        repo.moveToTrash("before", now = NOW - 1)
        repo.moveAllToTrash(listOf("a", "b", "c"), capacity = 3)
        assertEquals(listOf("c", "b", "a"), db.trashDao().observeTrash(true).first().map { it.item.id })
    }

    @Test fun capacityEvictsWhatTrashShowsLast() = runBlocking {
        dao.insertAll(listOf("a", "c", "b").map { row(it) })
        listOf("a", "c", "b").forEach { repo.moveToTrash(it, now = 5) }
        val shown = db.trashDao().observeTrash(true).first().map { it.item.id }
        db.trashDao().enforceCapacity(2)
        assertEquals(shown.take(2), db.trashDao().observeTrash(true).first().map { it.item.id })
    }

    @Test fun permanentDeleteRemovesRelatedRowsAndLeavesTrash() = runBlocking {
        dao.insertAll(listOf(row("trashed"), row("one").copy(entities = listOf("Kotlin")), row("two"), row("kept")))
        repo.moveToTrash("trashed")
        db.collectionDao().insert(CollectionEntity("c", "C", "", "folder", null, 0, 1, 1))
        db.collectionDao().insertMembership(BookmarkCollectionCrossRef("one", "c"))
        db.bookmarkEnrichmentDao().insertAll(listOf(BookmarkEnrichmentEntity("one")))
        sql("INSERT INTO entity_candidates (bookmarkId, position, value, skeletonKey) VALUES ('one', 0, 'Tag', 'tag')")
        val trash = db.trashDao().getAllTrash()

        sql("CREATE TRIGGER fail_delete BEFORE DELETE ON bookmarks WHEN OLD.id = 'two' BEGIN SELECT RAISE(ABORT, 'injected'); END")
        assertThrows(SQLiteException::class.java) { runBlocking { repo.deletePermanently(listOf("one", "two")) } }
        assertEquals(3, dao.getCount())
        sql("DROP TRIGGER fail_delete")

        repo.deletePermanently(listOf("one", "two"))
        assertNull(dao.getBookmarkById("one"))
        assertEquals(1, dao.getCount())
        for (table in listOf("bookmark_collection_cross_ref", "bookmark_entities", "bookmark_enrichment_queue", "entity_candidates")) {
            db.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use { it.moveToFirst(); assertEquals(table, 0, it.getInt(0)) }
        }
        assertEquals(trash, db.trashDao().getAllTrash())
    }

    private companion object {
        const val NOW = 10_000L
    }
}
