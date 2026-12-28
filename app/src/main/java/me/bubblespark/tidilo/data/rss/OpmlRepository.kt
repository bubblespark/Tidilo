package me.bubblespark.tidilo.data.rss

import android.content.Context
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.backup.BackupDestination
import me.bubblespark.tidilo.data.backup.BackupRepository
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.ContentResolverBackupDestination
import me.bubblespark.tidilo.data.backup.isOnPrivateDomain
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.parser.OpmlFeed
import me.bubblespark.tidilo.parser.OpmlFormatException
import me.bubblespark.tidilo.parser.OpmlParser

/** [selected] holds URLs of [newFeeds]; all of them at first. */
internal data class OpmlPreview(
    val fileName: String?,
    val newFeeds: List<OpmlFeed>,
    val subscribed: List<OpmlFeed>,
    val invalid: List<OpmlFeed>,
    val selected: Set<String>,
    val fetching: Boolean = true
)

/** [reason] is [rssErrorDetail], or [LOCAL_NETWORK_PERMISSION_REQUIRED]. */
internal data class OpmlFailure(val feed: OpmlFeed, val reason: String)

/** One add session, from Add to Close; Retry and the local-network rerun add to it. */
internal data class OpmlResult(
    val added: Int = 0,
    val addedFetching: Int = 0,
    val alreadySubscribed: Int = 0,
    val failed: List<OpmlFailure> = emptyList(),
    val notAttempted: List<OpmlFeed> = emptyList(),
    val fetching: Boolean = true,
    val localNetwork: List<OpmlFeed> = emptyList(),
    val localNetworkAsked: Boolean = false,
    val firstFetchAsked: Boolean = false
) {
    /** Ask Later / Fetch now: feeds were added with fetching on and no permission request is pending. */
    val askFirstFetch: Boolean get() = addedFetching > 0 && !firstFetchAsked && localNetwork.isEmpty()
}

internal sealed interface OpmlState {
    data object Idle : OpmlState
    data class Previewing(val preview: OpmlPreview) : OpmlState
    data class Running(val done: Int, val total: Int, val current: OpmlFeed, val stopping: Boolean = false) : OpmlState
    data class Finished(val result: OpmlResult) : OpmlState
}

internal enum class OpmlStartRefusal { BACKUP_RUNNING, NOTHING_SELECTED, BUSY }

internal sealed interface OpmlSaveResult {
    data class Saved(val fileName: String?, val count: Int) : OpmlSaveResult
    data object NothingToSave : OpmlSaveResult
    data object Failed : OpmlSaveResult
}

/**
 * Exchanges the subscription list with other feed readers. Adding only subscribes feeds that are not subscribed, one at
 * a time through [register], in one process-wide run that outlives the screen. [state] is the only source of truth.
 */
internal class OpmlRepository(
    private val scope: CoroutineScope,
    private val register: suspend (url: String, enabled: Boolean, onLocked: () -> Unit) -> Unit,
    private val subscribedUrls: suspend () -> Set<String>,
    private val feeds: suspend () -> List<RssFeedEntity>,
    private val privateDomains: suspend () -> Set<String>,
    private val storage: BackupDestination,
    private val backupBusy: () -> Boolean
) {
    private class Run(val feeds: List<OpmlFeed>, val fetching: Boolean) {
        var index = 0
        var inFlight = false
        var stopped = false
        var job: Job? = null
        var added = 0
        var alreadySubscribed = 0
        val failed = mutableListOf<OpmlFailure>()
        val localNetwork = mutableListOf<OpmlFeed>()
        val notAttempted = mutableListOf<OpmlFeed>()
    }

    private val lock = Any()
    private val _state = MutableStateFlow<OpmlState>(OpmlState.Idle)
    val state: StateFlow<OpmlState> = _state.asStateFlow()
    private var session = OpmlResult()
    private var current: Run? = null

    /** Reads and checks [source]. Throws [OpmlFormatException], or [IOException] when the storage app does not deliver it. */
    suspend fun open(source: String) {
        val (parsed, fileName) = withContext(Dispatchers.IO) {
            try {
                // displayName queries the storage app too, so it stays off the caller's (main) thread.
                storage.read(source).use { OpmlParser.parse(it) } to runCatching { storage.displayName(source) }.getOrNull()
            } catch (e: OpmlFormatException) {
                throw e
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                throw e as? IOException ?: IOException(e)
            }
        }
        val subscribed = subscribedUrls()
        val (valid, invalid) = parsed.partition { it.url != null }
        val (already, new) = valid.partition { it.url in subscribed }
        synchronized(lock) {
            if (_state.value == OpmlState.Idle) {
                _state.value = OpmlState.Previewing(OpmlPreview(fileName, new, already, invalid, new.mapTo(HashSet()) { it.url!! }))
            }
        }
    }

    fun toggle(url: String) = updatePreview { it.copy(selected = if (url in it.selected) it.selected - url else it.selected + url) }
    fun setFetching(on: Boolean) = updatePreview { it.copy(fetching = on) }
    fun dismissPreview() = synchronized(lock) { if (_state.value is OpmlState.Previewing) _state.value = OpmlState.Idle }

    fun start(): OpmlStartRefusal? = synchronized(lock) {
        val preview = (_state.value as? OpmlState.Previewing)?.preview ?: return OpmlStartRefusal.BUSY
        if (backupBusy()) return OpmlStartRefusal.BACKUP_RUNNING
        val chosen = preview.newFeeds.filter { it.url in preview.selected }
        if (chosen.isEmpty()) return OpmlStartRefusal.NOTHING_SELECTED
        session = OpmlResult(fetching = preview.fetching)
        launchRun(chosen)
        null
    }

    /** Runs the failed and not-attempted feeds again, with the same Fetching choice. */
    fun retry(): OpmlStartRefusal? = synchronized(lock) {
        if (_state.value !is OpmlState.Finished) return OpmlStartRefusal.BUSY
        if (backupBusy()) return OpmlStartRefusal.BACKUP_RUNNING
        val feeds = session.failed.map { it.feed } + session.notAttempted
        if (feeds.isEmpty()) return OpmlStartRefusal.NOTHING_SELECTED
        launchRun(feeds)
        null
    }

    /**
     * Granted: runs only the feeds that needed the permission, under the same conditions as [start]; when it cannot
     * run now ([online] false, or a Backup & restore run), they wait as not attempted for Retry. Denied: they fail.
     */
    fun localNetworkAnswered(granted: Boolean, online: Boolean = true): OpmlStartRefusal? = synchronized(lock) {
        if (_state.value !is OpmlState.Finished || session.localNetwork.isEmpty()) return null
        val waiting = session.localNetwork
        session = session.copy(localNetwork = emptyList(), localNetworkAsked = true)
        val refusal = if (granted && backupBusy()) OpmlStartRefusal.BACKUP_RUNNING else null
        when {
            granted && online && refusal == null -> launchRun(waiting)
            granted -> session = session.copy(notAttempted = session.notAttempted + waiting)
            else -> session = session.copy(failed = session.failed + waiting.map { OpmlFailure(it, LOCAL_NETWORK_PERMISSION_REQUIRED) })
        }
        if (_state.value is OpmlState.Finished) _state.value = OpmlState.Finished(session)
        refusal
    }

    fun firstFetchAnswered(): Unit = synchronized(lock) {
        if (_state.value !is OpmlState.Finished) return
        session = session.copy(firstFetchAsked = true)
        _state.value = OpmlState.Finished(session)
    }

    fun close() = synchronized(lock) { if (_state.value is OpmlState.Finished) _state.value = OpmlState.Idle }

    /**
     * Stops before the next feed. A feed still waiting for the RSS operation lock is cancelled at once; one whose
     * request is in flight finishes first while the state shows stopping.
     */
    fun cancel(): Unit = synchronized(lock) {
        val run = current ?: return
        if (run.stopped) return
        run.stopped = true
        if (run.inFlight) {
            (_state.value as? OpmlState.Running)?.let { _state.value = it.copy(stopping = true) }
        } else {
            run.job?.cancel()
            finish(run, run.index)
        }
    }

    suspend fun save(target: String, includePrivate: Boolean): OpmlSaveResult = withContext(Dispatchers.IO) {
        var opened = false
        try {
            val all = feeds()
            val chosen = if (includePrivate) all else {
                val domains = privateDomains()
                all.filterNot { isOnPrivateDomain(it.url, domains) || isOnPrivateDomain(it.siteUrl, domains) }
            }
            if (chosen.isEmpty()) {
                deleteUnfinished(target, opened = false)
                return@withContext OpmlSaveResult.NothingToSave
            }
            storage.open(target).use { out ->
                opened = true
                OpmlWriter.write(chosen, out)
            }
            OpmlSaveResult.Saved(runCatching { storage.displayName(target) }.getOrNull(), chosen.size)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            deleteUnfinished(target, opened)
            OpmlSaveResult.Failed
        }
    }

    /** As backup does: a file this call emptied, or a new one the picker just created, is removed when possible. */
    private fun deleteUnfinished(target: String, opened: Boolean) {
        val _ = runCatching { if (opened || storage.isEmpty(target)) storage.delete(target) }
    }

    private inline fun updatePreview(change: (OpmlPreview) -> OpmlPreview): Unit = synchronized(lock) {
        val previewing = _state.value as? OpmlState.Previewing ?: return
        _state.value = OpmlState.Previewing(change(previewing.preview))
    }

    /** Caller holds [lock]. */
    private fun launchRun(feeds: List<OpmlFeed>) {
        val run = Run(feeds, session.fetching)
        current = run
        _state.value = OpmlState.Running(0, feeds.size, feeds.first())
        run.job = scope.launch { execute(run) }
    }

    private suspend fun execute(run: Run) {
        for (feed in run.feeds) {
            var connectionLost = false
            try {
                register(feed.url!!, run.fetching) {
                    synchronized(lock) {
                        if (run.stopped) throw CancellationException("OPML run stopped")
                        run.inFlight = true
                    }
                }
                synchronized(lock) { run.added++ }
            } catch (e: CancellationException) {
                // Our own cancel already published the result; anything else is the scope ending.
                if (synchronized(lock) { run.stopped }) return
                throw e
            } catch (e: Exception) {
                val chain = generateSequence<Throwable>(e) { it.cause }
                synchronized(lock) {
                    when {
                        e is RssAlreadySubscribed -> run.alreadySubscribed++
                        chain.any { it is RssLocalNetworkPermissionRequired } -> run.localNetwork += feed
                        chain.any { it is RssWifiUnavailable } -> connectionLost = true
                        else -> run.failed += OpmlFailure(feed, rssErrorDetail(e))
                    }
                }
            }
            synchronized(lock) {
                if (current !== run) return
                run.inFlight = false
                if (connectionLost) {
                    finish(run, run.index)
                    return
                }
                run.index++
                if (run.stopped || run.index == run.feeds.size) {
                    finish(run, run.index)
                    return
                }
                _state.value = OpmlState.Running(run.index, run.feeds.size, run.feeds[run.index])
            }
        }
    }

    /** Caller holds [lock]. Feeds from [from] on were not attempted. */
    private fun finish(run: Run, from: Int) {
        if (current !== run) return
        current = null
        run.notAttempted += run.feeds.drop(from)
        val covered = run.feeds.toSet()
        // The permission is asked once per session; later blocks are plain failures.
        val asking: List<OpmlFeed> = if (session.localNetworkAsked) emptyList() else run.localNetwork
        val refused: List<OpmlFeed> = if (session.localNetworkAsked) run.localNetwork else emptyList()
        session = session.copy(
            added = session.added + run.added,
            addedFetching = session.addedFetching + if (run.fetching) run.added else 0,
            alreadySubscribed = session.alreadySubscribed + run.alreadySubscribed,
            failed = session.failed.filterNot { it.feed in covered } + run.failed +
                refused.map { OpmlFailure(it, LOCAL_NETWORK_PERMISSION_REQUIRED) },
            notAttempted = session.notAttempted.filterNot { it in covered } + run.notAttempted,
            localNetwork = session.localNetwork.filterNot { it in covered } + asking
        )
        _state.value = OpmlState.Finished(session)
    }

    companion object {
        @Volatile private var instance: OpmlRepository? = null

        fun getInstance(context: Context): OpmlRepository = instance ?: synchronized(this) {
            instance ?: create(context.applicationContext).also { instance = it }
        }

        private fun create(context: Context): OpmlRepository {
            val rss = RssRepository.getInstance(context)
            val database = AppDatabase.getInstance(context)
            return OpmlRepository(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
                register = { url, enabled, onLocked ->
                    rss.register(url, enabled = enabled, anySavedCount = true, onLocked = onLocked)
                },
                subscribedUrls = rss::subscribedUrls,
                feeds = { rss.feeds.first().filterNot { it.deleted } },
                privateDomains = { database.backupDao().privateDomains().toSet() },
                storage = ContentResolverBackupDestination(context.contentResolver),
                backupBusy = {
                    BackupRepository.getInstance(context).state.value.let { it is BackupState.Running || it is BackupState.Confirming }
                }
            )
        }
    }
}
