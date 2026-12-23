package me.bubblespark.tidilo.data

import java.io.IOException
import java.net.InetAddress
import java.net.ServerSocket
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/** Serves one article on this device and holds every answer to it until [release]. */
internal class SharedPageServer : AutoCloseable {
    private val socket = ServerSocket(0, 8, InetAddress.getByName("127.0.0.1"))
    private val requested = CountDownLatch(1)
    private val released = CountDownLatch(1)
    private val count = AtomicInteger()
    val url = "http://127.0.0.1:${socket.localPort}/article-${UUID.randomUUID()}"
    val articleRequests: Int get() = count.get()

    private val worker = thread(isDaemon = true, name = "shared-page-server") {
        while (!socket.isClosed) {
            try {
                socket.accept().use { client ->
                    val input = client.getInputStream().bufferedReader()
                    val isArticle = "/article-" in input.readLine().orEmpty()
                    while (!input.readLine().isNullOrEmpty()) { /* Read through the HTTP headers. */ }
                    if (isArticle) {
                        count.incrementAndGet()
                        requested.countDown()
                        released.await(20, TimeUnit.SECONDS)
                    }
                    val body = if (isArticle) "<html><head><title>Shared</title></head><body><article><p>Shared page.</p></article></body></html>" else ""
                    val status = if (isArticle) "200 OK" else "404 Not Found"
                    client.getOutputStream().apply {
                        write(("HTTP/1.1 $status\r\nContent-Type: text/html; charset=utf-8\r\n" +
                            "Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body").toByteArray())
                        flush()
                    }
                }
            } catch (_: IOException) { /* Closing the socket ends the loop. */ }
        }
    }

    fun awaitRequest() = check(requested.await(10, TimeUnit.SECONDS)) { "The page was not requested" }

    fun release() = released.countDown()

    override fun close() {
        release()
        socket.close()
        worker.join(1_000)
    }
}
