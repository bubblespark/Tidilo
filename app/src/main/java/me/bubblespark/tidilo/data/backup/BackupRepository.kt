package me.bubblespark.tidilo.data.backup

import android.content.Context
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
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
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.RssScheduler

/**
 * Backup: [COLLECTING] reads the library into a private temporary file; [SAVING] copies that file to the destination.
 * Restore: [READING] copies the chosen file to a temporary one and checks it; [RESTORING] writes the library.
 */
enum class BackupPhase { COLLECTING, SAVING, READING, RESTORING }

enum class BackupFailure { NO_SPACE, WRITE }

/** [UNREADABLE]: the storage app did not deliver the file. [DAMAGED]: it did, but this is no usable backup. */
enum class RestoreFailure { NO_SPACE, UNREADABLE, DAMAGED, NEWER, WRITE }

/** Which kind of run [BackupRepository.cancel] actually stopped. */
enum class CancelledRun { BACKUP, RESTORE }

sealed interface BackupState {
    data object Idle : BackupState
    data class Running(val phase: BackupPhase, val done: Int = 0, val total: Int? = null) : BackupState
    data class Finished(val counts: BackupCounts, val fileName: String) : BackupState
    data class Failed(val reason: BackupFailure) : BackupState

    /** The file is checked. Nothing is written before [BackupRepository.confirmRestore]. */
    data class Confirming(val fileName: String, val preview: RestorePreview) : BackupState
    data class Restored(val result: RestoreResult) : BackupState
    data class RestoreFailed(val reason: RestoreFailure) : BackupState

    /** The process ended before the result of the run on [fileName] was shown. It may have finished. */
    data class Interrupted(val fileName: String, val restore: Boolean = false) : BackupState

    /** Nothing may navigate away from the screen that shows this state. */
    val holdsScreen: Boolean get() = this != Idle && this !is Interrupted
}

/** Stored while a run works and until its result was shown. [kind] tells backup and restore apart. */
internal data class BackupMarker(val kind: String, val fileName: String) {
    companion object {
        const val BACKUP = "BACKUP"
        const val RESTORE = "RESTORE"
    }
}

internal interface BackupMarkerStore {
    fun read(): BackupMarker?

    /** Throws when the marker was not saved. */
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

    /** The file a restore reads. */
    fun read(target: String): InputStream
    fun delete(target: String)
}

/**
 * Owns the one library transfer that may run in the process. Runs outlive the screen, which shows [state].
 * A run may change the state, the marker, and its temporary file only while it is [current], so a cancelled run
 * that a storage app still blocks can return at any time without touching the next one.
 */
class BackupRepository internal constructor(
    private val snapshot: BackupSnapshot,
    private val library: LibraryRestore,
    private val destination: BackupDestination,
    private val markers: BackupMarkerStore,
    private val tempDir: File,
    private val isNoSpace: (Throwable) -> Boolean,
    private val scope: CoroutineScope
) {
    /** [earlier]: unfinished runs on the same target. They hand the cleanup of the file over to this run. */
    private class Run(val target: String, val earlier: List<Run>, val restore: Boolean) {
        lateinit var job: Job
        var temp: File? = null
        var ownsMarker = false

        /** This run, or an earlier one that handed over, opened the file, so it holds no older backup. */
        var emptiedTarget = false
        var cleanedUp = false

        /** Completed when the user confirms a restore. */
        val choice = CompletableDeferred<RestoreOptions>()

        /** The transaction of a restore is about to end, so Cancel can no longer undo it. */
        var committing = false
    }

    private val _state = MutableStateFlow<BackupState>(BackupState.Idle)
    val state: StateFlow<BackupState> = _state.asStateFlow()

    /** Guards the fields below. Held only briefly, since the UI thread takes it. */
    private val lock = Any()
    private var current: Run? = null

    /** A marker from an ended process that the user has not been told about. */
    private var leftover: BackupMarker? = null

    /** Held while a marker is written, so that a cancelled run cannot replace the marker of a later one. */
    private val markerLock = Any()

    /** The current run and cancelled ones that have not returned yet. */
    private val unfinished = mutableSetOf<Run>()

    private val startup = scope.launch {
        tempDir.listFiles()?.forEach { it.delete() }
        val marker = markers.read()
        synchronized(lock) {
            leftover = marker
            if (current == null) showLeftover()
        }
    }

    /** Starts a backup to [target]. Returns false, changing nothing, unless the state is [BackupState.Idle]. */
    fun start(target: String, includePrivate: Boolean): Boolean =
        launchRun(target, BackupPhase.COLLECTING) { run -> backUp(run, includePrivate) }

    /**
     * Reads and checks the backup at [source], then waits in [BackupState.Confirming]. Returns false, changing nothing,
     * unless the state is [BackupState.Idle].
     */
    fun startRestore(source: String): Boolean = launchRun(source, BackupPhase.READING, restore = true, steps = ::restore)

    /** Writes the confirmed backup into the library. Does nothing unless the state is [BackupState.Confirming]. */
    fun confirmRestore(options: RestoreOptions) {
        val run = synchronized(lock) {
            val preview = (_state.value as? BackupState.Confirming)?.preview ?: return
            _state.value = BackupState.Running(BackupPhase.RESTORING, 0, preview.bookmarks)
            current ?: return
        }
        run.choice.complete(options)
    }

    /**
     * Returns control at once, even while a storage app blocks the run. Returns which kind of run was cancelled, or
     * null when the run had already ended, its restore is being committed, or an interrupted run was already reported.
     */
    fun cancel(): CancelledRun? = synchronized(lock) {
        val run = current ?: return null
        if (run.committing) return null
        end(BackupState.Idle)
        val interrupted = showLeftover()
        if (run.ownsMarker) markers.clear()
        run.temp?.let { temp -> scope.launch { temp.delete() } }
        run.job.cancel()
        if (interrupted) null else if (run.restore) CancelledRun.RESTORE else CancelledRun.BACKUP
    }

    /** Deletes the file the user chose for a run that [start] refused, if it is new and no run uses it. */
    fun discard(target: String) {
        scope.launch {
            if (synchronized(lock) { unfinished.none { it.target == target } }) deleteUnfinished(target, opened = false)
        }
    }

    /** The user has seen the result or the message about an interrupted run. */
    fun onResultShown() {
        synchronized(lock) { if (current == null) markers.clear() }
    }

    fun close() {
        synchronized(lock) { if (current == null) _state.value = BackupState.Idle }
    }

    /**
     * Every step sequence begins with [awaitTurn], inside its own cleanup, so a cancelled wait leaves nothing behind.
     * A [restore] run only reads the file and never takes over deleting it from an earlier run.
     */
    @OptIn(DelicateCoroutinesApi::class)
    private fun launchRun(
        target: String, phase: BackupPhase, restore: Boolean = false, steps: suspend (Run) -> Unit
    ): Boolean = synchronized(lock) {
        if (_state.value != BackupState.Idle) return false
        val run = Run(target, unfinished.filter { it.target == target }, restore)
        run.cleanedUp = restore
        current = run
        unfinished += run
        _state.value = BackupState.Running(phase)
        // ATOMIC: a run cancelled before it was dispatched still cleans up.
        run.job = scope.launch(start = CoroutineStart.ATOMIC) { steps(run) }
        run.job.invokeOnCompletion { synchronized(lock) { unfinished -= run } }
        true
    }

    private suspend fun awaitTurn(run: Run) {
        startup.join()
        ifCurrent(run) {
            // Starting now would replace the marker before the user was told about the earlier file.
            if (showLeftover()) throw CancellationException("An interrupted run is reported first")
        }
        run.earlier.map { it.job }.joinAll()
    }

    private fun showLeftover(): Boolean {
        val marker = leftover ?: return false
        leftover = null
        end(BackupState.Interrupted(marker.fileName, restore = marker.kind == BackupMarker.RESTORE))
        return true
    }

    private fun writeMarker(run: Run, marker: BackupMarker) = synchronized(markerLock) {
        ifCurrent(run) { run.ownsMarker = true }
        markers.write(marker)
        synchronized(lock) {
            if (current !== run) {
                markers.clear()
                throw CancellationException("Cancelled")
            }
        }
    }

    private fun createTemp(run: Run): File {
        tempDir.mkdirs()
        val temp = File.createTempFile("backup", ".json", tempDir)
        val taken = synchronized(lock) { (current === run).also { if (it) run.temp = temp } }
        if (!taken) {
            temp.delete()
            throw CancellationException("Cancelled")
        }
        return temp
    }

    private suspend fun backUp(run: Run, includePrivate: Boolean) {
        var opened = false
        var saved = false
        try {
            awaitTurn(run)
            val name = fileName(run.target)
            writeMarker(run, BackupMarker(BackupMarker.BACKUP, name))
            val temp = createTemp(run)
            val counts = temp.outputStream().use { out ->
                snapshot.write(out, includePrivate) { done, total ->
                    ifCurrent(run) { _state.value = BackupState.Running(BackupPhase.COLLECTING, done, total) }
                }
            }
            ifCurrent(run) { _state.value = BackupState.Running(BackupPhase.SAVING, counts.bookmarks, counts.bookmarks) }
            destination.open(run.target).use { out ->
                opened = true
                synchronized(lock) { run.emptiedTarget = true }
                temp.inputStream().use { copy(it, out) }
            }
            ifCurrent(run) { end(BackupState.Finished(counts, name)) }
            saved = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = if (!opened && isNoSpace(e)) BackupFailure.NO_SPACE else BackupFailure.WRITE
            // Before the cleanup below, which a storage app can block.
            synchronized(lock) { if (current === run) end(BackupState.Failed(reason)) }
        } finally {
            run.temp?.delete()
            if (!saved) cleanUpTarget(run)
        }
    }

    private suspend fun restore(run: Run) {
        var failure = RestoreFailure.WRITE
        try {
            awaitTurn(run)
            val name = fileName(run.target)
            val marker = BackupMarker(BackupMarker.RESTORE, name)
            writeMarker(run, marker)
            val temp = createTemp(run)
            failure = RestoreFailure.UNREADABLE
            destination.read(run.target).use { input ->
                // Opening the output would bring back the file that Cancel deleted while the storage app blocked.
                currentCoroutineContext().ensureActive()
                temp.outputStream().use { copy(input, it) }
            }
            failure = RestoreFailure.WRITE
            val backup = library.inspect(temp)
            ifCurrent(run) {
                // Nothing can be lost while the user decides.
                run.ownsMarker = false
                markers.clear()
                _state.value = BackupState.Confirming(name, backup.preview)
            }
            val options = run.choice.await()
            writeMarker(run, marker)
            val result = library.restore(temp, backup, options,
                onProgress = { done, total -> ifCurrent(run) { _state.value = BackupState.Running(BackupPhase.RESTORING, done, total) } },
                onCommit = { ifCurrent(run) { run.committing = true } })
            ifCurrent(run) { end(BackupState.Restored(result)) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val reason = when {
                e is BackupFormatException -> e.reason
                isNoSpace(e) -> RestoreFailure.NO_SPACE
                else -> failure
            }
            synchronized(lock) { if (current === run) end(BackupState.RestoreFailed(reason)) }
            return
        } finally {
            run.temp?.delete()
        }
        library.refresh()
    }

    /** A later run on the same file takes over: deleting the file now would leave that run nothing to write to. */
    private fun cleanUpTarget(run: Run) {
        val emptied = synchronized(lock) {
            run.cleanedUp = true
            val heir = unfinished.firstOrNull { !it.cleanedUp && run in it.earlier }
            if (heir != null) {
                heir.emptiedTarget = heir.emptiedTarget || run.emptiedTarget
                return
            }
            run.emptiedTarget
        }
        deleteUnfinished(run.target, emptied)
    }

    private suspend fun copy(input: InputStream, to: OutputStream) {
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

        private fun create(context: Context): BackupRepository {
            val database = AppDatabase.getInstance(context)
            val discover = DiscoverRepository.getInstance(context)
            return BackupRepository(
                snapshot = { out, includePrivate, onProgress ->
                    awaitMigratedLibrary(context)
                    BackupSnapshotWriter(database, BuildConfig.VERSION_NAME).write(out, includePrivate, onProgress)
                },
                library = BackupRestorer(
                    database = database,
                    awaitLibrary = { awaitMigratedLibrary(context) },
                    snapshotLock = { block -> discover.withSnapshotLock { block() } },
                    isDailyFetchOn = { RssPreferences.getInstance(context).run { initialize(); state.value.dailyEnabled } },
                    onDomainsCommitted = { DomainPolicyStore.getInstance(context).mergeCommitted(it) },
                    refreshers = listOf({ discover.recomputeToday() }, { RssScheduler.reschedule(context) })
                ),
                destination = ContentResolverBackupDestination(context.contentResolver),
                markers = PreferencesBackupMarkerStore(context.getSharedPreferences("tidilo_backup", Context.MODE_PRIVATE)),
                // Not cacheDir: the system or Storage > Clear cache could delete the file during a run.
                tempDir = File(context.noBackupFilesDir, "backup"),
                isNoSpace = ::isNoSpaceError,
                scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
            )
        }

        /** Startup moves data of old versions into Room; a backup or restore before that would miss it. */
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
