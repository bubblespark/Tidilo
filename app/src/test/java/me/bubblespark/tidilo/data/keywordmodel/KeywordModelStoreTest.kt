package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OrtException
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState.NOT_DOWNLOADED
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState.NOT_LOADABLE
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState.UPDATE_NEEDED
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState.UPDATE_OFFERED
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState.UP_TO_DATE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

internal fun testKeywordModel(number: Int, model: KeywordModelFile = KeywordModelFile(0, ""),
    vocab: KeywordModelFile = KeywordModelFile(0, "")) = KeywordModel(number, model, vocab, 0.0, 1.0, 256, emptyList(), KeywordModelCheck("", "", emptyList()))

class KeywordModelStoreTest {
    @get:Rule val folder = TemporaryFolder()

    /** Every store on [folder] is a new start of the app. */
    private fun store(wanted: Int, previous: Int? = null, check: (File) -> Double = { 1.0 }) =
        KeywordModelStore(folder.root, testKeywordModel(wanted), previous?.let { testKeywordModel(it) }, check)

    private fun state(wanted: Int, previous: Int? = null): KeywordModelState? = runBlocking {
        store(wanted, previous).also { it.cleanUp() }.state.value
    }

    private fun put(vararg names: String) = names.forEach { name ->
        val model = File(folder.root, name).apply { mkdirs() }
        File(model, KeywordModelStore.MODEL_FILE).writeText(name)
    }

    private fun names() = folder.root.list().orEmpty().sorted()

    private fun content(name: String) = File(File(folder.root, name), KeywordModelStore.MODEL_FILE).readText()

    @Test fun stateFollowsTheNumberOnThePhone() {
        assertEquals(NOT_DOWNLOADED, state(wanted = 2, previous = 1))
        put("1")
        assertEquals(UP_TO_DATE, state(wanted = 1))
        assertEquals(UPDATE_OFFERED, state(wanted = 2, previous = 1))
        assertEquals(UPDATE_NEEDED, state(wanted = 3, previous = 2))
    }

    @Test fun aLaterAppVersionCanGoBackToAnEarlierModel() = runBlocking {
        put("2", "download-1")
        val store = store(wanted = 1, previous = 2)
        store.cleanUp()
        assertEquals(UPDATE_OFFERED, store.state.value)

        assertTrue(store.install())

        assertEquals(UP_TO_DATE, store.state.value)
        assertEquals(listOf("1"), names())
    }

    @Test fun installReplacesAModelThatIsTooOld() = runBlocking {
        put("1", "download-3")
        val store = store(wanted = 3, previous = 2)

        assertTrue(store.install())

        assertEquals(UP_TO_DATE, store.state.value)
        assertEquals(listOf("3"), names())
        assertEquals("download-3", content("3"))
    }

    @Test fun aDownloadThatDoesNotLoadLeavesTheOldModelInUse() = runBlocking {
        put("1", "download-2")
        val store = store(wanted = 2, previous = 1) { throw OrtException("Broken") }

        assertFalse(store.install())

        assertEquals(UPDATE_OFFERED, store.state.value)
        assertEquals("1", content("1"))
    }

    @Test fun aDownloadThatEndsTheAppTwiceIsNotLoadedAgain() = runBlocking {
        put("1", "download-2")
        repeat(2) { assertThrows(EndOfApp::class.java) { runBlocking { store(2, 1) { throw EndOfApp() }.install() } } }

        assertFalse(store(2, 1) { throw EndOfApp() }.install())

        assertEquals("1", content("1"))
    }

    /** An [Error] is not caught by the store, so it leaves the same traces as an end of the app. */
    private class EndOfApp : Error()

    @Test fun aModelThatThrowsCannotBeLoadedAnyMore() {
        put("1")
        val store = store(wanted = 1)

        assertThrows(OrtException::class.java) { store.load(File(folder.root, "1")) { throw OrtException("Broken") } }

        assertEquals(NOT_LOADABLE, store.state.value)
        assertEquals(NOT_LOADABLE, state(wanted = 1))
        assertEquals(NOT_LOADABLE, state(wanted = 2, previous = 1))
        assertEquals(UPDATE_NEEDED, state(wanted = 3, previous = 2))
    }

    @Test fun onlyTwoEndsInARowMakeAModelNotLoadable() {
        put("1")
        val model = File(folder.root, "1")
        fun endWhileLoading() = assertThrows(EndOfApp::class.java) { store(1).load(model) { throw EndOfApp() } }

        endWhileLoading()
        assertEquals(UP_TO_DATE, state(wanted = 1))
        store(1).load(model) {}
        endWhileLoading()
        assertEquals(UP_TO_DATE, state(wanted = 1))
        endWhileLoading()
        assertEquals(NOT_LOADABLE, state(wanted = 1))
    }

    @Test fun aStateReadDuringTheSecondAttemptIsNotAFailure() {
        put("1")
        val model = File(folder.root, "1")
        assertThrows(EndOfApp::class.java) { store(1).load(model) { throw EndOfApp() } }
        val store = store(1)

        store.load(model) {
            runBlocking { store.cleanUp() }
            assertEquals(UP_TO_DATE, store.state.value)
        }
    }

    @Test fun aNewDownloadReplacesTheSameModelThatCouldNotBeLoaded() = runBlocking {
        put("1", "download-1")
        val store = store(wanted = 1)
        assertThrows(OrtException::class.java) { store.load(File(folder.root, "1")) { throw OrtException("Broken") } }

        assertTrue(store.install())

        assertEquals(UP_TO_DATE, store.state.value)
        assertEquals("download-1", content("1"))
    }

    /**
     * Something in the folder of the broken model cannot be deleted, so the rest of the folder stays as after an end of
     * the app in the middle. Windows keeps an open file, other systems the content of a read-only folder.
     */
    @Test fun aHalfDeletedModelIsNeverTakenForACompleteOne() {
        put("1", "download-1")
        assertThrows(OrtException::class.java) { store(1).load(File(folder.root, "1")) { throw OrtException("Broken") } }
        val held = File(folder.root, "1/held").apply { mkdirs() }
        val file = File(held, "file").apply { writeText("") }
        try {
            file.inputStream().use {
                held.setWritable(false)
                val _ = runCatching { runBlocking { store(1).install() } }
            }

            val next = state(wanted = 1)

            assertEquals("download-1", content(if (next == UP_TO_DATE) "1" else "download-1"))
        } finally {
            folder.root.walk().filter { it.name == "held" }.forEach { it.setWritable(true) }
        }
    }

    @Test fun aMarkThatCannotBeWrittenKeepsTheDownload() {
        put("1", "download-2")
        // A read-only file makes the write fail, as full storage does.
        val mark = File(folder.root, "download-2/loading").apply { createNewFile(); setReadOnly() }
        var opened = 0
        val store = store(wanted = 2, previous = 1) { opened++; 1.0 }

        assertThrows(IOException::class.java) { runBlocking { store.install() } }

        assertEquals(0, opened)
        assertEquals("download-2", content("download-2"))
        mark.setWritable(true)
        assertTrue(runBlocking { store.install() })
    }

    @Test fun aCancellationSaysNothingAboutTheModel() {
        put("1", "download-2")
        repeat(2) {
            assertThrows(CancellationException::class.java) {
                runBlocking { store(2, 1) { throw CancellationException() }.install() }
            }
        }

        assertTrue(runBlocking { store(2, 1).install() })
    }

    @Test fun theNextStartFinishesASwitch() {
        put("1", "2", "download-2")
        assertEquals(UP_TO_DATE, state(wanted = 2, previous = 1))
        assertEquals(listOf("2"), names())
    }

    @Test fun onlyTheDownloadOfTheWantedModelIsKept() {
        put("download-1", "download-2")
        assertEquals(NOT_DOWNLOADED, state(wanted = 2, previous = 1))
        assertEquals(listOf("download-2"), names())

        put("1", "download-3")
        assertEquals(UPDATE_OFFERED, state(wanted = 2, previous = 1))
        assertEquals(listOf("1", "download-2"), names())

        put("2")
        assertThrows(OrtException::class.java) { store(2).load(File(folder.root, "2")) { throw OrtException("Broken") } }
        assertEquals(NOT_LOADABLE, state(wanted = 2, previous = 1))
        assertTrue("download-2" in names())
    }

    @Test fun theStateDoesNotWaitForATaggingJobButTheDeletionDoes() = runBlocking {
        put("1", "2", "download-1")
        val store = store(wanted = 2, previous = 1)
        store.lock.lock()

        val cleanUp = launch { store.cleanUp() }
        withTimeout(5_000) { while (store.state.value == null || "download-1" in names()) delay(10) }

        assertEquals(UP_TO_DATE, store.state.value)
        assertEquals(listOf("1", "2"), names())
        store.lock.unlock()
        cleanUp.join()
        assertEquals(listOf("2"), names())
    }

    @Test fun filesNameTheModelInUseAndItsSize() {
        val store = store(wanted = 3, previous = 2)
        assertEquals(KeywordModelFiles(null, 0, 0), store.files())
        put("download-3")
        File(folder.root, "download-3/vocab.txt").writeText("ab")
        assertEquals(KeywordModelFiles(null, 0, 12), store.files())
        put("1")
        assertEquals(KeywordModelFiles(1, 1, 12), store.files())
        put("2")
        assertEquals(KeywordModelFiles(2, 1, 12), store.files())
        put("3")
        assertEquals(KeywordModelFiles(3, 1, 12), store.files())
    }

    @Test fun deleteRemovesModelAndUnfinishedDownload() = runBlocking {
        for ((wanted, broken) in listOf(1 to false, 1 to true, 2 to false)) {
            put("1", "download-$wanted")
            val store = store(wanted)
            if (broken) assertThrows(OrtException::class.java) { store.load(File(folder.root, "1")) { throw OrtException("Broken") } }

            store.delete()

            assertEquals(NOT_DOWNLOADED, store.state.value)
            assertEquals(emptyList<String>(), names())
        }
    }

    @Test fun deleteWaitsForATaggingJob() = runBlocking {
        put("1")
        val store = store(wanted = 1)
        store.lock.lock()

        val delete = launch(start = CoroutineStart.UNDISPATCHED) { store.delete() }

        assertNull(withTimeoutOrNull(100) { delete.join() })
        assertEquals(listOf("1"), names())
        store.lock.unlock()
        delete.join()
        assertEquals(emptyList<String>(), names())
    }

    @Test fun deletingAnUnfinishedDownloadKeepsTheModelAndNeverWaits() = runBlocking {
        put("1", "download-2")
        val store = store(wanted = 2, previous = 1)
        store.lock.lock()

        withTimeout(5_000) { store.deleteUnfinished() }

        assertEquals(listOf("1"), names())
    }

    @Test fun deletionsAtTheSameTimeLeaveNothingInPlace() = runBlocking {
        repeat(50) { round ->
            put("1", "download-2")
            for (name in listOf("1", "download-2")) repeat(5) { File(folder.root, "$name/$it").writeText("") }
            val store = store(wanted = 2, previous = 1)

            joinAll(launch { store.delete() }, launch { store.deleteUnfinished() })

            assertEquals("round $round", emptyList<String>(), names().filter { it == "1" || it == "download-2" })
            assertEquals(NOT_DOWNLOADED, store.state.value)
        }
    }

    @Test fun aDownloadDeletedDuringItsCheckIsNotInstalled() {
        for (brokenModel in listOf(false, true)) {
            put("download-1")
            if (brokenModel) {
                put("1")
                assertThrows(OrtException::class.java) { store(1).load(File(folder.root, "1")) { throw OrtException("Broken") } }
            }
            lateinit var store: KeywordModelStore
            store = store(wanted = 1) { runBlocking { store.deleteUnfinished() }; 1.0 }

            assertThrows(IOException::class.java) { runBlocking { store.install() } }

            assertEquals(emptyList<String>(), names())
            assertEquals(NOT_DOWNLOADED, store.state.value)
        }
    }

    private fun waiting(state: KeywordModelState, confidence: Double = 0.8996) = KeywordModelStatus(state, confidence)

    private fun status(wanted: Int, previous: Int? = null): KeywordModelStatus? = runBlocking {
        store(wanted, previous) { error("Checked again") }.also { it.cleanUp() }.status.value
    }

    @Test fun aConfidenceOf90PercentIsEnough() = runBlocking {
        put("download-1")
        assertTrue(store(wanted = 1) { Math.nextDown(0.9) }.install())
        assertEquals(waiting(NOT_DOWNLOADED, Math.nextDown(0.9)), status(wanted = 1))

        assertTrue(store(wanted = 1) { 0.9 }.install())
        assertEquals(KeywordModelStatus(UP_TO_DATE, null), status(wanted = 1))
    }

    @Test fun belowTheLimitNothingChangesUntilTheUserDecides() = runBlocking {
        put("1", "download-2")
        val store = store(wanted = 2, previous = 1) { 0.8996 }

        assertTrue(store.install())

        assertEquals(waiting(UPDATE_OFFERED), store.status.value)
        assertEquals(UPDATE_OFFERED, store.state.value)
        assertEquals(1 to "1", store.loadCurrent { model, file -> model.number to file.readText() })
        repeat(2) { assertEquals(waiting(UPDATE_OFFERED), status(wanted = 2, previous = 1)) }
        assertEquals(listOf("1", "download-2"), names())
        // The size of the waiting download still counts.
        assertEquals(KeywordModelFiles(1, 1, 10), store.files())
    }

    @Test fun useAnywaySwitchesWithoutAnotherCheck() = runBlocking {
        for (old in listOf("1", "3")) {
            put(old, "download-2")
            assertTrue(store(wanted = 2, previous = 1) { 0.0 }.install())

            val restarted = store(wanted = 2, previous = 1) { error("Checked again") }
            restarted.cleanUp()
            restarted.useUndecided()

            assertEquals(KeywordModelStatus(UP_TO_DATE, null), restarted.status.value)
            assertEquals(listOf("2"), names())
            assertEquals(KeywordModelStatus(UP_TO_DATE, null), status(wanted = 2, previous = 1))
            File(folder.root, "2").deleteRecursively()
        }
    }

    @Test fun useAnywayReplacesTheSameModelThatCouldNotBeLoaded() = runBlocking {
        put("1", "download-1")
        val store = store(wanted = 1) { 0.5 }
        assertThrows(OrtException::class.java) { store.load(File(folder.root, "1")) { throw OrtException("Broken") } }
        assertTrue(store.install())
        assertEquals(waiting(NOT_LOADABLE, 0.5), status(wanted = 1))

        store.useUndecided()

        assertEquals(KeywordModelStatus(UP_TO_DATE, null), store.status.value)
        assertEquals("download-1", content("1"))
    }

    @Test fun deleteWithoutUsingGoesBackToWhatWasThere() = runBlocking {
        put("1", "download-2")
        val store = store(wanted = 2, previous = 1) { 0.5 }
        assertTrue(store.install())

        store.deleteUnfinished()

        assertEquals(KeywordModelStatus(UPDATE_OFFERED, null), store.status.value)
        assertEquals(listOf("1"), names())
    }

    @Test fun useAnywayWaitsForATaggingJobAndTheLastTapCounts() = runBlocking {
        put("1", "download-2")
        val store = store(wanted = 2, previous = 1) { 0.5 }
        assertTrue(store.install())
        store.lock.lock()

        val use = launch(start = CoroutineStart.UNDISPATCHED) { store.useUndecided() }

        assertNull(withTimeoutOrNull(100) { use.join() })
        assertEquals(waiting(UPDATE_OFFERED, 0.5), store.status.value)
        store.deleteUnfinished()
        store.lock.unlock()
        use.join()
        assertEquals(KeywordModelStatus(UPDATE_OFFERED, null), store.status.value)
        assertEquals(listOf("1"), names())
    }

    @Test fun anotherWantedModelRemovesTheWaitingDownload() = runBlocking {
        put("1", "download-2")
        assertTrue(store(wanted = 2, previous = 1) { 0.5 }.install())

        assertEquals(KeywordModelStatus(UPDATE_NEEDED, null), status(wanted = 3, previous = 2))
        assertEquals(listOf("1"), names())
    }

    @Test fun aConfidenceThatCannotBeReadIsCheckedAgain() = runBlocking {
        for (text in listOf("", "abc", "NaN", "7", "-0.1")) {
            put("download-1")
            File(folder.root, "download-1/confidence").writeText(text)

            assertEquals(text, KeywordModelStatus(NOT_DOWNLOADED, null), status(wanted = 1))

            assertTrue(store(wanted = 1) { 0.5 }.install())
            assertEquals(text, waiting(NOT_DOWNLOADED, 0.5), status(wanted = 1))
        }
    }

    /** Stop and Delete partial data, while the check goes on because nothing can cancel it. */
    @Test fun aDownloadDeletedDuringAFailedCheckLeavesNothing() {
        put("download-1")
        lateinit var store: KeywordModelStore
        store = store(wanted = 1) { runBlocking { store.deleteUnfinished() }; 0.5 }

        assertThrows(IOException::class.java) { runBlocking { store.install() } }

        assertEquals(KeywordModelStatus(NOT_DOWNLOADED, null), store.status.value)
        assertEquals(emptyList<String>(), names())
        assertEquals(KeywordModelStatus(NOT_DOWNLOADED, null), status(wanted = 1))
    }

    @Test fun taggingIsOnWithSwitchAndModel() = runBlocking {
        suspend fun on(store: KeywordModelStore, switch: Boolean) =
            withTimeoutOrNull(100) { store.taggingOn(flowOf(switch)).first() }
        suspend fun check(expected: Boolean, wanted: Int, previous: Int? = null) {
            val store = store(wanted, previous)
            assertNull(on(store, true))
            store.cleanUp()
            assertEquals(expected, on(store, true))
            assertEquals(false, on(store, false))
        }
        check(false, wanted = 1)
        put("1")
        check(true, wanted = 1)
        check(true, wanted = 2, previous = 1)
        check(true, wanted = 3, previous = 2)
        assertThrows(OrtException::class.java) { store(1).load(File(folder.root, "1")) { throw OrtException("Broken") } }
        check(true, wanted = 1)
    }

    @Test fun theSwitchWaitsForATaggingJob() = runBlocking {
        put("1", "download-2")
        val store = store(wanted = 2, previous = 1)
        store.lock.lock()

        val install = async(start = CoroutineStart.UNDISPATCHED) { store.install() }

        assertNull(withTimeoutOrNull(100) { install.join() })
        assertEquals(listOf("1", "download-2"), names())
        store.lock.unlock()
        assertTrue(install.await())
        assertEquals(listOf("2"), names())
    }

    @Test fun theModelInUseIsOpenedWithItsOwnEntry() {
        fun opened(wanted: Int, previous: Int? = null) =
            store(wanted, previous).loadCurrent { model, file -> model.number to file.readText() }

        assertNull(opened(wanted = 2, previous = 1))
        put("1")
        assertEquals(1 to "1", opened(wanted = 2, previous = 1))
        assertNull(opened(wanted = 3, previous = 2))
        put("2")
        assertEquals(2 to "2", opened(wanted = 2, previous = 1))
    }

    @Test fun aModelThatCannotBeLoadedIsNotOpenedAgain() {
        put("1")
        assertThrows(OrtException::class.java) { store(1).loadCurrent<Any> { _, _ -> throw OrtException("Broken") } }

        assertNull(store(1).loadCurrent { _, _ -> error("Opened again") })
    }

    @Test fun anUnreadableVocabularySaysNothingAboutTheModel() {
        put("1")
        assertThrows(IOException::class.java) { store(1).loadCurrent<Any> { _, _ -> throw IOException() } }

        assertEquals(UP_TO_DATE, state(wanted = 1))
    }
}
