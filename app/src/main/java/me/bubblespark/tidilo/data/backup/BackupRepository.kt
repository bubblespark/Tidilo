package me.bubblespark.tidilo.data.backup

import android.content.Context
import java.io.File
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.BuildConfig
import me.bubblespark.tidilo.data.BookmarkRepository
import me.bubblespark.tidilo.data.DomainPolicyStore
import me.bubblespark.tidilo.data.db.AppDatabase

/** [COLLECTING] reads the library into a private temporary file; [SAVING] copies that file to the destination. */
enum class BackupPhase { COLLECTING, SAVING }

enum class BackupFailure { NO_SPACE, WRITE }

sealed interface BackupState {
    data object Idle : BackupState
    data class Running(val phase: BackupPhase, val done: Int = 0, val total: Int? = null) : BackupState
    data class Finished(val counts: BackupCounts) : BackupState
    data class Failed(val reason: BackupFailure) : BackupState

    /** The process ended before the result of the run writing [fileName] was shown. It may have finished. */
    data class Interrupted(val fileName: String) : BackupState

    /** Nothing may navigate away from the screen that shows this state. */
    val holdsScreen: Boolean get() = this is Running || this is Finished || this is Failed
}

/** Stored while a run works and until its result was shown. [kind] tells backup and restore apart. */
internal data class BackupMarker(val kind: String, val fileName: String) {
    companion object {
        const val BACKUP = "BACKUP"
    }
}

internal interface BackupMarkerStore {
    fun read(): BackupMarker?
    fun write(marker: BackupMarker)
    fun clear()
}

/** Blocking calls into a storage app. Any of them may throw or never return. */
internal interface BackupDestination {
    fun displayName(target: String): String?

    /** False when the size is unknown. */
    fun isEmpty(target: String): Boolean

    /** Empties the file. */
    fun open(target: String): OutputStream
    fun delete(target: String)
}

/**
 * Owns the one library transfer that may run in the process. Runs outlive the screen, which shows [state].
 * A run may change the state, the marker, and its temporary file only while it is [current], so a cancelled run
 * that a storage app still blocks can return at any time without touching the next one.
 */
class BackupRepository internal constructor(
    private val snapshot: BackupSnapshot,
    private val destination: BackupDestination,
    private val markers: BackupMarkerStore,
    private val tempDir: File,
    private val isNoSpace: (Throwable) -> Boolean,
    private val scope: CoroutineScope
) {
    /** [earlier]: unfinished runs on the same target, whose cleanup could delete this run's file. */
    private class Run(val target: String, val earlier: List<Job>) {
        lateinit var job: Job
        var temp: File? = null
    }

    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    private val lock = Any()
    private var current: Run? = null

    /** The current run and cancelled ones that have not returned yet. */
    private val unfinished = mutableSetOf<Run>()

    private val startup = scope.launch {
        tempDir.listFiles()?.forEach { it.delete() }
        val marker = markers.read() ?: return@launch
        synchronized(lock) {
            if (_state.value == BackupState.Idle) _state.value = BackupState.Interrupted(marker.fileName)
        }
    }

    /** Starts a backup to [target]. Returns false, changing nothing, unless the state is [BackupState.Idle]. */
    fun start(target: String, includePrivate: Boolean): Boolean =
        launchRun(target) { run -> backUp(run, includePrivate) }

    /** Returns control at once, even while a storage app blocks the run. Does nothing once the run has ended. */
    fun cancel() {
        synchronized(lock) {
            val run = current ?: return
            end(BackupState.Idle)
            markers.clear()
            run.temp?.delete()
            run.job.cancel()
        }
    }

    /** The user has seen the result or the message about an interrupted run. */
    fun onResultShown() {
        synchronized(lock) { if (current == null) markers.clear() }
    }

    fun close() {
        synchronized(lock) { if (current == null) _state.value = BackupState.Idle }
    }

    /** Every step sequence begins with [awaitTurn], inside its own cleanup, so a cancelled wait leaves nothing behind. */
    @OptIn(DelicateCoroutinesApi::class)
    private fun launchRun(target: String, steps: suspend (Run) -> Unit): Boolean = synchronized(lock) {
        if (_state.value != BackupState.Idle) return false
        val run = Run(target, unfinished.filter { it.target == target }.map { it.job })
        current = run
        unfinished += run
        _state.value = BackupState.Running(BackupPhase.COLLECTING)
        // ATOMIC: a run cancelled before it was dispatched still cleans up.
        run.job = scope.launch(start = CoroutineStart.ATOMIC) { steps(run) }
        run.job.invokeOnCompletion { synchronized(lock) { unfinished -= run } }
        true
    }

    private suspend fun awaitTurn(run: Run) {
        startup.join()
        run.earlier.joinAll()
    }

    private suspend fun backUp(run: Run, includePrivate: Boolean) {
        var opened = false
        var saved = false
        try {
            awaitTurn(run)
            val name = fileName(run.target)
            val temp = ifCurrent(run) {
                markers.write(BackupMarker(BackupMarker.BACKUP, name))
                tempDir.mkdirs()
                File.createTempFile("backup", ".json", tempDir).also { run.temp = it }
            }
            val counts = temp.outputStream().use { out ->
                snapshot.write(out, includePrivate) { done, total ->
                    ifCurrent(run) { _state.value = BackupState.Running(BackupPhase.COLLECTING, done, total) }
                }
            }
            ifCurrent(run) { _state.value = BackupState.Running(BackupPhase.SAVING, counts.bookmarks, counts.bookmarks) }
            destination.open(run.target).use { out ->
                opened = true
                copy(temp, out)
            }
            ifCurrent(run) { end(BackupState.Finished(counts)) }
            saved = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = if (!opened && isNoSpace(e)) BackupFailure.NO_SPACE else BackupFailure.WRITE
            // Before the cleanup below, which a storage app can block.
            synchronized(lock) { if (current === run) end(BackupState.Failed(reason)) }
        } finally {
            run.temp?.delete()
            if (!saved) deleteUnfinished(run.target, opened)
        }
    }

    private suspend fun copy(from: File, to: OutputStream) = from.inputStream().use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            currentCoroutineContext().ensureActive()
            val read = input.read(buffer)
            if (read < 0) break
            to.write(buffer, 0, read)
        }
    }

    /** The picker can return an existing file: one this run never opened is deleted only when it is known to be empty. */
    private fun deleteUnfinished(target: String, opened: Boolean) {
        try {
            if (opened || destination.isEmpty(target)) destination.delete(target)
        } catch (_: Exception) {
            // Best effort: the storage app may refuse.
        }
    }

    private fun fileName(target: String): String = try {
        destination.displayName(target)
    } catch (_: Exception) {
        null
    } ?: target.substringAfterLast('/')

    private inline fun <T> ifCurrent(run: Run, block: () -> T): T = synchronized(lock) {
        if (current !== run) throw CancellationException("Cancelled")
        block()
    }

    private fun end(state: BackupState) {
        current = null
        _state.value = state
    }

    companion object {
        @Volatile private var INSTANCE: BackupRepository? = null

        fun getInstance(context: Context): BackupRepository = INSTANCE ?: synchronized(this) {
            INSTANCE ?: create(context.applicationContext).also { INSTANCE = it }
        }

        private fun create(context: Context) = BackupRepository(
            snapshot = { out, includePrivate, onProgress ->
                awaitMigratedLibrary(context)
                BackupSnapshotWriter(AppDatabase.getInstance(context), BuildConfig.VERSION_NAME)
                    .write(out, includePrivate, onProgress)
            },
            destination = ContentResolverBackupDestination(context.contentResolver),
            markers = PreferencesBackupMarkerStore(context),
            // Not cacheDir: the system or Storage > Clear cache could delete the file during a run.
            tempDir = File(context.noBackupFilesDir, "backup"),
            isNoSpace = ::isNoSpaceError,
            scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        )

        /** Startup moves data of old versions into Room; a backup before that would miss it. */
        private suspend fun awaitMigratedLibrary(context: Context) {
            DomainPolicyStore.getInstance(context).awaitReady()
            val bookmarks = BookmarkRepository.getInstance(context)
            combine(bookmarks.isInitialized, bookmarks.initializationFailure) { ready, failure ->
                if (failure != null) throw failure
                ready
            }.first { it }
        }
    }
}
