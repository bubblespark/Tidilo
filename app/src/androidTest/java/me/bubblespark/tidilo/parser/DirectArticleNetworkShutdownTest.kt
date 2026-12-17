package me.bubblespark.tidilo.parser

import androidx.test.platform.app.InstrumentationRegistry
import java.net.ServerSocket
import java.net.Socket
import kotlin.concurrent.thread
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.fail
import org.junit.Test

/** A transport of its own can be released right after a cancelled fetch, and never creates an engine to do so. */
class DirectArticleNetworkShutdownTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val server = ServerSocket(0)
    private val clients = mutableListOf<Socket>()
    private val url = "http://127.0.0.1:${server.localPort}/"

    @After fun tearDown() {
        server.close()
        synchronized(clients) { clients.forEach { it.close() } }
    }

    /** Accepts connections and answers each with [response], or holds it open when null. */
    private fun serve(response: String?) = thread(isDaemon = true) {
        runCatching {
            while (true) {
                val socket = server.accept()
                synchronized(clients) { clients += socket }
                if (response != null) socket.getOutputStream().apply { write(response.toByteArray()); flush() }
            }
        }
    }

    @Test fun neverUsed_createsNoEngine() {
        val transport = DirectArticleNetwork(context)
        transport.shutdown()
        assertFalse(transport.engineCreated)
    }

    @Test fun shutdownRightAfterATimeout_doesNotThrow() = runBlocking {
        serve(response = null)
        val transport = DirectArticleNetwork(context)

        assertNull(withTimeoutOrNull(500) { transport.fetch(url) })
        transport.shutdown()
    }

    @Test fun shutdownRightAfterA404_doesNotThrow() = runBlocking {
        serve("HTTP/1.1 404 Not Found\r\nContent-Length: 1000000\r\nContent-Type: text/html\r\n\r\n")
        val transport = DirectArticleNetwork(context)

        try {
            transport.fetch(url)
            fail("Expected a 404")
        } catch (e: ArticleHttpFailure) {
            assertEquals(404, e.code)
        }
        transport.shutdown()
    }
}
