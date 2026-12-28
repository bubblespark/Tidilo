package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OrtException
import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal enum class KeywordModelState { NOT_DOWNLOADED, UP_TO_DATE, UPDATE_OFFERED, UPDATE_NEEDED, NOT_LOADABLE }

/**
 * The models on the phone, one folder each under [root], named by number. A folder with a number is complete; an
 * unfinished download is in `download-<number>`. The app uses only [getInstance], because [state] and [lock] have to
 * be the same for everyone.
 */
internal class KeywordModelStore(
    private val root: File,
    val wanted: KeywordModel,
    private val previous: KeywordModel?,
    private val open: (File) -> AutoCloseable
) {
    private val _state = MutableStateFlow<KeywordModelState?>(null)

    /** Null until [cleanUp] has read it. Never waits for [lock]. */
    val state: StateFlow<KeywordModelState?> = _state.asStateFlow()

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
     * Replaces every other model with the checked files in [download]. False when the runtime rejects the model. Any
     * other failure is thrown and leaves [download] as it is.
     */
    suspend fun install(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            if (!canBeLoaded(download)) return@withLock false
            try {
                load(download, open).close()
            } catch (error: OrtException) {
                val _ = runCatching { Log.w("KeywordModel", "The downloaded model cannot be loaded", error) }
                return@withLock false
            }
            val folder = File(root, wanted.number.toString())
            // Only there when it could not be loaded any more.
            delete(folder)
            if (!download.renameTo(folder)) throw IOException("Could not move the keyword model")
            publish()
            deleteAllBut(folder)
            true
        }
    }

    /** Reads the state, then deletes what an update or an end of the app left behind. */
    suspend fun cleanUp() = withContext(Dispatchers.IO) {
        publish()
        // Without the lock: tagging never reads an unfinished download.
        root.listFiles { file -> file.name.startsWith(DOWNLOAD_PREFIX) && file != download }?.forEach { it.deleteRecursively() }
        if (read() == KeywordModelState.UP_TO_DATE) lock.withLock {
            if (read() == KeywordModelState.UP_TO_DATE) deleteAllBut(File(root, wanted.number.toString()))
        }
    }

    private fun deleteAllBut(folder: File) {
        root.listFiles { file -> file != folder }?.forEach(::delete)
    }

    /** Takes the number away first, so that a model is never half deleted under a name that means complete. */
    private fun delete(folder: File) {
        val old = File(root, "${DOWNLOAD_PREFIX}old")
        old.deleteRecursively()
        folder.renameTo(old)
        old.deleteRecursively()
    }

    /** Reading and publishing are one step, so that an older reading never replaces a newer one. */
    private fun publish() = synchronized(this) { _state.value = read() }

    private fun numbers() = root.list().orEmpty().mapNotNull(String::toIntOrNull)

    private fun current(numbers: List<Int>) = listOfNotNull(wanted, previous).firstOrNull { it.number in numbers }

    private fun read(): KeywordModelState {
        val numbers = numbers()
        val known = current(numbers)
        return when {
            known == null -> if (numbers.isEmpty()) KeywordModelState.NOT_DOWNLOADED else KeywordModelState.UPDATE_NEEDED
            !canBeLoaded(File(root, known.number.toString())) -> KeywordModelState.NOT_LOADABLE
            known === wanted -> KeywordModelState.UP_TO_DATE
            else -> KeywordModelState.UPDATE_OFFERED
        }
    }

    private fun canBeLoaded(folder: File) = folder == loading || File(folder, MARKS_FILE).length() < MAX_MARKS

    companion object {
        const val MODEL_FILE = "model.onnx"
        const val VOCAB_FILE = "vocab.txt"
        private const val MARKS_FILE = "loading"
        private const val DOWNLOAD_PREFIX = "download-"
        private const val MAX_MARKS = 2

        @Volatile private var instance: KeywordModelStore? = null

        fun getInstance(context: Context): KeywordModelStore = instance ?: synchronized(this) {
            instance ?: create(context).also { instance = it }
        }

        // Not cacheDir: clearing the cache must not remove the model.
        internal fun create(context: Context) = KeywordModelStore(File(context.noBackupFilesDir, "keyword-models"),
            WANTED_KEYWORD_MODEL, PREVIOUS_KEYWORD_MODEL) { openKeywordModelRuntime().createSession(it.path) }
    }
}
