package me.bubblespark.tidilo.data.db

import androidx.room.Room
import androidx.room.withTransaction
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.EntityCandidateStore
import me.bubblespark.tidilo.data.ModelName
import me.bubblespark.tidilo.data.TransactionRunner
import me.bubblespark.tidilo.data.keywordmodel.FakeKeywordTagging
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace
import me.bubblespark.tidilo.data.keywordmodel.StoredKeywordRuns
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

/** A run over existing bookmarks on SQLite: what it covers, how it ends, and its numbers. */
class KeywordRunRoomTest {
    private lateinit var db: AppDatabase
    private val tagging get() = db.keywordTaggingDao()
    private val repository by lazy { BookmarkRepository(db, autoInitialize = false) }

    @Before fun open() {
        db = Room.inMemoryDatabaseBuilder(InstrumentationRegistry.getInstrumentation().targetContext, AppDatabase::class.java).build()
    }
    @After fun close() = db.close()

    private suspend fun seed(vararg rows: BookmarkEntity) = db.bookmarkDao().insertAll(rows.toList())
    private fun row(id: String, vararg entities: String) = BookmarkEntity(id, id, "https://example.com/$id", "Description",
        entities = entities.toList(), createdAt = 1, updatedAt = 1)
    private suspend fun put(id: String, state: TaggingState) = tagging.insertNew(listOf(KeywordTaggingEntity(id, state)))
    private suspend fun save(id: String, vararg names: Pair<String, Double>) = db.withTransaction {
        EntityCandidateStore(db, modelOn = true).saveModelNames(id, names.map { ModelName(it.first, it.second) })
    }
    private suspend fun edit(id: String, vararg entities: String) = repository.updateBookmarkTags(id, Tag(null, null, entities.toList()), false)
    private suspend fun run(showPrivate: Boolean = true) = tagging.observeRun(showPrivate).first()
    private suspend fun state(id: String) = tagging.find(id)?.state
    private fun offer(count: Int) = KeywordRunState(0, 0, count, null)
    private fun running(done: Int, total: Int) = KeywordRunState(total, done, 0, null)
    private fun result(added: Int, before: Int, after: Int) = KeywordRunResult(added = added, emptyBefore = before, emptyAfter = after)

    @Test fun theOfferCountsWhatTheModelHasNotRead() = runBlocking {
        db.rssDao().putFeed(RssFeedEntity("feed", "https://example.com/feed", "Feed"))
        val offered = listOf(row("none"), row("left"), row("left with keyword", "Kept"), row("article").copy(rssFeedId = "feed"), row("no details"))
        seed(*offered.toTypedArray(), row("private").copy(isPrivate = true),
            row("checked"), row("waiting"), row("keyword", "Kept"), row("trashed"), row("fetching"))
        for (id in listOf("left", "left with keyword")) put(id, TaggingState.LEFT_OVER)
        put("checked", TaggingState.CHECKED)
        put("waiting", TaggingState.WAITING)
        db.bookmarkEnrichmentDao().insertAll(listOf(BookmarkEnrichmentEntity("fetching"),
            BookmarkEnrichmentEntity("no details", state = BookmarkEnrichmentEntity.FAILED)))
        repository.moveToTrash("trashed")
        assertEquals(offer(5), run(showPrivate = false))
        assertEquals(offer(6), run(showPrivate = true))

        tagging.startRun(showPrivate = false)
        assertEquals(offered.map { KeywordTaggingEntity(it.id, TaggingState.WAITING, inRun = true, emptyAtStart = it.entities.isEmpty()) },
            offered.map { tagging.find(it.id) })
        assertEquals(running(0, 5), run())
        assertNull(tagging.find("private"))
        assertEquals(KeywordTaggingEntity("waiting", TaggingState.WAITING), tagging.find("waiting"))
    }

    @Test fun aRunStopsWithTheRestLeftOver() = runBlocking {
        seed(row("a"), row("b"), row("c"))
        tagging.startRun(true)
        save("a", "Acme" to 0.97)
        seed(row("later"))
        tagging.startRun(true)
        assertEquals("a second start changes nothing, and nothing is counted meanwhile", running(1, 3), run())
        tagging.finishRun()
        assertEquals("not over yet", running(1, 3), run())
        tagging.stopRun()
        assertEquals(listOf(TaggingState.CHECKED, TaggingState.LEFT_OVER, TaggingState.LEFT_OVER), listOf("a", "b", "c").map { state(it) })
        assertEquals(offer(3), run())
        assertNull("a page that was just being read", save("b", "Rust" to 0.97))
        assertEquals(listOf(listOf("Acme"), emptyList()), listOf("a", "b").map { db.bookmarkDao().getBookmarkById(it)!!.entities })
        assertEquals(emptyList<KeywordRunAddition>(), tagging.additions())
    }

    @Test fun aFinishedRunKeepsItsNumbers() = runBlocking {
        seed(row("outside"), row("page"), row("none"), row("still none"), row("had", "Kept"))
        for (id in listOf("outside", "page")) put(id, TaggingState.WAITING)
        save("outside", "Acme" to 0.8)
        put("had", TaggingState.LEFT_OVER)
        tagging.startRun(true)
        save("none", "Rust" to 0.97, "Acme" to 0.97)
        save("page", "Zig" to 0.97)
        save("still none")
        assertEquals(false, tagging.observeRunIsOver().first())
        save("had", "Go" to 0.97)
        assertEquals(true, tagging.observeRunIsOver().first())
        tagging.finishRun()
        assertEquals("Rust, Acme, Go, and the promotion, but not Zig", result(4, before = 2, after = 1), run().result)
        assertEquals(false, tagging.observeRunIsOver().first())

        edit("none", "Acme")
        edit("still none", "Mine")
        assertEquals(KeywordRunState(0, 0, 0, result(4, before = 2, after = 1)), run())
        tagging.deleteRunResult()
        assertEquals(offer(0), run())
    }

    @Test fun aBookmarkInTrashDoesNotHoldUpTheRun() = runBlocking {
        seed(row("a"), row("b"))
        tagging.startRun(true)
        save("a", "Acme" to 0.97)
        repository.moveToTrash("b")
        assertEquals(running(1, 1), run())
        tagging.finishRun()
        assertEquals(result(1, before = 1, after = 0), run().result)
        repository.restoreFromTrash("b")
        assertEquals("offered again beside the same numbers", KeywordRunState(0, 0, 1, result(1, before = 1, after = 0)), run())

        tagging.startRun(true)
        repository.moveToTrash("b")
        assertEquals(true, tagging.observeRunIsOver().first())
        tagging.finishRun()
        assertEquals("nothing to report", offer(0), run())
        assertEquals(false, tagging.observeRunIsOver().first())
    }

    @Test fun everyStartCountsFromZero() = runBlocking {
        seed(row("a"), row("b"))
        tagging.startRun(true)
        save("a", "Acme" to 0.97)
        tagging.stopRun()
        tagging.startRun(true)
        save("b", "Rust" to 0.97)
        tagging.stopRun()
        tagging.finishRun()
        assertEquals("a stop after the last page keeps the result", result(1, before = 1, after = 0), run().result)

        seed(row("c"))
        tagging.startRun(true)
        assertEquals(running(0, 1), run())
        save("c")
        tagging.finishRun()
        assertEquals(result(0, before = 1, after = 1), run().result)
    }

    @Test fun switchingOffStopsARunButKeepsAFinishedOne() = runBlocking {
        seed(row("a"), row("b"))
        tagging.startRun(true)
        save("a", "Acme" to 0.97)
        tagging.leaveAllOver()
        assertEquals(offer(1), run())

        tagging.startRun(true)
        save("b")
        tagging.finishRun()
        tagging.leaveAllOver()
        assertEquals(result(0, before = 1, after = 1), run().result)
    }

    @Test fun aRunStartedInOnePlaceStopsInTheOther() = runBlocking {
        val privateVisible = MutableStateFlow(true)
        val closedAt = MutableStateFlow(0L)
        val on = FakeKeywordTagging()
        var now = System.currentTimeMillis()
        val transactions = object : TransactionRunner { override suspend fun <R> run(block: suspend () -> R): R = db.withTransaction(block) }
        // Each screen has its own.
        fun screen(place: KeywordRunPlace) = place to StoredKeywordRuns(tagging, transactions, on, canRunModel = { true },
            MutableStateFlow(KeywordModelState.UP_TO_DATE), MutableStateFlow(true), privateVisible, closedAt, MutableStateFlow(false),
            closeOffer = { closedAt.value = it }, dismissIntro = {}, startJob = {}, clock = { now })
        val (discover, onDiscover) = screen(KeywordRunPlace.DISCOVER)
        val (modelScreen, onModelScreen) = screen(KeywordRunPlace.MODEL_SCREEN)
        suspend fun assertCards(onDiscoverCard: KeywordRunCard?, onModelScreenCard: KeywordRunCard?) =
            assertEquals(listOf(onDiscoverCard, onModelScreenCard), listOf(onDiscover.card(discover).first(), onModelScreen.card(modelScreen).first()))
        suspend fun assertBoth(card: KeywordRunCard?) = assertCards(card, card)
        val ids = List(5) { "b$it" } + "private"
        seed(*ids.map { row(it).copy(isPrivate = it == "private") }.toTypedArray())

        assertBoth(KeywordRunCard.Offer(6))
        onDiscover.start()
        onDiscover.stop() // The second tap of a double tap
        assertBoth(KeywordRunCard.Running(0, 6))
        now += 500
        onModelScreen.stop()
        assertBoth(KeywordRunCard.Offer(6))
        onDiscover.close(KeywordRunCard.Offer(6))
        assertCards(null, KeywordRunCard.Offer(6))

        now += 500
        onModelScreen.start()
        privateVisible.value = false
        assertBoth(KeywordRunCard.Running(0, 6))
        for (id in ids) save(id, "Acme" to 0.97)
        tagging.finishRun()
        assertBoth(KeywordRunCard.Finished(added = 6, emptyBefore = 6, emptyAfter = 0))
        now += 500
        onModelScreen.close(KeywordRunCard.Finished(6, 6, 0))
        assertBoth(null)

        seed(row("new"))
        on.isOn = false
        now += 500
        onModelScreen.start()
        assertCards(null, KeywordRunCard.Offer(1))
    }
}
