package me.bubblespark.tidilo.data.rss

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Build
import android.os.SystemClock
import androidx.core.content.ContextCompat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.URL
import java.net.SocketTimeoutException
import java.nio.charset.Charset
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.parser.RssFeedParser

internal class RssWifiUnavailable : IOException("Waiting for Wi-Fi")

/** Sentinel stored as a feed error; the UI maps it to a localized message and a grant action. */
internal const val LOCAL_NETWORK_PERMISSION_REQUIRED = "LOCAL_NETWORK_PERMISSION_REQUIRED"
internal const val LOCAL_NETWORK_PERMISSION_MESSAGE = "Local network access permission is required"

/** Messages of failures that [RssHttpClient] finds itself. They are stored as feed errors, so the values must not change. */
internal const val RSS_INVALID_REDIRECT = "Invalid feed redirect"
internal const val RSS_TOO_MANY_REDIRECTS = "Too many feed redirects"
/** Followed by the limit in bytes. */
internal const val RSS_TOO_LARGE_PREFIX = "Response exceeds limit of "

/** Android 17+ blocks local-network traffic until ACCESS_LOCAL_NETWORK is granted. */
internal class RssLocalNetworkPermissionRequired(cause: Throwable? = null) :
    IOException(LOCAL_NETWORK_PERMISSION_MESSAGE, cause)

/** RSS connections are bound to a concrete network so Wi-Fi loss cannot fall back to cellular. */
private val ENCODING_REGEX = Regex("encoding=[\"']([^\"']+)")

internal class RssHttpClient(context: Context, private val wifiOnly: () -> Boolean) {
    private val appContext = context.applicationContext
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)

    fun availableNetwork(): Network? = selectRssNetwork(validatedNetworks(connectivity), wifiOnly())

    suspend fun request(url: String, headers: Map<String, String>, maxBytes: Int = MAX_BYTES): RssHttpPage = withContext(Dispatchers.IO) {
        val network = availableNetwork() ?: throw RssWifiUnavailable()
        fun ensurePermittedNetwork(): NetworkCapabilities {
            val caps = connectivity.getNetworkCapabilities(network)
            if (caps == null || !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) ||
                !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) ||
                (wifiOnly() && !caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI))) throw RssWifiUnavailable()
            return caps
        }
        val deadline = SystemClock.elapsedRealtime() + 30_000L
        fun remaining(): Int = (deadline - SystemClock.elapsedRealtime()).let {
            if (it <= 0) throw SocketTimeoutException("RSS request exceeded 30 seconds")
            it.coerceAtMost(10_000L).toInt()
        }
        var currentUrl = url
        // The OS fails blocked local traffic like any other connection error, so classify only after a failure.
        fun localNetworkBlocked(error: IOException): IOException {
            val caps = ensurePermittedNetwork()
            if (error is RssWifiUnavailable || hasLocalNetworkAccess(appContext)) return error
            val addresses = try { network.getAllByName(URL(currentUrl).host).toList() } catch (_: IOException) { return error }
            val onLink = connectivity.getLinkProperties(network)?.routes.orEmpty()
                .filter { !it.hasGateway() && it.destination.prefixLength > 0 }
                .map { it.destination.address to it.destination.prefixLength }
            val excluded = caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) ||
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN)
            return if (isLocalNetworkBlock(addresses, excluded, onLink)) RssLocalNetworkPermissionRequired(error) else error
        }
        repeat(6) {
            currentCoroutineContext().ensureActive()
            ensurePermittedNetwork()
            val connection = try { network.openConnection(URL(currentUrl)) as HttpURLConnection }
                catch (error: IOException) { throw localNetworkBlocked(error) }
            try {
                connection.connectTimeout = remaining()
                connection.readTimeout = remaining()
                connection.instanceFollowRedirects = false
                connection.setRequestProperty("User-Agent", me.bubblespark.tidilo.parser.WebPageParser.USER_AGENT)
                me.bubblespark.tidilo.parser.WebPageParser.REQUEST_HEADERS.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                headers.forEach { (key, value) -> connection.setRequestProperty(key, value) }
                connection.connect()
                ensurePermittedNetwork()
                connection.readTimeout = remaining()
                val status = connection.responseCode
                ensurePermittedNetwork()
                remaining()
                if (status in listOf(301, 302, 303, 307, 308)) {
                    currentUrl = RssFeedParser.httpUrl(currentUrl, connection.getHeaderField("Location").orEmpty())
                        ?: throw IOException(RSS_INVALID_REDIRECT)
                } else {
                    if (status != 200) return@withContext RssHttpPage(status, currentUrl, "",
                        connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"))
                    if (connection.contentLengthLong > maxBytes) throw IOException("$RSS_TOO_LARGE_PREFIX$maxBytes bytes")
                    val output = ByteArrayOutputStream()
                    connection.inputStream.use { input ->
                        val buffer = ByteArray(8192)
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val caps = connectivity.getNetworkCapabilities(network)
                            if (wifiOnly() && caps?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) != true) throw RssWifiUnavailable()
                            connection.readTimeout = remaining()
                            val read = input.read(buffer)
                            remaining()
                            if (read < 0) break
                            if (output.size() + read > maxBytes) throw IOException("$RSS_TOO_LARGE_PREFIX$maxBytes bytes")
                            output.write(buffer, 0, read)
                        }
                    }
                    val bytes = output.toByteArray()
                    val declared = me.bubblespark.tidilo.parser.CHARSET_REGEX
                        .find(connection.contentType.orEmpty())?.groupValues?.get(1)
                        ?: ENCODING_REGEX.find(String(bytes.take(200).toByteArray(), Charsets.US_ASCII))?.groupValues?.get(1)
                    val charset = declared?.let { runCatching { Charset.forName(it) }.getOrNull() } ?: Charsets.UTF_8
                    return@withContext RssHttpPage(status, currentUrl, String(bytes, charset),
                        connection.getHeaderField("ETag"), connection.getHeaderField("Last-Modified"), bytes, connection.contentType)
                }
            } catch (error: IOException) { throw localNetworkBlocked(error) }
            finally { connection.disconnect() }
        }
        throw IOException(RSS_TOO_MANY_REDIRECTS)
    }

    companion object { private const val MAX_BYTES = 2 * 1024 * 1024 }
}

/**
 * Every validated Internet network with whether it is Wi-Fi. Non-default routes are listed too, so requests can prefer
 * validated Wi-Fi and bind to it without cellular fallback.
 */
internal fun validatedNetworks(connectivity: ConnectivityManager): List<Pair<Network, Boolean>> =
    validatedNetworkCapabilities(connectivity).map { (network, caps) ->
        network to caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

/** Every validated Internet network with its capabilities, each read once. */
@Suppress("DEPRECATION")
internal fun validatedNetworkCapabilities(connectivity: ConnectivityManager): List<Pair<Network, NetworkCapabilities>> =
    connectivity.allNetworks.mapNotNull { network -> validatedCapabilities(connectivity, network)?.let { network to it } }

/** Whether [network] is Wi-Fi; null when it is gone or not a validated Internet network. */
internal fun isValidatedWifi(connectivity: ConnectivityManager, network: Network): Boolean? =
    validatedCapabilities(connectivity, network)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)

private fun validatedCapabilities(connectivity: ConnectivityManager, network: Network): NetworkCapabilities? =
    connectivity.getNetworkCapabilities(network)?.takeIf {
        it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) &&
            it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
    }

/** Candidates have already passed Internet validation; Wi-Fi wins regardless of enumeration order. */
internal fun <T> selectRssNetwork(candidates: List<Pair<T, Boolean>>, wifiOnly: Boolean): T? =
    candidates.firstOrNull { it.second }?.first ?: if (wifiOnly) null else candidates.firstOrNull()?.first

internal fun hasLocalNetworkAccess(context: Context): Boolean =
    Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED

/** Android exempts cellular and VPN networks from local-network protection. */
internal fun isLocalNetworkBlock(addresses: List<InetAddress>, excludedTransport: Boolean,
    onLinkPrefixes: List<Pair<InetAddress, Int>> = emptyList()): Boolean =
    !excludedTransport && addresses.any { isLocalNetworkAddress(it, onLinkPrefixes) }

/**
 * Address ranges Android treats as local network; ULA (fc00::/7) is included although the docs do not list it.
 * IPv6 directly connected routes count too, since a LAN host can use the delegated global prefix.
 */
internal fun isLocalNetworkAddress(address: InetAddress, onLinkPrefixes: List<Pair<InetAddress, Int>> = emptyList()): Boolean {
    val bytes = address.address
    return address.isSiteLocalAddress || address.isLinkLocalAddress || address.isMulticastAddress ||
        (bytes.size == 4 && bytes[0] == 100.toByte() && (bytes[1].toInt() and 0xC0) == 64) ||
        (bytes.size == 4 && bytes.all { it == 0xFF.toByte() }) ||
        (bytes.size == 16 && (bytes[0].toInt() and 0xFE) == 0xFC) ||
        (bytes.size == 16 && onLinkPrefixes.any { (prefix, length) -> inPrefix(bytes, prefix.address, length) })
}

private fun inPrefix(address: ByteArray, prefix: ByteArray, length: Int): Boolean {
    if (address.size != prefix.size || length > address.size * 8) return false
    for (bit in 0 until length) {
        val mask = 0x80 ushr (bit % 8)
        if ((address[bit / 8].toInt() and mask) != (prefix[bit / 8].toInt() and mask)) return false
    }
    return true
}
