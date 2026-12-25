package me.bubblespark.tidilo.ui.screens.settings

import android.annotation.SuppressLint
import android.app.Application
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.work.WorkInfo
import androidx.work.WorkManager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import java.io.IOException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import me.bubblespark.tidilo.data.db.RssFeedEntity
import me.bubblespark.tidilo.data.notifications.KEY_NOTIFICATION_PERMISSION_REQUESTED
import me.bubblespark.tidilo.data.notifications.NOTIFICATION_PREFS_NAME
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import me.bubblespark.tidilo.data.notifications.hasPostNotificationsPermission
import me.bubblespark.tidilo.data.notifications.shouldOfferNotificationPermissionRationale
import me.bubblespark.tidilo.data.notifications.FailureText
import me.bubblespark.tidilo.data.notifications.failureText
import me.bubblespark.tidilo.data.notifications.shouldPromptNotificationPermissionOnRssEvent
import me.bubblespark.tidilo.data.rss.RssAlreadySubscribed
import me.bubblespark.tidilo.data.rss.RssInvalidFeedUrl
import me.bubblespark.tidilo.data.rss.RssPreferences
import me.bubblespark.tidilo.data.rss.RssRepository
import me.bubblespark.tidilo.data.rss.OpmlRepository
import me.bubblespark.tidilo.data.rss.OpmlSaveResult
import me.bubblespark.tidilo.data.rss.OpmlStartRefusal
import me.bubblespark.tidilo.data.rss.OpmlState
import me.bubblespark.tidilo.parser.OpmlFormatException
import me.bubblespark.tidilo.data.browserimport.BookmarkEnrichmentScheduler
import me.bubblespark.tidilo.data.rss.RssScheduler
import me.bubblespark.tidilo.data.rss.MANUAL_SAVED_COUNT
import me.bubblespark.tidilo.data.rss.RssSettings
import me.bubblespark.tidilo.data.rss.RssSubscriptionChanged
import me.bubblespark.tidilo.data.rss.rssErrorDetail
import me.bubblespark.tidilo.data.rss.savingRegistration
import me.bubblespark.tidilo.data.rss.validatedNetworkCapabilities
import me.bubblespark.tidilo.data.rss.RssRegistrationSnapshot
import me.bubblespark.tidilo.data.rss.RssRegistrationConfirmationRequired
import me.bubblespark.tidilo.data.rss.RssLocalNetworkPermissionRequired
import me.bubblespark.tidilo.R

internal data class RssRegistrationRequest(
    val original: RssFeedEntity?, val url: String,
    val snapshot: RssRegistrationSnapshot
)

/** The operation to repeat once ACCESS_LOCAL_NETWORK is granted. */
internal sealed interface LocalNetworkRetry {
    data class Register(val original: RssFeedEntity?, val url: String, val snapshot: RssRegistrationSnapshot?) : LocalNetworkRetry
    data class Feed(val feedId: String) : LocalNetworkRetry
    /** Feeds of the finished OPML run that need the permission. */
    data object Opml : LocalNetworkRetry
}

internal sealed interface OpmlNotice {
    data class FormatError(val reason: OpmlFormatException.Reason) : OpmlNotice
    data object Unreadable : OpmlNotice
    data object Offline : OpmlNotice
    data object BackupRunning : OpmlNotice
    data class Saved(val fileName: String?, val count: Int) : OpmlNotice
    data object NothingToSave : OpmlNotice
    data object SaveFailed : OpmlNotice
}

internal enum class ManualFetchStatus { Checking, Idle, Waiting, Running }

private const val TRACKED_MANUAL_FETCH = "trackedManualFetch"

private data class RssConnectivity(val online: Boolean, val wifi: Boolean, val mobile: Boolean)

internal fun manualFetchStatus(states: List<WorkInfo.State>): ManualFetchStatus = when {
    states.any { it == WorkInfo.State.RUNNING } -> ManualFetchStatus.Running
    states.any { !it.isFinished } -> ManualFetchStatus.Waiting
    else -> ManualFetchStatus.Idle
}

/** A Fetch now request as RSS Settings needs it: [savedCount] is set only when it succeeded. */
internal data class ManualWork(val id: java.util.UUID, val finished: Boolean, val savedCount: Int?)

/** The request whose result the screen reports: the unfinished one it sees now, else the one it saw before. */
internal fun trackedManualFetch(previous: java.util.UUID?, works: List<ManualWork>): java.util.UUID? =
    works.firstOrNull { !it.finished }?.id ?: previous

/** The saved count of the tracked request once it succeeded; an older or failed request reports nothing. */
internal fun manualFetchResult(tracked: java.util.UUID?, works: List<ManualWork>): Int? =
    works.firstOrNull { it.id == tracked && it.finished }?.savedCount

/** Cancellation propagates so a screen that left mid-load never reports a load failure. */
internal suspend fun loadRssSettings(initialize: suspend () -> Unit): StorageLoad<Unit> = try {
    initialize()
    StorageLoad.Ready(Unit)
} catch (cancelled: CancellationException) {
    throw cancelled
} catch (_: Exception) {
    StorageLoad.Error
}

class RssSettingsViewModel internal constructor(
    application: Application,
    private val savedState: androidx.lifecycle.SavedStateHandle,
    private val repository: RssRepository,
    private val networkStateOverride: (() -> Pair<Boolean, Boolean>)? = null,
    private val permissionGrantedProvider: () -> Boolean = { hasPostNotificationsPermission(application) },
    @SuppressLint("UseKtx") // KTX edit() returns Unit; this write needs the result of commit()
    private val persistPermissionRequested: suspend () -> Boolean = {
        application.getSharedPreferences(NOTIFICATION_PREFS_NAME, android.content.Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, true)
            .commit()
    },
    /** Returns the id of the Fetch now request that will run, so its result can be shown even if it finishes at once. */
    private val enqueueManualFetch: suspend (Boolean) -> java.util.UUID? = { mobileAllowed ->
        RssScheduler.fetchNow(application, mobileAllowed)
    },
    private val initializeSettings: suspend () -> Unit = {
        RssPreferences.getInstance(application).initialize()
    },
    private val opml: OpmlRepository = OpmlRepository.getInstance(application)
) : AndroidViewModel(application) {
    constructor(
        application: Application,
        savedState: androidx.lifecycle.SavedStateHandle
    ) : this(application, savedState, RssRepository.getInstance(application), null)

    private val preferences = RssPreferences.getInstance(application)
    val settings = preferences.state
    private val _settingsLoad = MutableStateFlow<StorageLoad<Unit>>(StorageLoad.Loading)
    internal val settingsLoad = _settingsLoad.asStateFlow()
    private val settingsReady get() = _settingsLoad.value is StorageLoad.Ready
    internal val manualMobilePrompt = savedState.getStateFlow("manualMobilePrompt", false)
    // One WorkManager observation feeds both the button state and the result.
    private val manualWorkInfos = WorkManager.getInstance(application).getWorkInfosForUniqueWorkFlow(RssScheduler.MANUAL)
        .shareIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), replay = 1)
    internal val manualFetch = manualWorkInfos
        .map { infos -> manualFetchStatus(infos.map { it.state }) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), ManualFetchStatus.Checking)
    /** Saved count of a Fetch now request this screen saw unfinished; a result from before the screen opened is not shown. */
    internal val manualFetchResult = manualWorkInfos
        .map { infos -> infos.map { info ->
            ManualWork(info.id, info.state.isFinished, info.outputData.keyValueMap[MANUAL_SAVED_COUNT] as? Int)
        } }
        .map { works ->
            val tracked = trackedManualFetch(savedState.get<String>(TRACKED_MANUAL_FETCH)?.let(java.util.UUID::fromString), works)
            savedState[TRACKED_MANUAL_FETCH] = tracked?.toString()
            manualFetchResult(tracked, works)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000, replayExpirationMillis = 0), null)
    private val _feeds = MutableStateFlow<StorageLoad<List<RssFeedEntity>>>(StorageLoad.Loading)
    val feeds = _feeds.asStateFlow()
    private val _busy = MutableStateFlow(false)
    val busy = _busy.asStateFlow()
    private val _error = MutableStateFlow<String?>(null)
    val error = _error.asStateFlow()
    private val _wifi = MutableStateFlow<Boolean?>(null)
    val wifi = _wifi.asStateFlow()
    private val _online = MutableStateFlow<Boolean?>(null)
    val online = _online.asStateFlow()
    private val _initialFetch = MutableStateFlow<String?>(savedState["initialFeed"])
    val initialFetch = _initialFetch.asStateFlow()
    private val _notificationRationale = MutableStateFlow(false)
    val notificationRationale = _notificationRationale.asStateFlow()
    private val _permissionLaunchPending = MutableStateFlow(false)
    val permissionLaunchPending = _permissionLaunchPending.asStateFlow()
    private val rationaleMutex = Mutex()
    private val _consumingNotificationRationale = MutableStateFlow(false)
    private val _localNetworkLaunchPending = MutableStateFlow(false)
    internal val localNetworkLaunchPending = _localNetworkLaunchPending.asStateFlow()
    // In memory like the registration request: a pending prompt does not survive process death.
    @Volatile private var localNetworkRetry: LocalNetworkRetry? = null
    private val _registration = MutableStateFlow<RssRegistrationRequest?>(null)
    internal val registration = _registration.asStateFlow()
    private val connectivity = application.getSystemService(ConnectivityManager::class.java)
    private var listening = false
    private var feedsJob: Job? = null
    private val callback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) { updateNetwork() }
        override fun onLost(network: Network) { updateNetwork() }
        override fun onCapabilitiesChanged(network: Network, capabilities: NetworkCapabilities) { updateNetwork() }
    }

    internal val opmlState = opml.state
    private val _opmlNotice = MutableStateFlow<OpmlNotice?>(null)
    internal val opmlNotice = _opmlNotice.asStateFlow()

    init {
        retrySettings()
        retry()
        restoreNotificationRationaleIfEligible()
        // Also picks up a run that finished while RSS Settings was closed; the screen launches the prompt once resumed.
        viewModelScope.launch { opml.state.collect { requestOpmlLocalNetworkIfPending() } }
    }

    /** One prompt slot: an OPML run's request waits while another prompt is open and is asked once that is answered. */
    private fun requestOpmlLocalNetworkIfPending() {
        val state = opml.state.value
        if (state is OpmlState.Finished && state.result.localNetwork.isNotEmpty() && localNetworkRetry == null) {
            requestLocalNetworkPermission(LocalNetworkRetry.Opml)
        }
    }

    internal fun retrySettings() = action {
        _settingsLoad.value = StorageLoad.Loading
        _settingsLoad.value = loadRssSettings(initializeSettings)
    }

    fun retry() {
        feedsJob?.cancel()
        feedsJob = viewModelScope.launch {
            _feeds.value = StorageLoad.Loading
            repository.feeds.catch { _feeds.value = StorageLoad.Error }
                .collect { _feeds.value = StorageLoad.Ready(it.filter { feed -> !feed.deleted }) }
        }
    }

    fun startListening() {
        if (listening) return
        listening = true
        connectivity.registerNetworkCallback(NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(), callback)
        updateNetwork()
    }

    fun stopListening() {
        if (!listening) return
        listening = false
        connectivity.unregisterNetworkCallback(callback)
        _wifi.value = null
        _online.value = null
    }

    private fun updateNetwork(): RssConnectivity {
        val connection = networkStateOverride?.invoke()?.let { (online, wifi) ->
            RssConnectivity(online, wifi, mobile = online && !wifi)
        } ?: run {
            val validated = validatedNetworkCapabilities(connectivity).map { (_, caps) -> caps }
            RssConnectivity(
                online = validated.isNotEmpty(),
                wifi = validated.any { it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) },
                mobile = validated.any { it.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) }
            )
        }
        _online.value = connection.online
        _wifi.value = connection.wifi
        return connection
    }

    fun saveSettings(
        value: RssSettings,
        permissionGranted: Boolean = hasPostNotificationsPermission(getApplication())
    ) = action {
        if (!settingsReady) return@action
        val previousAutoFetch = settings.value.autoFetch
        preferences.save(value)
        RssScheduler.reschedule(getApplication())
        // Fetch only over Wi-Fi also applies to page details of added browser bookmarks.
        BookmarkEnrichmentScheduler.schedule(getApplication())
        evaluateNotificationRationale(
            permissionGranted = permissionGranted,
            previousAutoFetch = previousAutoFetch,
            newAutoFetch = value.autoFetch
        )
    }

    fun saveFeed(original: RssFeedEntity?, url: String) =
        saveFeed(original, url, null)

    private fun saveFeed(original: RssFeedEntity?, url: String,
        confirmed: RssRegistrationSnapshot?) = action(::registrationErrorText) {
        try {
            if (original == null) offerInitialFetch(repository.register(url, confirmed))
            else if (original.url == url.trim()) Unit
            else {
                // Validate/create the replacement first; an invalid new URL leaves the old feed intact.
                val id = repository.register(url, confirmed)
                savingRegistration { repository.delete(original.id) }
                offerInitialFetch(id)
            }
        } catch (required: RssRegistrationConfirmationRequired) {
            _registration.value = RssRegistrationRequest(original, url, required.snapshot)
        } catch (_: RssLocalNetworkPermissionRequired) {
            requestLocalNetworkPermission(LocalNetworkRetry.Register(original, url, confirmed))
        }
    }

    internal fun requestLocalNetworkPermission(feedId: String) =
        requestLocalNetworkPermission(LocalNetworkRetry.Feed(feedId))

    private fun requestLocalNetworkPermission(retry: LocalNetworkRetry) {
        localNetworkRetry = retry
        _localNetworkLaunchPending.value = true
    }

    internal fun consumeLocalNetworkLaunchRequest(): Boolean {
        if (!_localNetworkLaunchPending.value) return false
        _localNetworkLaunchPending.value = false
        return true
    }

    internal fun onLocalNetworkPermissionResult(granted: Boolean, promptSuppressed: Boolean = false) {
        val retry = localNetworkRetry ?: return
        localNetworkRetry = null
        if (retry == LocalNetworkRetry.Opml) {
            val online = !granted || updateNetwork().online
            if (!online) _opmlNotice.value = OpmlNotice.Offline
            if (opml.localNetworkAnswered(granted, online) == OpmlStartRefusal.BACKUP_RUNNING) {
                _opmlNotice.value = OpmlNotice.BackupRunning
            }
        } else {
            requestOpmlLocalNetworkIfPending()
        }
        if (!granted) {
            _error.value = getApplication<Application>().getString(
                if (promptSuppressed) R.string.rss_local_network_permission_settings
                else R.string.rss_local_network_permission_required)
            return
        }
        // The prompt is requested from inside the failed action; wait for it to release the busy guard.
        viewModelScope.launch {
            _busy.first { !it }
            when (retry) {
                is LocalNetworkRetry.Register -> saveFeed(retry.original, retry.url, retry.snapshot)
                is LocalNetworkRetry.Feed -> action { repository.retryXmlError(retry.feedId) }
                LocalNetworkRetry.Opml -> Unit
            }
        }
    }

    fun dismissRegistration() { _registration.value = null }
    fun confirmRegistration() {
        val request = _registration.value ?: return
        if (_busy.value) return
        _registration.value = null
        saveFeed(request.original, request.url, request.snapshot)
    }

    private suspend fun offerInitialFetch(id: String) = withContext(Dispatchers.Main.immediate) {
        savedState["initialFeed"] = id
        _initialFetch.value = id
    }
    private suspend fun clearInitialFetchState() = withContext(Dispatchers.Main.immediate) {
        savedState["initialFeed"] = null
        _initialFetch.value = null
    }
    fun dismissInitialFetch(
        permissionGranted: Boolean = hasPostNotificationsPermission(getApplication())
    ) {
        val hadInitial = _initialFetch.value != null
        savedState["initialFeed"] = null
        _initialFetch.value = null
        _error.value = null
        if (hadInitial) {
            viewModelScope.launch {
                evaluateNotificationRationale(
                    permissionGranted = permissionGranted,
                    initialRegistrationCompleted = true
                )
            }
        }
    }
    fun fetchInitial(
        mobileConsent: Boolean,
        permissionGranted: Boolean = hasPostNotificationsPermission(getApplication())
    ) = action {
        val id = _initialFetch.value ?: return@action
        val connection = updateNetwork()
        // updateNetwork() sets online=false so RssInitialFetchDialog shows rss_initial_offline directly.
        if (!connection.online) return@action
        val requiresOverride = settings.value.wifiOnly && !connection.wifi
        // A connection change must first make the warning visible before cellular is authorized.
        if (requiresOverride && !mobileConsent) return@action
        repository.requestInitialFetch(id, requiresOverride && mobileConsent)
        clearInitialFetchState()
        evaluateNotificationRationale(
            permissionGranted = permissionGranted,
            initialRegistrationCompleted = true
        )
    }

    fun consumeNotificationRationale(requestPermission: Boolean = false) {
        if (!_notificationRationale.value || _consumingNotificationRationale.value) return
        _consumingNotificationRationale.value = true
        viewModelScope.launch(Dispatchers.Main.immediate) {
            try {
                rationaleMutex.withLock {
                    val committed = withContext(Dispatchers.IO + NonCancellable) {
                        persistPermissionRequested()
                    }
                    if (committed) {
                        withContext(Dispatchers.Main.immediate + NonCancellable) {
                            savedState["notificationRationale"] = false
                            _notificationRationale.value = false
                            if (requestPermission) {
                                _permissionLaunchPending.value = true
                            }
                        }
                    }
                }
            } finally {
                _consumingNotificationRationale.value = false
            }
        }
    }

    fun consumePermissionLaunchRequest(): Boolean {
        if (!_permissionLaunchPending.value) return false
        _permissionLaunchPending.value = false
        return true
    }

    private fun restoreNotificationRationaleIfEligible() {
        viewModelScope.launch {
            rationaleMutex.withLock {
                if (savedState.get<Boolean>("notificationRationale") != true) return@withLock
                val permissionGranted = permissionGrantedProvider()
                val shouldRestore = withContext(Dispatchers.IO) {
                    val prefs = getApplication<Application>()
                        .getSharedPreferences(NOTIFICATION_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                    val alreadyRequested = prefs.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false)
                    shouldOfferNotificationPermissionRationale(
                        permissionGranted = permissionGranted,
                        alreadyRequested = alreadyRequested
                    )
                }
                withContext(Dispatchers.Main.immediate) {
                    if (shouldRestore && savedState.get<Boolean>("notificationRationale") == true) {
                        _notificationRationale.value = true
                    } else {
                        savedState["notificationRationale"] = false
                        _notificationRationale.value = false
                    }
                }
            }
        }
    }

    fun onNotificationPermissionResult(granted: Boolean) {
        if (granted) {
            viewModelScope.launch(Dispatchers.IO + NonCancellable) {
                NotificationCoordinator.getInstance(getApplication()).refresh()
            }
        }
    }

    private suspend fun evaluateNotificationRationale(
        permissionGranted: Boolean,
        previousAutoFetch: Boolean = false,
        newAutoFetch: Boolean = false,
        initialRegistrationCompleted: Boolean = false
    ) {
        rationaleMutex.withLock {
            val shouldPrompt = withContext(Dispatchers.IO) {
                val prefs = getApplication<Application>()
                    .getSharedPreferences(NOTIFICATION_PREFS_NAME, android.content.Context.MODE_PRIVATE)
                val alreadyRequested = prefs.getBoolean(KEY_NOTIFICATION_PERMISSION_REQUESTED, false)
                shouldPromptNotificationPermissionOnRssEvent(
                    permissionGranted = permissionGranted,
                    alreadyRequested = alreadyRequested,
                    previousAutoFetch = previousAutoFetch,
                    newAutoFetch = newAutoFetch,
                    initialRegistrationCompleted = initialRegistrationCompleted
                )
            }
            if (shouldPrompt) {
                withContext(Dispatchers.Main.immediate) {
                    savedState["notificationRationale"] = true
                    _notificationRationale.value = true
                }
            }
        }
    }

    fun deleteFeed(id: String) = action { repository.delete(id) }
    fun setEnabled(id: String, enabled: Boolean) = action { repository.setEnabled(id, enabled) }
    fun fetchNow() {
        if (manualMobilePrompt.value || !settingsReady || _busy.value ||
            manualFetch.value != ManualFetchStatus.Idle) return
        action {
            val prompt = withContext(Dispatchers.Main.immediate) {
                val connection = updateNetwork()
                val needsConsent = settings.value.wifiOnly && !connection.wifi && connection.mobile
                if (needsConsent) savedState["manualMobilePrompt"] = true
                needsConsent
            }
            if (!prompt) trackManualFetch(enqueueManualFetch(false))
        }
    }

    /** A request this screen booked is tracked at once, so a Fetch now that finishes before it is observed still reports. */
    private suspend fun trackManualFetch(id: java.util.UUID?) {
        if (id != null) withContext(Dispatchers.Main.immediate) { savedState[TRACKED_MANUAL_FETCH] = id.toString() }
    }

    internal fun confirmManualFetch(mobileAllowed: Boolean) {
        if (!manualMobilePrompt.value || !settingsReady) return
        action {
            trackManualFetch(enqueueManualFetch(mobileAllowed))
            withContext(Dispatchers.Main.immediate) { dismissManualFetchPrompt() }
        }
    }

    internal fun dismissManualFetchPrompt() {
        savedState["manualMobilePrompt"] = false
        _error.value = null
    }
    fun clearError() { _error.value = null }

    fun openOpml(uri: String) {
        _opmlNotice.value = null
        viewModelScope.launch {
            try {
                opml.open(uri)
            } catch (e: OpmlFormatException) {
                _opmlNotice.value = OpmlNotice.FormatError(e.reason)
            } catch (_: IOException) {
                _opmlNotice.value = OpmlNotice.Unreadable
            }
        }
    }

    fun toggleOpml(url: String) = opml.toggle(url)
    fun setOpmlFetching(on: Boolean) = opml.setFetching(on)
    fun dismissOpmlPreview() {
        _opmlNotice.value = null
        opml.dismissPreview()
    }
    fun startOpml() = startOpmlRun(opml::start)
    fun retryOpml() = startOpmlRun(opml::retry)
    fun cancelOpml() = opml.cancel()
    fun closeOpml() = opml.close()
    fun clearOpmlNotice() { _opmlNotice.value = null }

    private fun startOpmlRun(start: () -> OpmlStartRefusal?) {
        _opmlNotice.value = null
        if (!updateNetwork().online) {
            _opmlNotice.value = OpmlNotice.Offline
            return
        }
        if (start() == OpmlStartRefusal.BACKUP_RUNNING) _opmlNotice.value = OpmlNotice.BackupRunning
    }

    fun answerOpmlFirstFetch(fetchNow: Boolean) {
        opml.firstFetchAnswered()
        if (fetchNow) fetchNow()
    }

    fun saveOpml(uri: String, includePrivate: Boolean) {
        _opmlNotice.value = null
        viewModelScope.launch {
            _opmlNotice.value = when (val result = opml.save(uri, includePrivate)) {
                is OpmlSaveResult.Saved -> OpmlNotice.Saved(result.fileName, result.count)
                OpmlSaveResult.NothingToSave -> OpmlNotice.NothingToSave
                OpmlSaveResult.Failed -> OpmlNotice.SaveFailed
            }
        }
    }

    private fun action(errorText: (Exception) -> FailureText = { FailureText(R.string.common_action_failed) },
        block: suspend () -> Unit) {
        if (_busy.value) return
        _busy.value = true
        _error.value = null
        viewModelScope.launch {
            try { withContext(Dispatchers.IO) { block() } }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { _error.value = errorText(error).resolve(getApplication<Application>().resources) }
            finally { _busy.value = false }
        }
    }

    override fun onCleared() { stopListening() }
}

/** Why a feed could not be registered; [rssErrorDetail] tells a local failure from one of the feed's site. */
internal fun registrationErrorText(error: Exception): FailureText = when (error) {
    is RssAlreadySubscribed -> FailureText(R.string.rss_error_already_registered)
    is RssInvalidFeedUrl -> FailureText(R.string.rss_error_invalid_url)
    is RssSubscriptionChanged -> FailureText(R.string.common_action_failed)
    else -> failureText(rssErrorDetail(error))
}
