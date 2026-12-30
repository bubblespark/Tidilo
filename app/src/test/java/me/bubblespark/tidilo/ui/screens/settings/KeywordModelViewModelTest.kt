package me.bubblespark.tidilo.ui.screens.settings

import ai.onnxruntime.OrtException
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.viewModelScope
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelFailure
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelFile
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelJob
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelStatus
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelStore
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunPlace
import me.bubblespark.tidilo.data.keywordmodel.FakeKeywordRuns
import me.bubblespark.tidilo.data.keywordmodel.testKeywordModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class KeywordModelViewModelTest {
    @get:Rule val folder = TemporaryFolder()

    private val job = MutableStateFlow<KeywordModelJob>(KeywordModelJob.None)
    private val dismissed = MutableStateFlow<String?>(null)
    private val starts = mutableListOf<Boolean>()
    private var enabled = 0
    private val tagging = java.util.Collections.synchronizedList(mutableListOf<String>())
    private val runs = FakeKeywordRuns()
    private val viewModels = mutableListOf<KeywordModelViewModel>()

    @Before fun setMain() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun resetMain() {
        // A deletion returns to the main dispatcher after its result is visible.
        runBlocking { viewModels.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun model(number: Int) = testKeywordModel(number, KeywordModelFile(80, ""), KeywordModelFile(20, ""))

    private fun put(name: String, bytes: Int) =
        File(folder.root, name).apply { mkdirs() }.resolve(KeywordModelStore.MODEL_FILE).writeBytes(ByteArray(bytes))

    private fun store(wanted: Int, previous: Int?) =
        KeywordModelStore(folder.root, model(wanted), previous?.let(::model)) { 1.0 }

    /** A new one stands for a new start of the app: files, job, and stored values stay. */
    private fun viewModel(wanted: Int = 1, previous: Int? = null, store: KeywordModelStore = store(wanted, previous)): KeywordModelViewModel {
        runBlocking { store.cleanUp() }
        return KeywordModelViewModel({ store }, job, { starts += it }, {}, dismissed, { dismissed.value = it }, { enabled++ }, { tagging += "stop" }, { tagging += "start" }, runs)
            .also(viewModels::add)
    }

    private fun KeywordModelViewModel.await(expected: (KeywordModelUiState) -> Boolean = { true }) =
        runBlocking { withTimeout(5_000) { state.filterNotNull().first(expected) } }

    private fun failed(id: String = "a", number: Int = 1) = KeywordModelJob.Failed(KeywordModelFailure.BROKEN_FILE, number, id)

    @Test fun everyStateHasItsCard() {
        fun card(state: KeywordModelState, job: KeywordModelJob, bytes: Long, undecided: Double? = null) =
            keywordModelCard(KeywordModelStatus(state, undecided), job, model(1), null, bytes)
        val jobs = listOf(KeywordModelJob.None, KeywordModelJob.Waiting(true), KeywordModelJob.Waiting(false),
            KeywordModelJob.Retrying, KeywordModelJob.Running(0), failed())
        for (job in jobs) for (bytes in listOf(0L, 40L)) assertEquals(null, card(KeywordModelState.UP_TO_DATE, job, bytes))

        for (state in KeywordModelState.entries - KeywordModelState.UP_TO_DATE) for (bytes in listOf(0L, 40L)) assertEquals(
            "$state $bytes",
            listOf(
                if (bytes == 0L) KeywordModelCard.Offer else KeywordModelCard.Stopped(bytes),
                KeywordModelCard.Waiting(true, bytes), KeywordModelCard.Waiting(false, bytes),
                KeywordModelCard.Retrying(bytes), KeywordModelCard.Downloading(bytes),
                KeywordModelCard.Failed(KeywordModelFailure.BROKEN_FILE, bytes)
            ),
            jobs.map { card(state, it, bytes) }
        )

        for (state in KeywordModelState.entries) for (job in jobs) assertEquals("$state $job",
            if (state == KeywordModelState.UP_TO_DATE) null else KeywordModelCard.Undecided(0.5), card(state, job, 100, undecided = 0.5))
    }

    @Test fun receivedCompletelyMeansChecking() {
        fun card(reported: Long, files: Long) =
            keywordModelCard(KeywordModelStatus(KeywordModelState.NOT_DOWNLOADED, null), KeywordModelJob.Running(reported), model(1), null, files)
        assertEquals(KeywordModelCard.Downloading(99), card(reported = 60, files = 99))
        assertEquals(KeywordModelCard.Downloading(99), card(reported = 99, files = 60))
        assertEquals(KeywordModelCard.Checking, card(reported = 0, files = 100))
        assertEquals(KeywordModelCard.Checking, card(reported = 100, files = 60))
    }

    @Test fun anOutdatedFailureIsNotShown() {
        // Another number is wanted since an app update.
        put("1", 100)
        job.value = failed(number = 1)
        assertEquals(KeywordModelCard.Offer, viewModel(wanted = 2, previous = 1).await().card)

        // The user deleted the model after a failed update.
        job.value = failed(id = "b", number = 2)
        val update = viewModel(wanted = 2, previous = 1)
        assertEquals(KeywordModelCard.Failed(KeywordModelFailure.BROKEN_FILE, 0), update.await().card)
        update.deleteModel()
        val offer = { state: KeywordModelUiState -> state.card == KeywordModelCard.Offer }
        val _ = update.await(offer)
        assertEquals(KeywordModelCard.Offer, viewModel(wanted = 2, previous = 1).await().card)

        // The user deleted the partial data of a failed download.
        put("download-2", 40)
        job.value = failed(id = "c", number = 2)
        val download = viewModel(wanted = 2)
        assertEquals(KeywordModelCard.Failed(KeywordModelFailure.BROKEN_FILE, 40), download.await().card)
        download.deletePartial()
        val _ = download.await(offer)
        assertEquals(KeywordModelCard.Offer, viewModel(wanted = 2).await().card)

        job.value = failed(id = "d", number = 2)
        val _ = download.await { it.card is KeywordModelCard.Failed }
    }

    @Test fun aFailureStaysUntilItsFilesAreGone() {
        put("1", 100)
        job.value = failed(number = 2)
        val store = store(wanted = 2, previous = 1)
        val viewModel = viewModel(store = store)
        val failure = viewModel.await()
        // As a tagging job does.
        assertTrue(store.lock.tryLock())

        try {
            viewModel.deleteModel()

            assertNull(runBlocking { withTimeoutOrNull(200) { viewModel.state.first { it != failure } } })
        } finally {
            store.lock.unlock() // Or resetMain waits for the deletion without end.
        }
        assertEquals(KeywordModelState.NOT_DOWNLOADED, viewModel.await { it.card == KeywordModelCard.Offer }.model)
    }

    @Test fun onlyTheFirstDownloadTurnsTaggingOn() {
        viewModel().apply { await() }.download(allowMetered = true)
        assertEquals(1, enabled)

        put("1", 100)
        for (updated in listOf(viewModel(wanted = 2, previous = 1), viewModel(wanted = 2))) {
            val _ = updated.await()
            updated.download(allowMetered = false)
        }
        val broken = KeywordModelStore(folder.root, model(1), null) { 1.0 }
        assertThrows(OrtException::class.java) { broken.load(File(folder.root, "1")) { throw OrtException("Broken") } }
        val notLoadable = viewModel()
        assertEquals(KeywordModelState.NOT_LOADABLE, notLoadable.await().model)
        notLoadable.download(allowMetered = false)

        assertEquals(1, enabled)
        assertEquals(listOf(true, false, false, false), starts)
    }

    @Test fun deletingRefreshesTheState() {
        put("1", 100)
        put("download-2", 40)
        val viewModel = viewModel(wanted = 2, previous = 1)
        assertEquals(KeywordModelUiState(KeywordModelState.UPDATE_OFFERED, KeywordModelCard.Stopped(40), 1, 100, 100, 60),
            viewModel.await())

        viewModel.deletePartial()
        assertEquals(KeywordModelUiState(KeywordModelState.UPDATE_OFFERED, KeywordModelCard.Offer, 1, 100, 100, 100),
            viewModel.await { it.card == KeywordModelCard.Offer })

        viewModel.deleteModel()
        assertEquals(KeywordModelUiState(KeywordModelState.NOT_DOWNLOADED, KeywordModelCard.Offer, null, 0, 100, 100),
            viewModel.await { it.model == KeywordModelState.NOT_DOWNLOADED && it.number == null })
    }

    @Test fun theConfidenceIsCutAndNeverReadsAsTheLimit() {
        assertEquals(listOf("89.9", "89.9", "89.9", "7.0", "0.0"),
            listOf(0.8996, 0.899, Math.nextDown(0.9), 0.07, 0.0).map(::confidenceText))
        assertEquals("0.0", confidenceText(1e-9))
    }

    /** A new view model stands for a new start of the app. The model in use stays on the screen until the decision. */
    @Test fun theCardWaitsForTheDecision() {
        fun undecided() {
            put("1", 100)
            put("download-2", 80)
            File(folder.root, "download-2/vocab.txt").writeBytes(ByteArray(20))
            assertTrue(runBlocking { KeywordModelStore(folder.root, model(2), model(1)) { 0.8996 }.install() })
        }
        val card = KeywordModelUiState(KeywordModelState.UPDATE_OFFERED, KeywordModelCard.Undecided(0.8996), 1, 100, 100, 0)

        undecided()
        assertEquals(card, viewModel(wanted = 2, previous = 1).await())
        val refused = viewModel(wanted = 2, previous = 1)
        assertEquals(card, refused.await())
        refused.deletePartial()
        assertEquals(KeywordModelUiState(KeywordModelState.UPDATE_OFFERED, KeywordModelCard.Offer, 1, 100, 100, 100),
            refused.await { it.card != card.card })

        undecided()
        val accepted = viewModel(wanted = 2, previous = 1)
        assertEquals(card, accepted.await())
        accepted.useUndecided()
        // The first thing that follows the card: no other card in between.
        assertEquals(KeywordModelUiState(KeywordModelState.UP_TO_DATE, null, 2, 100, 100, 100), accepted.await { it.card != card.card })
        assertEquals(0, enabled)
        // The card goes away before the job starts again.
        runBlocking { withTimeout(5_000) { while (tagging.size < 2) delay(5) } }
        assertEquals("a running job would keep the old model", listOf("stop", "start"), tagging)
    }

    @Test fun aDeletionGoesOnWhenTheUserLeaves() {
        put("1", 100)
        val viewModel = viewModel().apply { await() }
        val owner = ViewModelStore().apply { put("", viewModel) }

        viewModel.deleteModel()
        owner.clear()

        runBlocking { withTimeout(5_000) { while (folder.root.list().orEmpty().isNotEmpty()) delay(10) } }
        assertEquals("a running job would keep the model", listOf("stop"), tagging)
    }

    @Test fun theCardForExistingBookmarksReachesItsRun() {
        val viewModel = viewModel()
        assertNull(viewModel.runCard.value)
        val finished = KeywordRunCard.Finished(190, 120, 35)
        runs.cards.getValue(KeywordRunPlace.MODEL_SCREEN).value = finished
        assertEquals(finished, runBlocking { withTimeout(5_000) { viewModel.runCard.filterNotNull().first() } })
        viewModel.startRun()
        viewModel.stopRun()
        // Another card has taken its place meanwhile.
        runs.cards.getValue(KeywordRunPlace.MODEL_SCREEN).value = KeywordRunCard.Offer(1)
        viewModel.closeRun(finished)
        assertEquals(listOf("start", "stop", "close $finished"), runs.calls)
    }
}
