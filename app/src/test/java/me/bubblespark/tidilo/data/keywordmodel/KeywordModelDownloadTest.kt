package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OrtException
import android.content.ContextWrapper
import androidx.work.Data
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.workDataOf
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.ServerSocket
import java.net.URL
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import me.bubblespark.tidilo.data.cache.MediaCacheStore
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class KeywordModelDownloadTest {
    @get:Rule val folder = TemporaryFolder()

    private val modelBytes = ByteArray(300_000) { (it * 31).toByte() }
    private val vocabBytes = ByteArray(5_000) { (it * 7).toByte() }

    private class Request(val path: String, val headers: Map<String, String>)

    private val requests = CopyOnWriteArrayList<Request>()
    /** What the server does with a request; the default answers as GitHub does. */
    @Volatile private var answer: (Request, ByteArray) -> Answer = { request, bytes -> partial(request, bytes) }

    private class Answer(val status: String, val length: Int, val body: ByteArray)

    private fun from(request: Request) = request.headers.getValue("range").removePrefix("bytes=").removeSuffix("-").toInt()

    private fun partial(request: Request, bytes: ByteArray, sent: Int = Int.MAX_VALUE): Answer {
        val rest = bytes.copyOfRange(from(request), bytes.size)
        return Answer("206 Partial Content", rest.size, rest.copyOf(minOf(sent, rest.size)))
    }

    private val server = ServerSocket(0).also { server ->
        thread(isDaemon = true) {
            val _ = runCatching {
                while (true) server.accept().use { socket ->
                    val lines = socket.getInputStream().bufferedReader().let { reader ->
                        generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                    }
                    val request = Request(lines.first().split(' ')[1],
                        lines.drop(1).associate { it.substringBefore(':').lowercase() to it.substringAfter(": ") })
                    requests += request
                    val answer = answer(request, if (request.path.endsWith(".onnx")) modelBytes else vocabBytes)
                    socket.getOutputStream().apply {
                        write("HTTP/1.1 ${answer.status}\r\nContent-Length: ${answer.length}\r\nConnection: close\r\n\r\n".toByteArray())
                        write(answer.body)
                        flush()
                    }
                }
            }
        }
    }

    @After fun closeServer() = server.close()

    private val root get() = File(folder.root, "no_backup/keyword-models")

    private fun file(bytes: ByteArray) = KeywordModelFile(bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })

    private fun store(wanted: Int = 1, previous: Int? = null, check: (File) -> Double = { 1.0 }) =
        KeywordModelStore(root, testKeywordModel(wanted, file(modelBytes), file(vocabBytes)), previous?.let { testKeywordModel(it) }, check)

    private val progress = CopyOnWriteArrayList<Long>()

    private fun download(store: KeywordModelStore = store(), freeBytes: Long = Long.MAX_VALUE,
        connect: (URL) -> HttpURLConnection = { it.openConnection() as HttpURLConnection }) = runBlocking {
        downloadKeywordModel(store, "http://127.0.0.1:${server.localPort}", connect, { freeBytes }) { progress += it }
    }

    private fun loseConnectionAfter(sent: Int) {
        answer = { request, bytes -> partial(request, bytes, if (request.path.endsWith(".onnx")) sent else Int.MAX_VALUE) }
    }

    private fun serveAll() { answer = { request, bytes -> partial(request, bytes) } }

    private fun partFile(number: Int = 1) = File(root, "download-$number/model.onnx")

    private fun assertInstalled(number: Int = 1) {
        assertEquals(listOf("$number"), root.list().orEmpty().toList())
        assertTrue(modelBytes.contentEquals(File(root, "$number/model.onnx").readBytes()))
        assertTrue(vocabBytes.contentEquals(File(root, "$number/vocab.txt").readBytes()))
    }

    @Test fun downloadsBothFilesOfTheWantedModel() {
        assertNull(download())

        assertInstalled()
        assertEquals(listOf("/keyword-model-v1/tidilo-keyword-model-v1-vocab.txt", "/keyword-model-v1/tidilo-keyword-model-v1.onnx"),
            requests.map { it.path })
        assertEquals((modelBytes.size + vocabBytes.size).toLong(), progress.last())
        assertEquals(progress.sorted(), progress)
    }

    @Test fun requestsSayNothingAboutThePhone() {
        val _ = download()
        requests.forEach { request ->
            assertEquals("Tidilo", request.headers["user-agent"])
            assertEquals(emptySet<String>(),
                request.headers.keys - setOf("user-agent", "accept-encoding", "range", "host", "accept", "connection"))
        }
    }

    @Test fun aLostConnectionIsResumedWhereItEnded() {
        loseConnectionAfter(100_000)
        assertThrows(IOException::class.java) { download() }
        assertEquals(100_000L, partFile().length())
        serveAll()

        assertNull(download())

        assertEquals("bytes=100000-", requests.last().headers["range"])
        assertEquals("/keyword-model-v1/tidilo-keyword-model-v1.onnx", requests.last().path)
        assertEquals(3, requests.size)
        assertInstalled()
    }

    @Test fun aServerThatSendsTheWholeFileAgainIsAccepted() {
        loseConnectionAfter(100_000)
        assertThrows(IOException::class.java) { download() }
        answer = { _, bytes -> Answer("200 OK", bytes.size, bytes) }

        assertNull(download())

        assertInstalled()
    }

    @Test fun anUnexpectedAnswerChangesNothingAndIsTriedAgain() {
        loseConnectionAfter(100_000)
        assertThrows(IOException::class.java) { download() }
        val page = "Sign in to this network".toByteArray()
        for (unexpected in listOf(Answer("200 OK", page.size, page), Answer("503 Service Unavailable", 0, ByteArray(0)))) {
            answer = { _, _ -> unexpected }
            assertThrows(IOException::class.java) { download() }
            assertEquals(100_000L, partFile().length())
        }
    }

    @Test fun aBrokenFileIsDeletedAndTheOldModelStays() {
        File(root, "1").mkdirs()
        answer = { request, bytes -> partial(request, bytes).apply { if (request.path.endsWith(".onnx")) body[7]++ } }
        val store = store(wanted = 2, previous = 1)

        assertEquals(KeywordModelFailure.BROKEN_FILE, download(store))

        assertFalse(partFile(2).exists())
        assertEquals(KeywordModelState.UPDATE_OFFERED, store.state.value)
        serveAll()
        assertNull(download(store))
        assertInstalled(2)
    }

    @Test fun fullStorageEndsTheDownload() {
        val total = (modelBytes.size + vocabBytes.size).toLong()
        assertEquals(KeywordModelFailure.NO_SPACE, download(freeBytes = total - 1))
        assertEquals(0, requests.size)

        // It filled up after a part was written: only what is missing counts.
        loseConnectionAfter(100_000)
        assertThrows(IOException::class.java) { download(freeBytes = total) }
        assertEquals(KeywordModelFailure.NO_SPACE, download(freeBytes = 199_999))
        serveAll()
        assertNull(download(freeBytes = 200_000))
        assertInstalled()
    }

    @Test fun aMeteredNetworkNeedsTheYes() {
        assertFalse(mayDownload(unmetered = false, allowMetered = false))
        assertTrue(mayDownload(unmetered = false, allowMetered = true))
        assertTrue(mayDownload(unmetered = true, allowMetered = false))
    }

    @Test fun aChangeToMobileDataWaitsWithoutTheYesAndGoesOnWithIt() {
        fun connect(allowMetered: Boolean): (URL) -> HttpURLConnection = { url ->
            if (!mayDownload(unmetered = false, allowMetered)) throw IOException("Waiting for an unmetered network")
            url.openConnection() as HttpURLConnection
        }
        assertEquals(NetworkType.UNMETERED, KeywordModelDownload.request(false).workSpec.constraints.requiredNetworkType)
        assertEquals(NetworkType.CONNECTED, KeywordModelDownload.request(true).workSpec.constraints.requiredNetworkType)
        loseConnectionAfter(100_000)
        assertThrows(IOException::class.java) { download() }
        serveAll()

        assertThrows(IOException::class.java) { download(connect = connect(allowMetered = false)) }
        assertEquals(100_000L, partFile().length())
        assertEquals(2, requests.size)

        assertNull(download(connect = connect(allowMetered = true)))
        assertInstalled()
    }

    @Test fun aDownloadThatWaitsForTheUserIsNeitherLoadedNorCheckedAgain() {
        var checks = 0
        assertNull(download(store { checks++; 0.5 }))
        assertEquals(2, requests.size)

        val next = store { checks++; 0.5 }
        assertNull(download(next))

        assertEquals(KeywordModelStatus(KeywordModelState.NOT_DOWNLOADED, 0.5), next.status.value)
        assertEquals(1, checks)
        assertEquals(2, requests.size)
        assertTrue(modelBytes.contentEquals(partFile().readBytes()))
    }

    @Test fun aModelThatDoesNotLoadIsDeletedAndTheOldOneStays() {
        File(root, "1").mkdirs()
        val store = store(wanted = 2, previous = 1) { throw OrtException("Broken") }

        assertEquals(KeywordModelFailure.NOT_LOADABLE, download(store))

        assertEquals(listOf("1"), root.list().orEmpty().toList())
        assertEquals(KeywordModelState.UPDATE_OFFERED, store.state.value)
    }

    @Test fun anAppUpdateInTheMiddleDownloadsTheNewModelOnly() {
        File(root, "1").mkdirs()
        loseConnectionAfter(100_000)
        assertThrows(IOException::class.java) { download(store(wanted = 2, previous = 1)) }
        serveAll()
        requests.clear()

        assertNull(download(store(wanted = 3, previous = 2)))

        assertEquals(setOf("/keyword-model-v3"), requests.map { it.path.substringBeforeLast('/') }.toSet())
        assertEquals(setOf("bytes=0-"), requests.map { it.headers["range"] }.toSet())
        assertInstalled(3)
    }

    @Test fun aJobThatStartsAgainAfterTheSwitchDownloadsNothing() {
        assertNull(download())
        requests.clear()

        assertNull(download())

        assertEquals(0, requests.size)
        assertInstalled()
    }

    @Test fun aStopWhileATaggingJobRunsKeepsTheCompleteDownload() = runBlocking {
        val store = store()
        store.lock.lock()
        val waiting = async(start = CoroutineStart.UNDISPATCHED) {
            downloadKeywordModel(store, "http://127.0.0.1:${server.localPort}", { it.openConnection() as HttpURLConnection },
                { Long.MAX_VALUE }) { progress += it }
        }
        withTimeout(5_000) { while (partFile().length() < modelBytes.size) delay(10) }
        waiting.cancelAndJoin()
        store.lock.unlock()
        requests.clear()

        assertNull(downloadKeywordModel(store, "http://127.0.0.1:${server.localPort}",
            { it.openConnection() as HttpURLConnection }, { Long.MAX_VALUE }) {})

        assertEquals(0, requests.size)
        assertInstalled()
    }

    private fun info(state: WorkInfo.State, allowMetered: Boolean = false, attempts: Int = 0,
        stopReason: Int = WorkInfo.STOP_REASON_NOT_STOPPED, output: Data = Data.EMPTY, progress: Data = Data.EMPTY) =
        WorkInfo(UUID(0, 1), state, emptySet(), output, progress, attempts, 0,
            KeywordModelDownload.request(allowMetered).workSpec.constraints, 0, null, 0, stopReason)

    @Test fun aQueuedJobTellsWhatItWaitsFor() {
        val busy = KeywordModelJob.Running(0)
        val appEnded = WorkInfo.STOP_REASON_UNKNOWN
        for (allowMetered in listOf(false, true)) for (connection in KeywordModelConnection.entries) {
            val met = connection == KeywordModelConnection.UNMETERED || allowMetered && connection == KeywordModelConnection.METERED
            fun check(expected: KeywordModelJob, attempts: Int, stopReason: Int) = assertEquals(
                "$allowMetered $connection $attempts $stopReason",
                if (met) expected else KeywordModelJob.Waiting(unmetered = !allowMetered),
                keywordModelJob(listOf(info(WorkInfo.State.ENQUEUED, allowMetered, attempts, stopReason)), connection))
            check(busy, attempts = 0, WorkInfo.STOP_REASON_NOT_STOPPED)
            check(KeywordModelJob.Retrying, attempts = 1, WorkInfo.STOP_REASON_NOT_STOPPED)
            check(busy, attempts = 1, WorkInfo.STOP_REASON_TIMEOUT)
            check(busy, attempts = 1, appEnded)
        }
    }

    @Test fun aRunningOrFinishedJobTellsItsResult() {
        fun job(info: WorkInfo?) = keywordModelJob(listOfNotNull(info), KeywordModelConnection.NONE)
        fun failed(vararg output: Pair<String, Any?>) = job(info(WorkInfo.State.FAILED, output = workDataOf(*output)))

        assertEquals(KeywordModelJob.None, job(null))
        assertEquals(KeywordModelJob.None, job(info(WorkInfo.State.SUCCEEDED)))
        assertEquals(KeywordModelJob.None, job(info(WorkInfo.State.CANCELLED)))
        assertEquals(KeywordModelJob.Running(0), job(info(WorkInfo.State.RUNNING)))
        assertEquals(KeywordModelJob.Running(7), job(info(WorkInfo.State.RUNNING, progress = workDataOf(KeywordModelDownload.BYTES to 7L))))
        for (reason in KeywordModelFailure.entries) assertEquals(KeywordModelJob.Failed(reason, 2, UUID(0, 1).toString()),
            failed(KeywordModelDownload.FAILURE to reason.name, KeywordModelDownload.NUMBER to 2))
        assertEquals(KeywordModelJob.Failed(KeywordModelFailure.BROKEN_FILE, 2, UUID(0, 1).toString()),
            failed(KeywordModelDownload.FAILURE to "SOMETHING_NEW", KeywordModelDownload.NUMBER to 2))
        assertEquals(KeywordModelJob.None, failed(KeywordModelDownload.FAILURE to KeywordModelFailure.NO_SPACE.name))
    }

    @Test fun aHandedOverDownloadTellsWhatTheNewRunDoes() {
        val lost = info(WorkInfo.State.SUCCEEDED)
        for ((next, expected) in listOf(
            info(WorkInfo.State.ENQUEUED) to KeywordModelJob.Running(0),
            info(WorkInfo.State.RUNNING, progress = workDataOf(KeywordModelDownload.BYTES to 7L)) to KeywordModelJob.Running(7),
            info(WorkInfo.State.FAILED, output = workDataOf(KeywordModelDownload.FAILURE to KeywordModelFailure.NO_SPACE.name,
                KeywordModelDownload.NUMBER to 2)) to KeywordModelJob.Failed(KeywordModelFailure.NO_SPACE, 2, UUID(0, 1).toString()),
            info(WorkInfo.State.SUCCEEDED) to KeywordModelJob.None
        )) for (infos in listOf(listOf(lost, next), listOf(next, lost)))
            assertEquals(expected, keywordModelJob(infos, KeywordModelConnection.UNMETERED))
    }

    @Test fun clearingTheCacheKeepsTheModelAndAnUnfinishedDownload() = runBlocking {
        val context = object : ContextWrapper(null) {
            override fun getCacheDir() = File(folder.root, "cache")
            override fun getFilesDir() = File(folder.root, "files")
            override fun getNoBackupFilesDir() = File(folder.root, "no_backup")
        }
        // The store that the app uses, not a folder of the test's own choice.
        val download = KeywordModelStore.create(context).download
        val model = File(download.parentFile, "${WANTED_KEYWORD_MODEL.number}")
        for (file in listOf(download, model)) assertTrue(file.mkdirs())

        // The app's own button, then Android's, which empties the whole folder.
        MediaCacheStore(context.cacheDir).clearCache()
        context.cacheDir.deleteRecursively()

        assertTrue(download.exists() && model.exists())
    }
}
