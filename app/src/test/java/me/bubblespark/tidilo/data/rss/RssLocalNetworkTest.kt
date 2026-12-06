package me.bubblespark.tidilo.data.rss

import java.net.InetAddress
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RssLocalNetworkTest {

    private fun local(literal: String) = isLocalNetworkAddress(InetAddress.getByName(literal))

    @Test
    fun privateLinkLocalCgnatAndMulticastAddressesAreLocal() {
        listOf(
            "10.0.0.1", "172.16.0.1", "172.31.255.255", "192.168.1.10", "169.254.1.1",
            "100.64.0.1", "100.127.255.255", "224.0.0.251", "255.255.255.255",
            "fe80::1", "fd00::1", "fc00::1", "ff02::fb"
        ).forEach { assertTrue(it, local(it)) }
    }

    @Test
    fun publicAndLoopbackAddressesAreNotLocal() {
        listOf(
            "8.8.8.8", "172.32.0.1", "172.15.255.255", "100.63.255.255", "100.128.0.1",
            "2001:4860:4860::8888", "127.0.0.1", "::1"
        ).forEach { assertFalse(it, local(it)) }
    }
}
