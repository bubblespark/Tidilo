package me.bubblespark.tidilo.data.browserimport

import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.parser.ArticleNetwork
import me.bubblespark.tidilo.parser.ArticleResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Page fetches of queued bookmarks never use mobile data while Wi-Fi only is on. */
class EnrichmentNetworkGateTest {
    private var wifiOnly = true
    private var networks = listOf("cell" to false)
    private val requests = mutableListOf<Pair<String, String>>()

    private val fetcher = GatedArticleNetwork(
        candidates = { networks },
        isWifi = { name -> networks.firstOrNull { it.first == name }?.second },
        wifiOnly = { wifiOnly },
        open = { name ->
            object : ArticleNetwork {
                override val scopeKey = name
                override suspend fun fetch(url: String) = ArticleResponse(url, 200, ByteArray(0), null).also { requests += name to url }
            }
        }
    )

    private fun fetchFails() = runBlocking {
        try {
            fetcher.fetch("https://a.example/")
            fail("Expected no allowed network")
        } catch (_: EnrichmentNetworkUnavailable) {
        }
    }

    @Test fun wifiOnly_withOnlyMobile_makesNoRequest() {
        fetchFails()
        assertTrue(requests.isEmpty())
    }

    @Test fun wifiOnly_prefersWifi() = runBlocking {
        networks = listOf("cell" to false, "wifi" to true)
        fetcher.fetch("https://a.example/")
        assertEquals(listOf("wifi" to "https://a.example/"), requests)
    }

    @Test fun mobileAllowed_whenWifiOnlyIsOff() = runBlocking {
        wifiOnly = false
        fetcher.fetch("https://a.example/")
        assertEquals(listOf("cell" to "https://a.example/"), requests)
    }

    @Test fun boundNetworkLeavingWifi_makesNoRequest() {
        networks = listOf("wifi" to true)
        var calls = 0
        val gate = GatedArticleNetwork(
            candidates = { networks },
            // Selected as Wi-Fi, but no longer Wi-Fi when the request is about to start.
            isWifi = { calls++; false },
            wifiOnly = { wifiOnly },
            open = { error("must not open a request") }
        )
        runBlocking {
            try {
                gate.fetch("https://a.example/")
                fail("Expected no allowed network")
            } catch (_: EnrichmentNetworkUnavailable) {
            }
        }
        assertEquals(1, calls)
    }

    private fun failingGate(afterFailure: () -> Unit) = GatedArticleNetwork(
        candidates = { networks },
        isWifi = { name -> networks.firstOrNull { it.first == name }?.second },
        wifiOnly = { wifiOnly },
        open = {
            object : ArticleNetwork {
                override val scopeKey = "wifi"
                override suspend fun fetch(url: String): ArticleResponse {
                    afterFailure()
                    throw java.io.IOException("Unable to resolve host")
                }
            }
        }
    )

    @Test fun wifiLostDuringRequest_waitsWithoutAnAttempt() {
        networks = listOf("wifi" to true)
        val gate = failingGate { networks = listOf("cell" to false) }
        runBlocking {
            try {
                gate.fetch("https://a.example/")
                fail("Expected no allowed network")
            } catch (_: EnrichmentNetworkUnavailable) {
            }
        }
    }

    @Test fun failureOnAStillAllowedNetwork_isReported() {
        networks = listOf("wifi" to true)
        val gate = failingGate {}
        runBlocking {
            try {
                gate.fetch("https://a.example/")
                fail("Expected the request failure")
            } catch (e: java.io.IOException) {
                assertTrue(e !is EnrichmentNetworkUnavailable)
            }
        }
    }
}
