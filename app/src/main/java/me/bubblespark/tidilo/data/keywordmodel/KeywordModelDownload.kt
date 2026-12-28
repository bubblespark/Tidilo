package me.bubblespark.tidilo.data.keywordmodel

import android.annotation.SuppressLint
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.OutputStream
import java.net.HttpURLConnection
import java.net.URL
import java.security.DigestInputStream
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Why a download ended for good. The user has to start it again. */
internal enum class KeywordModelFailure { NO_SPACE, BROKEN_FILE, NOT_LOADABLE }

/** The one job that downloads the wanted model, whatever is on the phone. */
internal object KeywordModelDownload {
    const val NAME = "keyword-model-download"
    /** Progress of the running job: bytes on the phone, of both files together. */
    const val BYTES = "bytes"
    /** Output of a failed job: the name of a [KeywordModelFailure]. */
    const val FAILURE = "failure"
    internal const val ALLOW_METERED = "allowMetered"

    /**
     * Starts the download or goes on with an unfinished one. [allowMetered] is the user's yes to the size on a metered
     * network. It counts for this request only, also when the request is resumed.
     */
    fun start(context: Context, allowMetered: Boolean) {
        if (!isKeywordModelRuntimeAvailable()) return
        val _ = WorkManager.getInstance(context).enqueueUniqueWork(NAME, ExistingWorkPolicy.REPLACE, request(allowMetered))
    }

    /** Keeps what is already on the phone for the next [start]. */
    fun stop(context: Context) {
        val _ = WorkManager.getInstance(context).cancelUniqueWork(NAME)
    }

    internal fun request(allowMetered: Boolean): OneTimeWorkRequest = OneTimeWorkRequestBuilder<KeywordModelDownloadWorker>()
        .setConstraints(Constraints.Builder()
            .setRequiredNetworkType(if (allowMetered) NetworkType.CONNECTED else NetworkType.UNMETERED).build())
        .setBackoffCriteria(BackoffPolicy.LINEAR, WorkRequest.MIN_BACKOFF_MILLIS, TimeUnit.MILLISECONDS)
        .setInputData(workDataOf(ALLOW_METERED to allowMetered))
        .build()
}

internal class KeywordModelDownloadWorker @JvmOverloads constructor(
    context: Context,
    parameters: WorkerParameters,
    private val releases: String = KEYWORD_MODEL_RELEASES,
    // Not opened here: WorkManager creates the worker on the main thread.
    private val store: () -> KeywordModelStore = { KeywordModelStore.getInstance(context) }
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result = oneAtATime.withLock {
        val allowMetered = inputData.getBoolean(KeywordModelDownload.ALLOW_METERED, false)
        try {
            val failure = downloadKeywordModel(withContext(Dispatchers.IO) { store() }, releases, { connect(it, allowMetered) }) {
                setProgress(workDataOf(KeywordModelDownload.BYTES to it))
            }
            if (failure == null) Result.success() else Result.failure(workDataOf(KeywordModelDownload.FAILURE to failure.name))
        } catch (error: IOException) {
            Log.w("KeywordModel", "The download will be resumed", error)
            Result.retry()
        }
    }

    /** Bound to the network that was checked, so the connection cannot move from Wi-Fi to mobile data. */
    private fun connect(url: URL, allowMetered: Boolean): HttpURLConnection {
        val connectivity = applicationContext.getSystemService(ConnectivityManager::class.java)
        val network = connectivity.activeNetwork ?: throw IOException("No network")
        // The capability that NetworkType.UNMETERED asks for, so the job never starts on a network that is refused here.
        val unmetered = connectivity.getNetworkCapabilities(network)
            ?.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) == true
        if (!mayDownload(unmetered, allowMetered)) throw IOException("Waiting for an unmetered network")
        return network.openConnection(url) as HttpURLConnection
    }

    private companion object {
        /** A stopped run can still wait for data when the next one starts, and both write to the same file. */
        val oneAtATime = Mutex()
    }
}

internal fun mayDownload(unmetered: Boolean, allowMetered: Boolean) = unmetered || allowMetered

private const val KEYWORD_MODEL_RELEASES = "https://github.com/bubblespark/Tidilo/releases/download"
private const val TIMEOUT_MILLIS = 30_000

/**
 * Downloads what is missing of the wanted model, checks it, and switches to it. Null when that model is in use.
 * An [IOException] means that a later call can go on from here.
 */
internal suspend fun downloadKeywordModel(
    store: KeywordModelStore,
    releases: String,
    connect: (URL) -> HttpURLConnection,
    // Leaves out the caches that Android could clear: an optional download does not cost other apps theirs.
    @SuppressLint("UsableSpace") freeBytes: () -> Long = { store.download.usableSpace },
    onProgress: suspend (Long) -> Unit
): KeywordModelFailure? = withContext(Dispatchers.IO) {
    store.cleanUp()
    // Android can end the app between the switch and the end of the job, and then starts the job again.
    if (store.state.value == KeywordModelState.UP_TO_DATE) return@withContext null

    val model = store.wanted
    val address = "$releases/keyword-model-v${model.number}/tidilo-keyword-model-v${model.number}"
    val files = listOf(
        Triple("$address-vocab.txt", File(store.download, KeywordModelStore.VOCAB_FILE), model.vocab),
        Triple("$address.onnx", File(store.download, KeywordModelStore.MODEL_FILE), model.model)
    )
    store.download.mkdirs()
    if (freeBytes() < files.sumOf { (_, file, expected) -> expected.bytes - file.length() }) return@withContext KeywordModelFailure.NO_SPACE

    for ((url, file, expected) in files) {
        val others = files.sumOf { (_, other) -> if (other == file) 0 else other.length() }
        if (file.length() < expected.bytes) transfer(URL(url), file, expected.bytes, connect) { onProgress(others + it) }
    }
    for ((_, file, expected) in files) if (sha256(file) != expected.sha256) {
        file.delete()
        return@withContext KeywordModelFailure.BROKEN_FILE
    }
    if (store.install()) return@withContext null
    store.download.deleteRecursively()
    KeywordModelFailure.NOT_LOADABLE
}

/** Goes on at the end of [file]. Always asks the address of the release, because the one it leads to expires. */
private suspend fun transfer(url: URL, file: File, size: Long, connect: (URL) -> HttpURLConnection, onProgress: suspend (Long) -> Unit) {
    val connection = connect(url)
    try {
        connection.connectTimeout = TIMEOUT_MILLIS
        connection.readTimeout = TIMEOUT_MILLIS
        // Android's own value names the model of the phone.
        connection.setRequestProperty("User-Agent", "Tidilo")
        connection.setRequestProperty("Accept-Encoding", "identity")
        connection.setRequestProperty("Range", "bytes=${file.length()}-")
        val status = connection.responseCode
        if (status != HttpURLConnection.HTTP_PARTIAL && status != HttpURLConnection.HTTP_OK) throw IOException("HTTP $status")
        val resumed = status == HttpURLConnection.HTTP_PARTIAL
        var done = if (resumed) file.length() else 0
        if (connection.contentLengthLong != size - done) throw IOException("Unexpected length ${connection.contentLengthLong}")
        FileOutputStream(file, resumed).use { output ->
            connection.inputStream.use { input ->
                val buffer = ByteArray(64 * 1024)
                var reported = done
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    output.write(buffer, 0, read)
                    done += read
                    if (done - reported >= size / 100 || done == size) {
                        onProgress(done)
                        reported = done
                    }
                }
            }
            output.fd.sync()
        }
        if (done != size) throw IOException("The connection ended early")
    } finally {
        connection.disconnect()
    }
}

private fun sha256(file: File): String {
    val digest = MessageDigest.getInstance("SHA-256")
    DigestInputStream(file.inputStream(), digest).use { val _ = it.copyTo(OutputStream.nullOutputStream()) }
    return digest.digest().joinToString("") { "%02x".format(it) }
}
