package me.bubblespark.tidilo.data.db

import androidx.paging.PagingSource
import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.keywordmodel.FakeKeywordTagging
import me.bubblespark.tidilo.data.keywordmodel.KeywordTagging
import me.bubblespark.tidilo.data.maintenance.LibraryMaintenanceRepository
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Tagging state and candidates of the keyword model on SQLite. The decisions themselves are covered by `KeywordDecisionsTest`. */
class KeywordTaggingRoomTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var db: AppDatabase
    private val tagging get() = db.keywordTaggingDao()
    private val repository by lazy { BookmarkRepository(db, autoInitialize = false) }

    @Before fun open() { db = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java).build() }
    @After fun close() = db.close()

    private suspend fun seed(vararg rows: BookmarkEntity) = db.bookmarkDao().insertAll(rows.toList())

    private fun row(id: String, vararg entities: String, createdAt: Long = 1) = BookmarkEntity(id, id, "https://example.com/$id", "Description",
        entities = entities.toList(), createdAt = createdAt, updatedAt = createdAt)

    private suspend fun wait(vararg ids: String) = tagging.insertNew(ids.map { KeywordTaggingEntity(it, TaggingState.WAITING) })
    private suspend fun save(id: String, vararg names: Pair<String, Double>) = db.withTransaction {
        EntityCandidateStore(db, modelOn = true).saveModelNames(id, names.map { ModelName(it.first, it.second) })
    }
    /** The daily pass with the switch on. */
    private suspend fun maintain() = db.withTransaction { EntityCandidateStore(db, modelOn = true).promoteMatchingEntities() }
    private suspend fun edit(id: String, vararg entities: String) = repository.updateBookmarkTags(id, Tag(null, null, entities.toList()), false)

    private suspend fun state(id: String) = tagging.find(id)?.state
    private suspend fun entities(id: String) = db.bookmarkDao().getBookmarkById(id)!!.entities
    private suspend fun candidates(id: String) = db.entityCandidateDao().forBookmark(id).map { it.value }

    @Test fun supportStartsAt70Percent() = runBlocking {
        seed(row("a"), row("b"), row("c"))
        wait("a", "b", "c")
        save("a", "Acme" to 0.7)
        save("b", "Acme" to 0.6999)
        assertEquals(emptyList<String>(), entities("a") + entities("b"))
        save("c", "Acme" to 0.7)
        assertEquals(listOf(listOf("Acme"), emptyList(), listOf("Acme")), listOf("a", "b", "c").map { entities(it) })
        maintain()
        assertEquals(emptyList<String>(), entities("b"))
        assertEquals(listOf("Acme"), candidates("b"))
    }

    @Test fun aKeywordAddedWhileWaitingStaysAndARemovedOneStopsTheModel() = runBlocking {
        seed(row("added", "Old"), row("removed", "Old", "Gone"))
        wait("added", "removed")
        edit("added", "Old", "Mine")
        edit("removed", "Old")
        assertNotNull(save("added", "Acme" to 0.97, "Gone" to 0.97))
        assertNull(save("removed", "Acme" to 0.97, "Gone" to 0.97))
        assertEquals(listOf("Old", "Mine", "Acme", "Gone"), entities("added"))
        assertEquals(listOf("Old"), entities("removed"))
        assertEquals(TaggingState.CHECKED, state("removed"))
    }

    @Test fun oneNameFromTwoSourcesCountsOnceAndLeavesBothRowsAsAKeyword() = runBlocking {
        seed(row("a"), row("b"))
        wait("a", "b")
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("a", 0, "Acme")))
        save("a", "Acme" to 0.8)
        assertEquals(emptyList<String>(), entities("a"))
        assertEquals(listOf("Acme", "Acme"), candidates("a"))
        save("b", "Acme" to 0.8)
        assertEquals(listOf("Acme"), entities("a"))
        assertEquals(emptyList<String>(), candidates("a"))
    }

    @Test fun aRemovedKeywordStaysAwayAfterMaintenance() = runBlocking {
        seed(row("a"), row("b", "Acme"))
        wait("a")
        db.entityCandidateDao().insertAll(listOf(EntityCandidateEntity("a", 0, "Acme")))
        save("a", "Acme" to 0.97)
        assertEquals(listOf("Acme"), entities("a"))
        edit("a")
        maintain()
        assertEquals(emptyList<String>(), entities("a"))
        assertNull(save("a", "Acme" to 0.97))
    }

    @Test fun aNameTurnedOffInReviewLeavesBothSources() = runBlocking {
        seed(row("a"), row("b"))
        wait("a", "b")
        save("a", "Acme" to 0.8, "Rust" to 0.8)
        repository.applyAiProposal("a", entities = emptyList(), pageTags = listOf("Acme"), declined = listOf("Acme"))
        assertEquals(listOf("Rust"), candidates("a"))
        save("b", "Acme" to 0.97)
        maintain()
        assertEquals(emptyList<String>(), entities("a"))
    }

    @Test fun removingTheLastKeywordWithoutAStateChecks() = runBlocking {
        seed(row("a", "Acme"))
        assertNull(state("a"))
        edit("a")
        assertEquals(TaggingState.CHECKED, state("a"))
    }

    @Test fun stateSurvivesTrashAndSavingAgain() = runBlocking {
        val states = listOf(null) + TaggingState.entries
        val ids = states.map { it?.name ?: "NONE" }
        seed(*ids.map { row(it, "Kept") }.toTypedArray())
        tagging.insertNew(states.filterNotNull().map { KeywordTaggingEntity(it.name, it) })
        suspend fun assertUnchanged() {
            assertEquals(states, ids.map { state(it) })
            assertEquals(ids.map { listOf("Kept") }, ids.map { entities(it) })
        }

        for (id in ids) repository.addBookmarkAndAwait(BookmarkItem(id = "new-$id", title = "Again", url = "https://example.com/$id",
            description = "", tag = Tag.createEmpty()))
        assertEquals("the stored row was built again", "Again", db.bookmarkDao().getBookmarkById("CHECKED")!!.title)
        assertUnchanged()

        db.entityCandidateDao().insertAll(ids.map { EntityCandidateEntity(it, 0, "Acme $it", source = CandidateSource.MODEL, percentage = 0.8) })
        assertEquals(ids.map { listOf("Acme $it") }, ids.map { candidates(it) })
        for (id in ids) assertTrue(repository.moveToTrash(id))
        assertNull(save("WAITING", "Acme" to 0.97))
        LibraryMaintenanceRepository(context, db).pruneKeywordTagging()
        for (id in ids) repository.restoreFromTrash(id)
        assertUnchanged()
        assertEquals("waiting names do not come back", emptyList<String>(), ids.flatMap { candidates(it) })
        assertNotNull(save("WAITING", "Acme" to 0.97))
    }

    @Test fun theNextBookmarkIsReadyAndHasTheFewestAttempts() = runBlocking {
        seed(row("old", createdAt = 1), row("new", createdAt = 3), row("fetching", createdAt = 9), row("trashed", createdAt = 8), row("checked", createdAt = 7))
        wait("old", "new", "fetching", "trashed", "checked", "gone")
        tagging.check("checked")
        repository.moveToTrash("trashed")
        db.bookmarkEnrichmentDao().insertAll(listOf(BookmarkEnrichmentEntity("fetching")))
        assertEquals("new", tagging.nextWaiting()?.bookmarkId)
        tagging.countAttempt("new")
        assertEquals("old", tagging.nextWaiting()?.bookmarkId)
        tagging.takeBackAttempt("new")
        tagging.takeBackAttempt("new")
        assertEquals(KeywordTaggingEntity("new", TaggingState.WAITING), tagging.nextWaiting())

        tagging.check("new")
        tagging.check("old")
        assertNull(tagging.nextWaiting())
        db.bookmarkEnrichmentDao().delete("fetching")
        assertEquals("fetching", tagging.nextWaiting()?.bookmarkId)
    }

    @Test fun theStoredNameAndOtherTitlesOfASite() = runBlocking {
        db.rssDao().putFeed(RssFeedEntity("feed", "https://example.com/feed", "Feed title"))
        seed(row("a").copy(rssFeedId = "feed"), row("other").copy(url = "https://other.example/x"))
        seed(*Array(52) { row("t$it", createdAt = 100L + it) })
        assertEquals("Feed title", tagging.siteName("a"))
        assertEquals("", tagging.siteName("t0"))
        for (host in listOf("example.com", "www.example.com", " ")) {
            db.domainPolicyDao().upsert(DomainPolicyEntity("example.com", displayName = host))
            assertEquals("Feed title", tagging.siteName("a"))
        }
        db.domainPolicyDao().upsert(DomainPolicyEntity("example.com", displayName = "Example News"))
        assertEquals("Example News", tagging.siteName("a"))
        assertEquals("the newest 50 of the same site", (51 downTo 2).map { "t$it" }, tagging.otherTitles("a"))
        repository.moveToTrash("a")
        assertNull("removed during a run", tagging.siteName("a"))
    }

    @Test fun maintenancePromotesNamesOnlyWhileTaggingIsOn() = runBlocking {
        seed(row("a"), row("b"))
        wait("a")
        save("a", "Acme" to 0.8)
        edit("b", "Acme")
        LibraryMaintenanceRepository(context, db, keywordTagging = KeywordTagging.Off).promoteEntityCandidates()
        assertEquals(emptyList<String>(), entities("a"))
        LibraryMaintenanceRepository(context, db, keywordTagging = FakeKeywordTagging()).promoteEntityCandidates()
        assertEquals(listOf("Acme"), entities("a"))
    }

    @Test fun switchingOffReachesTrash() = runBlocking {
        seed(row("active"), row("trashed"), row("checked"))
        wait("active", "trashed")
        tagging.check("checked")
        repository.moveToTrash("trashed")
        tagging.leaveAllOver()
        assertEquals(listOf(TaggingState.LEFT_OVER, TaggingState.LEFT_OVER, TaggingState.CHECKED), listOf("active", "trashed", "checked").map { state(it) })
    }

    @Test fun aRunIsRecordedWithPromotionsElsewhere() = runBlocking {
        seed(row("outside"), row("new"), row("none"), row("left"), row("checked"), row("rest"))
        wait("outside", "new", "left")
        save("outside", "Acme" to 0.8)
        tagging.insertNew(listOf(KeywordTaggingEntity("rest", TaggingState.LEFT_OVER)))
        tagging.check("checked")
        tagging.startRun(listOf("none", "rest", "checked"))
        assertEquals(listOf(TaggingState.WAITING, TaggingState.WAITING, TaggingState.CHECKED), listOf("none", "rest", "checked").map { state(it) })

        save("none", "Rust" to 0.97, "Acme" to 0.8)
        save("left", "Zig" to 0.97)
        assertEquals(listOf(KeywordRunAddition("none", "acme"), KeywordRunAddition("none", "rust"), KeywordRunAddition("outside", "acme")), tagging.additions())
        assertTrue(tagging.find("none")!!.inRun)

        tagging.stopRun()
        assertEquals(listOf(TaggingState.LEFT_OVER, TaggingState.WAITING, TaggingState.CHECKED), listOf("rest", "new", "none").map { state(it) })
        tagging.endRun()
        assertEquals(KeywordTaggingEntity("rest", TaggingState.CHECKED), tagging.find("rest"))
        assertEquals(TaggingState.WAITING, state("new"))
        assertEquals(emptyList<KeywordRunAddition>(), tagging.additions())
    }

    @Test fun automaticKeywordsChangeNothingElse() = runBlocking {
        seed(row("a", createdAt = 1), row("b", createdAt = 2), row("c", createdAt = 3))
        val before = timeline()
        wait("a", "b")
        save("a", "Acme" to 0.8)
        save("b", "Acme" to 0.8, "Rust" to 0.97)
        assertEquals(listOf("Rust", "Acme"), entities("b"))
        assertEquals(before, timeline().map { it.copy(entities = emptyList()) })
        assertEquals(emptyList<EngagementEventEntity>(), db.engagementDao().eventsFor("a") + db.engagementDao().eventsFor("b"))
    }

    private suspend fun timeline() = (db.bookmarkDao().timeline(true)
        .load(PagingSource.LoadParams.Refresh(null, 10, false)) as PagingSource.LoadResult.Page).data

    @Test fun maintenanceDropsStatesOfDeletedBookmarks() = runBlocking {
        seed(row("kept"), row("trashed"), row("gone"))
        tagging.startRun(listOf("kept", "trashed", "gone"))
        tagging.insertAdditions(listOf("kept", "trashed", "gone").map { KeywordRunAddition(it, "acme") })
        repository.moveToTrash("trashed")
        repository.deletePermanently(listOf("gone"))
        LibraryMaintenanceRepository(context, db).pruneKeywordTagging()
        assertEquals(listOf(true, true, false), listOf("kept", "trashed", "gone").map { state(it) != null })
        assertEquals(listOf("kept", "trashed"), tagging.additions().map { it.bookmarkId })
    }
}
