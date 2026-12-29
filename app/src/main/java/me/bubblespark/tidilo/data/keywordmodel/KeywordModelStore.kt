package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OrtException
import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.util.UUID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.config.AppConfig

internal enum class KeywordModelState {
    NOT_DOWNLOADED, UP_TO_DATE, UPDATE_OFFERED, UPDATE_NEEDED, NOT_LOADABLE;

    /** Tagging can use the model that is on the phone. */
    val isUsable get() = this == UP_TO_DATE || this == UPDATE_OFFERED
}

/** [undecided] is the confidence of a download that failed its check and waits for the user's decision, or null. */
internal data class KeywordModelStatus(val model: KeywordModelState, val undecided: Double?)

/** [number] is null without a model. [unfinishedBytes] belong to the download of the wanted model. */
internal data class KeywordModelFiles(val number: Int?, val bytes: Long, val unfinishedBytes: Long)

/**
 * The models on the phone, one folder each under [root], named by number. A folder with a number is complete; a
 * download is in `download-<number>` while it is unfinished or waits for the user's decision. The app uses only
 * [getInstance], because [state] and [lock] have to be the same for everyone.
 */
internal class KeywordModelStore(
    private val root: File,
    val wanted: KeywordModel,
    private val previous: KeywordModel?,
    /** Loads a downloaded model and gives its confidence from 0 to 1. */
    private val check: (File) -> Double
) {
    private val _status = MutableStateFlow<KeywordModelStatus?>(null)
    private val _state = MutableStateFlow<KeywordModelState?>(null)

    /** [state] and the waiting download as one value, so that nobody sees one without the other. Null until [cleanUp] has read it. */
    val status: StateFlow<KeywordModelStatus?> = _status.asStateFlow()

    /** Null until [cleanUp] has read it. Never waits for [lock]. */
    val state: StateFlow<KeywordModelState?> = _state.asStateFlow()

    /**
     * Whether new pages get keywords: the [switch] is on and a model is on the phone. Also true while tagging is
     * paused until an update. Emits nothing before [state] was read, so nobody takes a start of the app for "off".
     */
    fun taggingOn(switch: Flow<Boolean> = AppConfig.keywordTaggingSwitch): Flow<Boolean> =
        combine(state.filterNotNull(), switch) { state, on -> on && state != KeywordModelState.NOT_DOWNLOADED }.distinctUntilChanged()

    /** The present value of [taggingOn]; false before the state was read, see [ensureState]. */
    fun isTaggingOn(): Boolean = AppConfig.keywordTaggingSwitch.value && state.value.let { it != null && it != KeywordModelState.NOT_DOWNLOADED }

    /** Reads the state from the disk when [cleanUp] has not done it yet. */
    fun ensureState() {
        if (_state.value == null) publish()
    }

    /** A tagging job holds it as long as it uses a model, so that no switch takes the model away. */
    val lock = Mutex()

    /** The folder that this process is loading a model from. */
    @Volatile private var loading: File? = null

    val download = File(root, "$DOWNLOAD_PREFIX${wanted.number}")

    /**
     * Loads the model in [folder] with [open]. Call it while holding [lock].
     *
     * Loading can end the app without an exception. A mark is written before each load and removed after it, so two
     * marks mean that the app ended twice in a row. A model that the runtime rejects gets two marks at once.
     */
    fun <T> load(folder: File, open: (File) -> T): T {
        val marks = File(folder, MARKS_FILE)
        loading = folder
        try {
            marks.appendBytes(ByteArray(1))
            val loaded = try {
                open(File(folder, MODEL_FILE))
            } catch (error: Exception) {
                // Any other exception, such as a cancellation, says nothing about the model.
                if (error is OrtException) marks.writeBytes(ByteArray(MAX_MARKS)) else marks.delete()
                throw error
            }
            marks.delete()
            return loaded
        } finally {
            loading = null
            publish()
        }
    }

    /**
     * Loads the model that the app uses. Null when there is none, or when it cannot be loaded any more. Call it while
     * holding [lock], and keep that until the model is closed.
     */
    fun <T : Any> loadCurrent(open: (KeywordModel, File) -> T): T? {
        val model = current(numbers()) ?: return null
        val folder = File(root, model.number.toString())
        return if (canBeLoaded(folder)) load(folder) { open(model, it) } else null
    }

    /**
     * Lets the model in [download], whose files are right, read its check. From [MIN_CONFIDENCE] it replaces every other
     * model; below that it stays where it is, and [status] tells that the user has to decide. False when the runtime
     * rejects the model. Any other failure is thrown and leaves [download] as it is.
     */
    suspend fun install(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!canBeLoaded(download)) return@withLock false
            val confidence = try {
                load(download, check)
            } catch (error: OrtException) {
                val _ = runCatching { Log.w("KeywordModel", "The downloaded model cannot be loaded", error) }
                return@withLock false
            }
            if (confidence >= MIN_CONFIDENCE) {
                if (!useDownload()) throw IOException("Could not move the keyword model")
            } else {
                // Fails when the user has deleted the download in the meantime. Nothing may bring its folder back.
                File(download, CONFIDENCE_FILE).writeText(confidence.toString())
                publish()
            }
            true
        }
    }

    /** The user's yes to a model that failed its check. Does nothing when no download waits any more. */
    suspend fun useUndecided() = withContext(Dispatchers.IO) {
        lock.withLock { if (undecided() != null) useDownload() }
    }

    /** False when the folder could not be moved; it then waits as before. Call it while holding [lock]. */
    private fun useDownload(): Boolean {
        val folder = File(root, wanted.number.toString())
        // Only there when it could not be loaded any more.
        delete(folder)
        val moved = download.renameTo(folder)
        publish()
        if (moved) deleteAllBut(folder)
        return moved
    }

    /** A file that cannot be read as a confidence counts as none, so the next [install] checks the model again. */
    private fun undecided(): Double? =
        runCatching { File(download, CONFIDENCE_FILE).readText().toDouble() }.getOrNull()?.takeIf { it in 0.0..1.0 }

    /** Reads the state, then deletes what an update or an end of the app left behind. */
    suspend fun cleanUp() = withContext(Dispatchers.IO) {
        publish()
        // Without the lock: tagging never reads an unfinished download.
        root.listFiles { file -> file.name.startsWith(DOWNLOAD_PREFIX) && file != download }?.forEach { it.deleteRecursively() }
        if (read() == KeywordModelState.UP_TO_DATE) lock.withLock {
            if (read() == KeywordModelState.UP_TO_DATE) deleteAllBut(File(root, wanted.number.toString()))
        }
    }

    /** What is on the phone now, about the same model as [state]. Reads the disk. */
    fun files(): KeywordModelFiles {
        val number = numberInUse(numbers())
        return KeywordModelFiles(number, if (number == null) 0 else bytes(File(root, number.toString())), bytes(download))
    }

    private fun bytes(folder: File) = File(folder, MODEL_FILE).length() + File(folder, VOCAB_FILE).length()

    /** Deletes every model and every unfinished download, once no tagging job uses one. */
    suspend fun delete() = withContext(Dispatchers.IO) {
        lock.withLock {
            root.listFiles()?.forEach(::delete)
            publish()
        }
    }

    /**
     * Does not wait for [lock], because tagging never reads an unfinished download. A stopped job can still be in
     * [install]: it then finds either the complete download or none.
     */
    suspend fun deleteUnfinished() = withContext(Dispatchers.IO) {
        delete(download)
        publish()
    }

    private fun deleteAllBut(folder: File) {
        root.listFiles { file -> file != folder }?.forEach(::delete)
    }

    /**
     * Takes the number away first, so that a model is never half deleted under a name that means complete. The new name
     * is used only once, because [deleteUnfinished] can run at the same time as another deletion.
     */
    private fun delete(folder: File) {
        val old = File(root, "${DOWNLOAD_PREFIX}old-${UUID.randomUUID()}")
        folder.renameTo(old)
        old.deleteRecursively()
    }

    /** Reading and publishing are one step, so that an older reading never replaces a newer one. */
    private fun publish() = synchronized(this) {
        val status = KeywordModelStatus(read(), undecided())
        _status.value = status
        _state.value = status.model
    }

    private fun numbers() = root.list().orEmpty().mapNotNull(String::toIntOrNull)

    private fun current(numbers: List<Int>) = listOfNotNull(wanted, previous).firstOrNull { it.number in numbers }

    private fun read(): KeywordModelState {
        val number = numberInUse(numbers()) ?: return KeywordModelState.NOT_DOWNLOADED
        return when {
            number != wanted.number && number != previous?.number -> KeywordModelState.UPDATE_NEEDED
            !canBeLoaded(File(root, number.toString())) -> KeywordModelState.NOT_LOADABLE
            number == wanted.number -> KeywordModelState.UP_TO_DATE
            else -> KeywordModelState.UPDATE_OFFERED
        }
    }

    /** One that this version can use, if there is one. */
    private fun numberInUse(numbers: List<Int>): Int? = current(numbers)?.number ?: numbers.maxOrNull()

    private fun canBeLoaded(folder: File) = folder == loading || File(folder, MARKS_FILE).length() < MAX_MARKS

    companion object {
        const val MODEL_FILE = "model.onnx"
        const val VOCAB_FILE = "vocab.txt"
        private const val MARKS_FILE = "loading"
        private const val CONFIDENCE_FILE = "confidence"
        private const val MIN_CONFIDENCE = 0.9
        private const val DOWNLOAD_PREFIX = "download-"
        private const val MAX_MARKS = 2

        @Volatile private var instance: KeywordModelStore? = null

        fun getInstance(context: Context): KeywordModelStore = instance ?: synchronized(this) {
            instance ?: create(context).also { instance = it }
        }

        // Not cacheDir: clearing the cache must not remove the model.
        internal fun create(context: Context) = KeywordModelStore(File(context.noBackupFilesDir, "keyword-models"),
            WANTED_KEYWORD_MODEL, PREVIOUS_KEYWORD_MODEL) { checkKeywordModel(WANTED_KEYWORD_MODEL, it) }
    }
}
