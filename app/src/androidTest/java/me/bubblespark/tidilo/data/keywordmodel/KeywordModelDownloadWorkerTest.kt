package me.bubblespark.tidilo.data.keywordmodel

import android.content.Context
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.ListenableWorker
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.TestListenableWorkerBuilder
import androidx.work.workDataOf
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class KeywordModelDownloadWorkerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext

    /** Android's own HTTP client and ONNX Runtime do the work, which no JVM test has. */
    @Test
    fun downloadsResumesAndSwitches() {
        val model = instrumentation.context.assets.open("tiny-keyword-model.onnx").use { it.readBytes() }
        val vocab = "▁a\t-1.0\n".toByteArray()
        val root = File(context.cacheDir, "keyword-model-download-test").apply { deleteRecursively() }
        val store = KeywordModelStore(root, testModel(2, model, vocab), testModel(1, model, vocab)) {
            openKeywordModelRuntime().createSession(it.path).close()
            1.0
        }
        val ranges = CopyOnWriteArrayList<String>()
        val server = ServerSocket(0)
        try {
            File(root, "1").mkdirs()
            serve(server, model, vocab, ranges)

            assertEquals(ListenableWorker.Result.retry(), run(store, server.localPort))
            assertEquals(100L, File(root, "download-2/model.onnx").length())
            assertEquals(ListenableWorker.Result.success(), run(store, server.localPort))

            assertEquals(listOf("bytes=0-", "bytes=0-", "bytes=100-"), ranges)
            assertEquals(KeywordModelState.UP_TO_DATE, store.state.value)
            assertEquals(listOf("2"), root.list().orEmpty().toList())
            assertArrayEquals(model, File(root, "2/model.onnx").readBytes())
        } finally {
            server.close()
            root.deleteRecursively()
        }
    }

    private fun run(store: KeywordModelStore, port: Int) = runBlocking {
        TestListenableWorkerBuilder<KeywordModelDownloadWorker>(context)
            .setInputData(workDataOf(KeywordModelDownload.ALLOW_METERED to true))
            .setWorkerFactory(object : WorkerFactory() {
                override fun createWorker(appContext: Context, workerClassName: String, workerParameters: WorkerParameters) =
                    KeywordModelDownloadWorker(appContext, workerParameters, "http://127.0.0.1:$port") { store }
            }).build().doWork()
    }

    /** Answers a range as GitHub does, but ends the first answer with the model after 100 bytes. */
    private fun serve(server: ServerSocket, model: ByteArray, vocab: ByteArray, ranges: MutableList<String>) = thread(isDaemon = true) {
        var cut = true
        val _ = runCatching {
            while (true) server.accept().use { socket ->
                val lines = socket.getInputStream().bufferedReader().let { reader ->
                    generateSequence { reader.readLine() }.takeWhile { it.isNotEmpty() }.toList()
                }
                val range = lines.first { it.startsWith("Range: ") }.removePrefix("Range: ")
                ranges += range
                val file = if (".onnx" in lines.first()) model else vocab
                val rest = file.drop(range.removePrefix("bytes=").removeSuffix("-").toInt()).toByteArray()
                val sent = if (file === model && cut) rest.copyOf(100).also { cut = false } else rest
                socket.getOutputStream().apply {
                    write("HTTP/1.1 206 Partial Content\r\nContent-Length: ${rest.size}\r\nConnection: close\r\n\r\n".toByteArray())
                    write(sent)
                    flush()
                }
            }
        }
    }

    private fun testModel(number: Int, model: ByteArray, vocab: ByteArray) =
        KeywordModel(number, file(model), file(vocab), 0.0, 1.0, 256, emptyList(), KeywordModelCheck("", "", emptyList()))

    private fun file(bytes: ByteArray) = KeywordModelFile(bytes.size.toLong(),
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) })
}
