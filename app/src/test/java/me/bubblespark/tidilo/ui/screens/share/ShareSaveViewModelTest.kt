package me.bubblespark.tidilo.ui.screens.share

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import me.bubblespark.tidilo.data.ImportOutcome
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ShareSaveViewModelTest {
    private val url = "https://share.example/page"
    private val saved = ImportOutcome.BookmarkSaved("id", url)
    private val unseen = mutableListOf<ShareResult>()

    private fun TestScope.model(importUrl: suspend (String) -> ImportOutcome) =
        ShareSaveViewModel(this, importUrl) { unseen += it }

    @Test fun eachOutcomeBecomesItsResult() = runTest {
        val expected = mapOf(
            saved to ShareResult.SAVED,
            ImportOutcome.SavedDuplicate("id", url) to ShareResult.ALREADY_SAVED,
            ImportOutcome.AlreadySaving(url) to ShareResult.STILL_SAVING,
            ImportOutcome.Failed(url, "task") to ShareResult.FAILED
        )
        expected.forEach { (outcome, result) ->
            val model = model { outcome }
            assertEquals(ShareState.Saving, model.state.value)
            model.start(url)
            runCurrent()
            assertEquals(ShareState.Done(result), model.state.value)
            model.onShown(result)
            model.close()
        }
        assertTrue(unseen.isEmpty())
    }

    @Test fun anUnexpectedErrorIsAFailure() = runTest {
        val model = model { error("broken") }
        model.start(url)
        runCurrent()
        assertEquals(ShareState.Done(ShareResult.FAILED), model.state.value)
    }

    @Test fun startingTwiceImportsOnceAndNoLinkImportsNothing() = runTest {
        var imports = 0
        val model = model { imports++; saved }
        repeat(2) { model.start(url) }
        runCurrent()
        assertEquals(1, imports)

        val withoutLink = model { imports++; saved }
        withoutLink.start(null)
        runCurrent()
        assertEquals(ShareState.Done(ShareResult.NO_LINK), withoutLink.state.value)
        assertEquals(1, imports)
    }

    @Test fun closingWhileSavingLetsTheImportEndAndReportsItOnce() = runTest {
        val outcome = CompletableDeferred<ImportOutcome>()
        val model = model { outcome.await() }
        model.start(url)
        runCurrent()
        model.close()
        outcome.complete(saved)
        runCurrent()
        assertEquals(ShareState.Closed, model.state.value)
        assertEquals(listOf(ShareResult.SAVED), unseen)
    }

    @Test fun aFailureAfterClosingIsLeftToItsNotification() = runTest {
        val model = model { delay(100); ImportOutcome.Failed(url) }
        model.start(url)
        runCurrent()
        model.close()
        advanceTimeBy(200)
        assertTrue(unseen.isEmpty())
    }

    @Test fun aLongSaveStopsWaitingAndItsResultReplacesTheCard() = runTest {
        val model = model { delay(6_000); saved }
        model.start(url)
        advanceTimeBy(SHARE_WAIT_MILLIS)
        assertEquals(ShareState.Saving, model.state.value)
        runCurrent()
        assertEquals(ShareState.Done(ShareResult.STILL_SAVING, ended = false), model.state.value)
        advanceTimeBy(1_001)
        assertEquals(ShareState.Done(ShareResult.SAVED), model.state.value)
        assertTrue(unseen.isEmpty())
    }

    @Test fun aLongSaveThatWasClosedReportsItsResult() = runTest {
        val model = model { delay(7_000); saved }
        model.start(url)
        advanceTimeBy(SHARE_WAIT_MILLIS + 1)
        model.close()
        advanceTimeBy(2_000)
        assertEquals(ShareState.Closed, model.state.value)
        assertEquals(listOf(ShareResult.SAVED), unseen)
    }

    @Test fun aResultThatNoCardShowedIsReportedOnceOnClosing() = runTest {
        val model = model { delay(5_100); saved }
        model.start(url)
        advanceTimeBy(5_200)
        assertEquals(ShareState.Done(ShareResult.SAVED), model.state.value)
        repeat(2) { model.close() }
        assertEquals(listOf(ShareResult.SAVED), unseen)
    }

    @Test fun aShownResultAndAnUnseenFailureAreNotReportedOnClosing() = runTest {
        val seen = model { saved }
        seen.start(url)
        runCurrent()
        seen.onShown(ShareResult.SAVED)
        seen.close()
        val failed = model { ImportOutcome.Failed(url) }
        failed.start(url)
        runCurrent()
        failed.close()
        assertTrue(unseen.isEmpty())
    }

    @Test fun closingBeforeStillSavingIsShownReportsOnlyTheEnd() = runTest {
        val model = model { delay(6_000); saved }
        model.start(url)
        advanceTimeBy(SHARE_WAIT_MILLIS + 1)
        model.close()
        assertTrue(unseen.isEmpty())
        advanceTimeBy(1_000)
        assertEquals(listOf(ShareResult.SAVED), unseen)
    }

    @Test fun aResultThatComesWhileStillSavingLeavesIsReported() = runTest {
        val model = model { delay(6_000); saved }
        model.start(url)
        advanceTimeBy(SHARE_WAIT_MILLIS + 1)
        model.onShown(ShareResult.STILL_SAVING)
        advanceTimeBy(1_000)
        model.close()
        assertEquals(listOf(ShareResult.SAVED), unseen)
    }
}
