package me.bubblespark.tidilo.data.keywordmodel

import androidx.work.ExistingWorkPolicy
import androidx.work.WorkInfo
import java.io.IOException
import java.time.ZoneOffset
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.KeywordDecisionsTest
import me.bubblespark.tidilo.data.TransactionRunner
import me.bubblespark.tidilo.data.db.TaggingState
import me.bubblespark.tidilo.data.directTransactionRunner
import me.bubblespark.tidilo.data.discover.discoverDay
import me.bubblespark.tidilo.data.discover.discoverDayStart
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Off until [prepare] was called, like the real one before the state of the model was read. */
internal class FakeKeywordTagging(isOn: Boolean = true) : KeywordTagging {
    private var prepared = false
    override var isOn: Boolean = isOn
        get() = field && prepared
    override suspend fun prepare() { prepared = true }
}

/** One run over the waiting bookmarks with a fake model. `KeywordTaggingRoomTest` covers which bookmark comes next. */
class KeywordTaggingJobTest {
    private val now = 1_800_000_000_000
    private val today = discoverDayStart(discoverDay(now, ZoneOffset.UTC), ZoneOffset.UTC)
    private val library = KeywordDecisionsTest.Library()
    private val tagging = FakeKeywordTagging()
    private val read = mutableListOf<String>()
    private var loads = 0
    private var closes = 0
    private var staleMarks = 0

    /** Marks the whole title with [score], after [onRead]. */
    private fun tagger(score: Double, onRead: (String) -> Unit) = object : KeywordTagger {
        override val model = testKeywordModel(1)
        override fun marks(title: String, description: String): List<KeywordMark> {
            read += title
            onRead(title)
            return listOf(KeywordMark(0, title.length, score, "product"))
        }
        override fun close() { closes++ }
    }

    private suspend fun tagAll(score: Double = 0.97, transactions: TransactionRunner = directTransactionRunner(), onRead: (String) -> Unit = {}) =
        KeywordTaggingRun(library.database, tagging, { staleMarks++ }, transactions, { now }, { ZoneOffset.UTC })
            .tagWaiting { loads++; tagger(score, onRead) }

    /** The title is the only name the fake model finds. */
    private suspend fun add(id: String, title: String, createdAt: Long = now) {
        library.add(id)
        library.rows[id] = library.rows.getValue(id).copy(title = title, createdAt = createdAt)
    }

    private fun state(id: String) = library.tagging.rows.getValue(id).state
    private fun attempts(id: String) = library.tagging.rows.getValue(id).attempts

    @Test fun oneLoadTagsEverythingAndAPageSavedDuringTheRun() = runBlocking {
        add("a", "Acme")
        add("b", "Docker")
        tagAll { if (it == "Docker") runBlocking { add("c", "Ubuntu") } }
        assertEquals(listOf("Acme", "Docker", "Ubuntu"), read)
        assertEquals(listOf(listOf("Acme"), listOf("Docker"), listOf("Ubuntu")), listOf("a", "b", "c").map(library::keywords))
        assertTrue(listOf("a", "b", "c").all { state(it) == TaggingState.CHECKED })
        assertEquals(listOf(1, 1), listOf(loads, closes))

        tagAll()
        assertEquals("nothing waits", 1, loads)
    }

    @Test fun switchingOffEndsTheRunWithoutSaving() = runBlocking {
        add("a", "Acme")
        add("b", "Docker")
        tagAll { tagging.isOn = false }
        assertEquals(listOf("Acme"), read)
        assertEquals(emptyList<String>(), library.keywords("a"))
        assertEquals(TaggingState.WAITING, state("a"))
        tagAll()
        assertEquals(1, loads)

        tagging.isOn = true
        tagAll()
        assertEquals(listOf(listOf("Acme"), listOf("Docker")), listOf("a", "b").map(library::keywords))
    }

    @Test fun aStoppedRunGivesTheAttemptBackAndTheNextOneGoesOn() = runBlocking {
        add("a", "Acme")
        add("b", "Docker")
        val stopped = object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R =
                if (read.last() == "Docker") throw CancellationException("stopped") else block()
        }
        assertThrows(CancellationException::class.java) { runBlocking { tagAll(transactions = stopped) } }
        assertEquals(listOf("Acme"), library.keywords("a"))
        assertEquals(0, attempts("b"))
        assertEquals(1, closes)

        tagAll()
        assertEquals("the first one is not read again", listOf("Acme", "Docker", "Docker"), read)
        assertEquals(listOf("Docker"), library.keywords("b"))
    }

    @Test fun aBookmarkThatFailsTwiceIsCheckedWithoutKeywords() = runBlocking {
        add("bad", "Bad")
        add("good", "Acme")
        tagAll { if (it == "Bad") error("The model cannot read it") }
        assertEquals("the failed one goes to the end", listOf("Bad", "Acme", "Bad"), read)
        assertEquals(TaggingState.CHECKED, state("bad"))
        assertEquals(emptyList<String>(), library.keywords("bad"))
        assertEquals(listOf("Acme"), library.keywords("good"))
    }

    @Test fun aBookmarkWhoseTitleCannotBePreparedHoldsUpNoOther() = runBlocking {
        add("bad", "Bad")
        add("older", "Acme")
        library.tagging.onSiteName = { if (it == "bad") error("The title is too long") else "" }
        tagAll()
        assertEquals(listOf("Acme"), read)
        assertEquals(listOf("Acme"), library.keywords("older"))
        assertEquals(listOf(TaggingState.CHECKED, TaggingState.CHECKED), listOf(state("bad"), state("older")))
        assertEquals(emptyList<String>(), library.keywords("bad"))
    }

    @Test fun aBookmarkDeletedBeforeItIsReadIsSkipped() = runBlocking {
        add("gone", "Gone")
        add("older", "Acme")
        // SQL gives a deleted bookmark neither a name nor a next turn.
        library.tagging.onSiteName = { id -> if (id == "gone") null.also { library.tagging.rows.remove(id) } else "" }
        tagAll()
        assertEquals(listOf("Acme"), read)
        assertEquals(listOf("Acme"), library.keywords("older"))
    }

    @Test fun aStopWhileAPageIsReadGivesTheAttemptBack() = runBlocking {
        add("a", "Acme")
        assertThrows(CancellationException::class.java) { runBlocking { tagAll { throw CancellationException("stopped") } } }
        assertEquals(0, attempts("a"))
        library.tagging.onSiteName = { throw CancellationException("stopped") }
        assertThrows(CancellationException::class.java) { runBlocking { tagAll() } }
        assertEquals(listOf(TaggingState.WAITING, 0), listOf(state("a"), attempts("a")))
    }

    /** An Error stands for the end of the app: nothing after it runs. */
    @Test fun anEndOfTheAppCountsAsAnAttempt() = runBlocking {
        add("a", "Acme")
        add("before", "Docker")
        add("bad", "Bad")
        repeat(2) { ends ->
            assertThrows(OutOfMemoryError::class.java) { runBlocking { tagAll { if (it == "Bad") throw OutOfMemoryError() } } }
            assertEquals(ends + 1, attempts("bad"))
        }
        tagAll()
        assertEquals(2, read.count { it == "Bad" })
        assertEquals(TaggingState.CHECKED, state("bad"))
        assertEquals("only the one that ends the app is left without", listOf(listOf("Acme"), listOf("Docker"), emptyList()), listOf("a", "before", "bad").map(library::keywords))
    }

    @Test fun afterAFailedSaveTheRestKeepsWaiting() = runBlocking {
        add("a", "Acme")
        val full = object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = throw IOException("disk full")
        }
        assertThrows(IOException::class.java) { runBlocking { tagAll(transactions = full) } }
        assertEquals(listOf(TaggingState.WAITING, 1), listOf(state("a"), attempts("a")))
        assertEquals(1, closes)
    }

    @Test fun withoutAUsableModelEverythingWaits() = runBlocking {
        add("a", "Acme")
        KeywordTaggingRun(library.database, tagging, { staleMarks++ }, directTransactionRunner()).tagWaiting { null }
        assertEquals(listOf(TaggingState.WAITING, 0), listOf(state("a"), attempts("a")))
    }

    @Test fun aLostJobEndsTheRunAfterThePageAndLeavesTheRest() = runBlocking {
        listOf("a" to "Acme", "b" to "Docker", "c" to "Ubuntu").forEach { (id, title) -> add(id, title) }
        assertTrue(runWithLostJob())
        assertEquals(1, read.size)
        val waiting = listOf("a", "b", "c").filter { state(it) == TaggingState.WAITING }
        assertEquals("not tried, so none is given up later", listOf(0, 0), waiting.map(::attempts))
        assertEquals(1, closes)
    }

    @Test fun aLostJobAfterTheLastPageLeavesNothingToHandOver() = runBlocking {
        add("a", "Acme")
        assertFalse(runWithLostJob())
        assertEquals(TaggingState.CHECKED, state("a"))
    }

    @Test fun aLostJobAsksForNothingOnceTaggingIsSwitchedOff() = runBlocking {
        add("a", "Acme")
        add("b", "Docker")
        assertFalse(runWithLostJob(hasLostJob = { error("not asked") }) { tagging.isOn = false })
        assertEquals(1, read.size)
    }

    private suspend fun runWithLostJob(hasLostJob: () -> Boolean = { true }, onRead: (String) -> Unit = {}) =
        KeywordTaggingRun(library.database, tagging, { staleMarks++ }, directTransactionRunner(), hasLostJob = hasLostJob).tagWaiting { tagger(0.97, onRead) }

    @Test fun discoverIsMarkedOnceAndOnlyForBookmarksFromBeforeToday() = runBlocking {
        add("new", "Acme", createdAt = today)
        tagAll()
        assertEquals(0, staleMarks)

        add("old", "Docker", createdAt = today - 1)
        add("older", "Ubuntu", createdAt = today - 2)
        tagAll()
        assertEquals(1, staleMarks)

        add("weak", "Rust", createdAt = today - 1)
        tagAll(score = 0.8)
        assertEquals("only a candidate", 1, staleMarks)

        // The page of today supports the name of the older bookmark.
        add("support", "Rust", createdAt = today)
        tagAll(score = 0.8)
        assertEquals(listOf("Rust"), library.keywords("weak"))
        assertEquals(2, staleMarks)
    }

    @Test fun startsJoinWhatIsAlreadyThere() {
        fun work(state: WorkInfo.State, at: Long = now) = WorkInfo(UUID.randomUUID(), state, emptySet(), nextScheduleTimeMillis = at)
        fun policy(vararg works: WorkInfo, runAt: Long = now + 60_000) = KeywordTaggingJob.policy(works.toList(), runAt)

        assertEquals(ExistingWorkPolicy.REPLACE, policy())
        assertEquals(ExistingWorkPolicy.REPLACE, policy(work(WorkInfo.State.SUCCEEDED)))
        assertNull("a later save does not postpone the first", policy(work(WorkInfo.State.ENQUEUED, now + 30_000)))
        assertEquals("a feed does not wait for the minute", ExistingWorkPolicy.REPLACE, policy(work(WorkInfo.State.ENQUEUED, now + 30_000), runAt = now))
        assertEquals(ExistingWorkPolicy.APPEND_OR_REPLACE, policy(work(WorkInfo.State.RUNNING)))
        assertNull(policy(work(WorkInfo.State.RUNNING), work(WorkInfo.State.BLOCKED)))
    }

    @Test fun theSwitchStopsAndAUsableModelStarts() = runTest {
        val model = MutableStateFlow<KeywordModelState?>(null)
        val switch = MutableStateFlow(true)
        val calls = mutableListOf<String>()
        backgroundScope.launch { followKeywordTagging(model, switch, { calls += "stop" }, { calls += "start" }) }
        fun expect(vararg expected: String) {
            testScheduler.runCurrent()
            assertEquals(expected.toList(), calls)
            calls.clear()
        }
        expect()
        model.value = KeywordModelState.UP_TO_DATE
        expect() // The first screen starts the job.
        switch.value = false
        expect("stop")
        switch.value = true
        expect("start")
        model.value = KeywordModelState.NOT_LOADABLE
        expect() // Paused: the bookmarks keep waiting.
        model.value = KeywordModelState.UPDATE_OFFERED
        expect("start")
        model.value = KeywordModelState.NOT_DOWNLOADED
        expect("stop")
    }

    @Test fun aFailedStopDoesNotEndTheFollowing() = runTest {
        val switch = MutableStateFlow(false)
        val calls = mutableListOf<String>()
        backgroundScope.launch {
            followKeywordTagging(MutableStateFlow(KeywordModelState.UP_TO_DATE), switch, { calls += "stop"; throw IOException("disk full") }, { calls += "start" })
        }
        testScheduler.runCurrent()
        switch.value = true
        testScheduler.runCurrent()
        assertEquals(listOf("stop", "start"), calls)
    }
}
