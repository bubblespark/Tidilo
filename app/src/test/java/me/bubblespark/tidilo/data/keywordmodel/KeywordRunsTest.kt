package me.bubblespark.tidilo.data.keywordmodel

import java.io.IOException
import java.lang.reflect.Proxy
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.TransactionRunner
import me.bubblespark.tidilo.data.db.KeywordRunResult
import me.bubblespark.tidilo.data.db.KeywordRunState
import me.bubblespark.tidilo.data.db.KeywordTaggingDao
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace.DISCOVER
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace.MODEL_SCREEN
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class KeywordRunsTest {
    private val result = KeywordRunResult(added = 190, emptyBefore = 120, emptyAfter = 35)
    private val finished = KeywordRunCard.Finished(190, 120, 35)

    private fun state(offer: Int = 0, done: Int = 0, total: Int = 0, result: KeywordRunResult? = null) = KeywordRunState(total, done, offer, result)

    private fun card(place: KeywordRunPlace, run: KeywordRunState, model: KeywordModelState? = KeywordModelState.UP_TO_DATE,
        switchOn: Boolean = true, hidden: Boolean = false, dismissed: Boolean = false, canRunModel: Boolean = true) =
        keywordRunCard(place, canRunModel, model, switchOn, run, hidden, dismissed)

    private fun assertCards(discover: KeywordRunCard?, modelScreen: KeywordRunCard?, card: (KeywordRunPlace) -> KeywordRunCard?) {
        assertEquals("Discover", discover, card(DISCOVER))
        assertEquals("Keyword model screen", modelScreen, card(MODEL_SCREEN))
    }

    /** Anything that could show a card. */
    private val everything = listOf(state(offer = 120), state(done = 48, total = 120), state(result = result))

    @Test fun aPhoneThatCannotRunTheModelHasNoCard() {
        for (run in everything) for (model in KeywordModelState.entries) assertCards(null, null) { card(it, run, model, canRunModel = false) }
    }

    @Test fun nothingIsShownBeforeTheModelWasRead() {
        for (run in everything) assertCards(null, null) { card(it, run, model = null) }
    }

    @Test fun withoutAModelDiscoverIntroducesItOnceUntilDismissed() {
        val none = KeywordModelState.NOT_DOWNLOADED
        assertCards(null, null) { card(it, state(offer = 4), none) }
        assertCards(KeywordRunCard.NoModel, null) { card(it, state(offer = 5), none) }
        assertCards(KeywordRunCard.NoModel, null) { card(it, state(offer = 5), none, hidden = true) }
        assertCards(null, null) { card(it, state(offer = 5), none, dismissed = true) }
        assertCards(null, null) { card(it, state(result = result), none) }
    }

    @Test fun switchedOffHidesEveryCard() {
        for (run in everything) for (model in KeywordModelState.entries - KeywordModelState.NOT_DOWNLOADED) {
            assertCards(null, null) { card(it, run, model, switchOn = false) }
        }
    }

    @Test fun theOfferStartsAtOneAndAtFive() {
        assertCards(null, null) { card(it, state()) }
        assertCards(null, KeywordRunCard.Offer(1)) { card(it, state(offer = 1)) }
        assertCards(null, KeywordRunCard.Offer(4)) { card(it, state(offer = 4)) }
        assertCards(KeywordRunCard.Offer(5), KeywordRunCard.Offer(5)) { card(it, state(offer = 5), KeywordModelState.UPDATE_OFFERED, dismissed = true) }
        assertCards(null, KeywordRunCard.Offer(5)) { card(it, state(offer = 5), hidden = true) }
    }

    @Test fun aRunShowsInBothPlacesAndWaitsDuringAPause() {
        val run = state(done = 48, total = 120)
        for (hidden in listOf(false, true)) {
            assertCards(KeywordRunCard.Running(48, 120), KeywordRunCard.Running(48, 120)) { card(it, run, hidden = hidden) }
        }
        KeywordRunCard.Waiting(72, 120, reload = false).let { waiting -> assertCards(waiting, waiting) { card(it, run, KeywordModelState.UPDATE_NEEDED) } }
        KeywordRunCard.Waiting(72, 120, reload = true).let { waiting -> assertCards(waiting, waiting) { card(it, run, KeywordModelState.NOT_LOADABLE) } }
    }

    @Test fun aFinishedRunStaysUntilThereIsSomethingNew() {
        assertCards(finished, finished) { card(it, state(result = result)) }
        assertCards(finished, KeywordRunCard.Offer(4)) { card(it, state(offer = 4, result = result)) }
        assertCards(KeywordRunCard.Offer(5), KeywordRunCard.Offer(5)) { card(it, state(offer = 5, result = result)) }
        assertCards(finished, KeywordRunCard.Offer(5)) { card(it, state(offer = 5, result = result), hidden = true) }
    }

    @Test fun duringAPauseDiscoverSaysWhatTheModelNeeds() {
        for ((model, reload) in listOf(KeywordModelState.UPDATE_NEEDED to false, KeywordModelState.NOT_LOADABLE to true)) {
            assertCards(null, null) { card(it, state(offer = 4), model) }
            assertCards(KeywordRunCard.ModelNeeded(5, reload), null) { card(it, state(offer = 5), model) }
            assertCards(null, null) { card(it, state(offer = 5), model, hidden = true) }
            assertCards(finished, finished) { card(it, state(offer = 5, result = result), model) }
        }
    }

    @Test fun closeHidesTheOfferFor30Days() {
        val closed = 1_000_000L
        val end = closed + TimeUnit.DAYS.toMillis(30)
        assertTrue(isKeywordOfferHidden(closed, closed))
        assertTrue(isKeywordOfferHidden(closed, end - 1))
        assertFalse(isKeywordOfferHidden(closed, end))
        assertFalse("never closed", isKeywordOfferHidden(0, TimeUnit.DAYS.toMillis(20_000)))
        assertFalse("the clock was set back", isKeywordOfferHidden(closed, closed - 1))
    }

    @Test fun aRunThatIsOverIsFinishedAlsoAtTheStartOfTheAppAndAfterAFailure() = runTest {
        var finishes = 0
        finishRuns(flowOf(true)) { finishes++ }
        assertEquals("at the start", 1, finishes)

        val isOver = MutableStateFlow(false)
        backgroundScope.launch { finishRuns(isOver) { if (++finishes == 2) throw IOException("disk full") } }
        testScheduler.runCurrent()
        assertEquals("while it is open", 1, finishes)
        for (over in listOf(true, false, true)) {
            isOver.value = over
            testScheduler.runCurrent()
        }
        assertEquals(3, finishes)
    }

    private val calls = mutableListOf<String>()
    private var now = 0L

    /** Records what each action does. The names of the queries stand for the database. */
    private fun runs(tagging: KeywordTagging = FakeKeywordTagging()): KeywordRuns {
        val dao = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(KeywordTaggingDao::class.java)) { _, method, _ ->
            calls += method.name
            Unit
        } as KeywordTaggingDao
        val transactions = object : TransactionRunner {
            override suspend fun <R> run(block: suspend () -> R): R = block()
        }
        return StoredKeywordRuns(dao, transactions, tagging, { true }, emptyFlow(), emptyFlow(), MutableStateFlow(false), emptyFlow(), emptyFlow(),
            closeOffer = { calls += "closeOffer $it" }, dismissIntro = { calls += "dismissIntro" }, startJob = { calls += "startJob" }, clock = { now })
    }

    private fun assertCalls(vararg expected: String) {
        assertEquals(expected.toList(), calls)
        calls.clear()
    }

    @Test fun startAlsoStartsTheJob() = runTest {
        runs().start()
        assertCalls("startRun", "startJob")
        runs(FakeKeywordTagging(isOn = false)).start()
        assertCalls("startJob") // It finds tagging off by itself.
    }

    @Test fun closeDoesWhatTheTappedCardSays() = runTest {
        now = 7
        runs().close(KeywordRunCard.Offer(5))
        assertCalls("closeOffer 7")
        runs().close(KeywordRunCard.ModelNeeded(5, reload = true))
        assertCalls("closeOffer 7")
        runs().close(finished)
        assertCalls("deleteRunResult")
        runs().close(KeywordRunCard.NoModel)
        assertCalls("dismissIntro")
        for (card in listOf(KeywordRunCard.Running(1, 2), KeywordRunCard.Waiting(1, 2, reload = false))) runs().close(card)
        assertCalls()
    }

    @Test fun theSecondTapOfADoubleTapDoesNothing() = runTest {
        val runs = runs()
        runs.start()
        now = 499
        runs.stop()
        assertCalls("startRun", "startJob")
        now = 500
        runs.stop()
        assertCalls("stopRun")
    }
}
