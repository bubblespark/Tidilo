package me.bubblespark.tidilo.ui.screens.settings

import android.content.ActivityNotFoundException
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.keepScreenOn
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.backup.BackupCounts
import me.bubblespark.tidilo.data.backup.BackupFailure
import me.bubblespark.tidilo.data.backup.BackupPhase
import me.bubblespark.tidilo.data.backup.BackupRepository
import me.bubblespark.tidilo.data.backup.BackupState
import me.bubblespark.tidilo.data.backup.BrowserBookmarkOptions
import me.bubblespark.tidilo.data.backup.BrowserBookmarkPreview
import me.bubblespark.tidilo.data.backup.BrowserBookmarkResult
import me.bubblespark.tidilo.data.backup.RestoreFailure
import me.bubblespark.tidilo.data.backup.RestoreOptions
import me.bubblespark.tidilo.data.backup.RestorePreview
import me.bubblespark.tidilo.data.backup.RestoreResult
import me.bubblespark.tidilo.data.backup.RunKind
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenActionInsets
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.navigation.Screen

private val fileNameTime = DateTimeFormatter.ofPattern("yyyyMMdd-HHmm", Locale.ROOT)
private val INTERRUPTED_NOTICE_ROUTES = setOf(Screen.Discover.route, Screen.Library.route, Screen.BackupRestore.route)

/** Shows the startup notice only on a settled home or Backup & restore route without competing startup UI. */
internal fun shouldShowInterruptedBackupNotice(
    state: BackupState,
    currentRoute: String?,
    settledRoute: String?,
    notificationRoute: String?,
    pendingSharedUrl: Boolean,
    manualImportOpen: Boolean,
    navigationRailOpen: Boolean
): Boolean =
    state is BackupState.Interrupted &&
        currentRoute != null &&
        currentRoute == settledRoute &&
        currentRoute in INTERRUPTED_NOTICE_ROUTES &&
        notificationRoute == null &&
        !pendingSharedUrl &&
        !manualImportOpen &&
        !navigationRailOpen

@Composable
fun BackupRestoreScreen(
    onNavigateBack: () -> Unit,
    onOpenRssSettings: () -> Unit,
    repository: BackupRepository
) {
    val context = LocalContext.current
    val state by repository.state.collectAsStateWithLifecycle()
    // Read when the picker returns, possibly after Android recreated the Activity or the process.
    var includePrivate by rememberSaveable { mutableStateOf(true) }
    // A quick second tap must not open a second picker, whose file no run would use.
    var pickerOpen by rememberSaveable { mutableStateOf(false) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri ->
        pickerOpen = false
        if (uri != null && !repository.start(uri.toString(), includePrivate)) {
            repository.discard(uri.toString())
            Toast.makeText(context, R.string.backup_not_started, Toast.LENGTH_LONG).show()
        }
    }
    val restorePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pickerOpen = false
        if (uri != null && !repository.startRestore(uri.toString())) {
            Toast.makeText(context, R.string.restore_not_started, Toast.LENGTH_LONG).show()
        }
    }
    val browserPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        pickerOpen = false
        if (uri != null && !repository.startBrowserBookmarks(uri.toString())) {
            Toast.makeText(context, R.string.browser_bookmarks_not_started, Toast.LENGTH_LONG).show()
        }
    }
    // One picker at a time: a quick second tap must not open another one.
    fun openPicker(launch: () -> Unit, noPicker: Int) {
        if (pickerOpen) return
        pickerOpen = true
        try {
            launch()
        } catch (_: ActivityNotFoundException) {
            pickerOpen = false
            Toast.makeText(context, noPicker, Toast.LENGTH_LONG).show()
        }
    }
    val showPrivate by AppConfig.isPrivateContentVisible.collectAsStateWithLifecycle()
    BackupRestoreContent(
        state = state,
        showPrivate = showPrivate,
        includePrivate = includePrivate,
        onIncludePrivateChange = { includePrivate = it },
        onBackUp = {
            openPicker({ picker.launch("tidilo-backup-${LocalDateTime.now().format(fileNameTime)}.json") }, R.string.backup_no_picker)
        },
        // Any type: storage apps report JSON files as text, as unknown data, or as something else.
        onRestore = { openPicker({ restorePicker.launch(arrayOf("*/*")) }, R.string.restore_no_picker) },
        // HTML first, but any type, since some storage apps report the wrong one.
        onAddBrowserBookmarks = { openPicker({ browserPicker.launch(arrayOf("text/html", "*/*")) }, R.string.restore_no_picker) },
        onConfirmRestore = repository::confirmRestore,
        onConfirmBrowserBookmarks = repository::confirmBrowserBookmarks,
        onCancel = repository::cancel,
        onResultShown = repository::onResultShown,
        onClose = repository::close,
        onOpenRssSettings = {
            repository.close()
            onOpenRssSettings()
        },
        onNavigateBack = onNavigateBack
    )
}

@Composable
internal fun BackupRestoreContent(
    state: BackupState,
    showPrivate: Boolean,
    includePrivate: Boolean,
    onIncludePrivateChange: (Boolean) -> Unit,
    onBackUp: () -> Unit,
    onRestore: () -> Unit,
    onAddBrowserBookmarks: () -> Unit,
    onConfirmRestore: (RestoreOptions) -> Unit,
    onConfirmBrowserBookmarks: (BrowserBookmarkOptions) -> Unit,
    onCancel: () -> RunKind?,
    onResultShown: () -> Unit,
    onClose: () -> Unit,
    onOpenRssSettings: () -> Unit,
    onNavigateBack: () -> Unit
) {
    val snackbarHostState = remember { SnackbarHostState() }
    val snackbarScope = rememberCoroutineScope()
    val backupCancelledText = stringResource(R.string.backup_cancelled)
    val restoreCancelledText = stringResource(R.string.restore_cancelled)
    val browserCancelledText = stringResource(R.string.browser_bookmarks_cancelled)
    if (state != BackupState.Idle) {
        SideEffect { snackbarHostState.currentSnackbarData?.dismiss() }
    }
    val handleCancel: () -> Unit = {
        val message = when (onCancel()) {
            RunKind.BACKUP -> backupCancelledText
            RunKind.RESTORE -> restoreCancelledText
            RunKind.BROWSER_BOOKMARKS -> browserCancelledText
            null -> null
        }
        if (message != null) {
            snackbarScope.launch {
                snackbarHostState.currentSnackbarData?.dismiss()
                snackbarHostState.showSnackbar(message, duration = SnackbarDuration.Short)
            }
        }
    }
    TidiloScreenScaffold(
        contentWindowInsets = screenSystemInsets(),
        header = {
            TidiloPageHeader(title = stringResource(R.string.backup_title), onNavigateBack = onNavigateBack)
        },
        overlay = {
            SnackbarHost(snackbarHostState, Modifier.align(Alignment.BottomCenter).screenActionInsets())
        }
    ) { contentPadding ->
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding).padding(bottom = 32.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Column(Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth()) {
                SettingsSectionTitle(stringResource(R.string.backup_section))
                PrivateOptionCard(
                    icon = Icons.Default.Lock,
                    title = stringResource(R.string.backup_include_private_title),
                    subtitle = stringResource(R.string.backup_include_private_subtitle),
                    checked = includePrivate,
                    onCheckedChange = onIncludePrivateChange
                )
                Spacer(Modifier.height(16.dp))
                Text(
                    stringResource(R.string.backup_not_encrypted),
                    Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onBackUp, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.backup_action))
                }
                Spacer(Modifier.height(32.dp))
                SettingsSectionTitle(stringResource(R.string.restore_action))
                Text(
                    stringResource(R.string.restore_note),
                    Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onRestore, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.restore_action))
                }
                Spacer(Modifier.height(32.dp))
                SettingsSectionTitle(stringResource(R.string.browser_bookmarks_section))
                Text(
                    stringResource(R.string.browser_bookmarks_note),
                    Modifier.padding(horizontal = 4.dp),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onAddBrowserBookmarks, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.browser_bookmarks_action))
                }
            }
        }
    }

    when (state) {
        BackupState.Idle -> Unit
        is BackupState.Running -> TransferProgress(
            label = stringResource(
                when (state.phase) {
                    BackupPhase.COLLECTING -> R.string.backup_phase_collecting
                    BackupPhase.SAVING -> R.string.backup_phase_saving
                    BackupPhase.READING -> R.string.restore_phase_reading
                    BackupPhase.RESTORING -> R.string.restore_phase_restoring
                    BackupPhase.ADDING -> R.string.browser_bookmarks_phase_adding
                }
            ),
            done = state.done,
            total = state.total,
            determinate = state.phase in listOf(BackupPhase.COLLECTING, BackupPhase.RESTORING, BackupPhase.ADDING),
            onCancel = handleCancel
        )
        is BackupState.Finished -> ResultDialog(state, stringResource(R.string.backup_saved_title),
            savedCounts(state.counts), onResultShown, onClose, header = state.fileName)
        is BackupState.Failed -> ResultDialog(state, stringResource(R.string.backup_failed_title),
            stringResource(
                when (state.reason) {
                    BackupFailure.NO_SPACE -> R.string.backup_failed_no_space
                    BackupFailure.WRITE -> R.string.backup_failed_write
                }
            ), onResultShown, onClose)
        is BackupState.Confirming -> when (val preview = state.preview) {
            is RestorePreview -> RestoreConfirmation(state.fileName, preview, onConfirmRestore, handleCancel)
            is BrowserBookmarkPreview -> BrowserBookmarkConfirmation(state.fileName, preview, onConfirmBrowserBookmarks, handleCancel)
        }
        is BackupState.Restored -> when (val result = state.result) {
            is RestoreResult -> RestoreResultPage(result, showPrivate, onResultShown, onClose, onOpenRssSettings)
            is BrowserBookmarkResult -> BrowserBookmarkResultPage(result, showPrivate, onResultShown, onClose)
        }
        is BackupState.RestoreFailed -> {
            val browser = state.kind == RunKind.BROWSER_BOOKMARKS
            ResultDialog(state, stringResource(if (browser) R.string.browser_bookmarks_failed_title else R.string.restore_failed_title),
                stringResource(failureText(state.reason, browser)), onResultShown, onClose)
        }
        // Hosted once at the app shell so Backup & restore does not show a duplicate dialog.
        is BackupState.Interrupted -> Unit
    }
}

/** A storage app that does not deliver the file gets the same text in both flows. */
private fun failureText(reason: RestoreFailure, browser: Boolean): Int = when (reason) {
    RestoreFailure.UNREADABLE -> R.string.restore_failed_unreadable
    RestoreFailure.NO_SPACE -> if (browser) R.string.browser_bookmarks_failed_no_space else R.string.restore_failed_no_space
    RestoreFailure.WRITE -> if (browser) R.string.browser_bookmarks_failed_write else R.string.restore_failed_write
    RestoreFailure.DAMAGED, RestoreFailure.NOT_BOOKMARKS ->
        if (browser) R.string.browser_bookmarks_failed_not_bookmarks else R.string.restore_failed_damaged
    RestoreFailure.NEWER -> R.string.restore_failed_newer
    RestoreFailure.TOO_LARGE -> R.string.browser_bookmarks_failed_too_large
}

@Composable
internal fun savedCounts(counts: BackupCounts): String = listOf(
    pluralStringResource(R.plurals.backup_saved_bookmarks, counts.bookmarks, counts.bookmarks),
    pluralStringResource(R.plurals.backup_saved_collections, counts.collections, counts.collections),
    pluralStringResource(R.plurals.backup_saved_subscriptions, counts.subscriptions, counts.subscriptions)
).joinToString("\n")

@Composable
private fun TransferProgress(label: String, done: Int, total: Int?, determinate: Boolean, onCancel: () -> Unit) {
    FullWindowDialog(onDismissRequest = {}, dismissOnBack = false, modifier = Modifier.keepScreenOn()) {
        Column(
            Modifier.verticalScroll(rememberScrollState()).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            if (determinate && total != null && total > 0) {
                CircularProgressIndicator(progress = { done.toFloat() / total }, modifier = Modifier.size(64.dp))
            } else {
                CircularProgressIndicator(Modifier.size(64.dp))
            }
            // Only the step is announced; the count would interrupt TalkBack on every page.
            Text(label, Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.titleLarge, textAlign = TextAlign.Center)
            if (total != null) {
                Text(stringResource(R.string.backup_progress_count, done, total),
                    style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            OutlinedButton(onClick = onCancel, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(stringResource(R.string.common_cancel))
            }
        }
    }
}

@Composable
internal fun InterruptedBackupDialog(
    state: BackupState.Interrupted,
    onShown: () -> Unit,
    onClose: () -> Unit,
    onOpenBackupRestore: (() -> Unit)?
) {
    val title = stringResource(
        when (state.kind) {
            RunKind.BACKUP -> R.string.backup_interrupted_title
            RunKind.RESTORE -> R.string.restore_interrupted_title
            RunKind.BROWSER_BOOKMARKS -> R.string.browser_bookmarks_interrupted_title
        }
    )
    val body = stringResource(
        when (state.kind) {
            RunKind.BACKUP -> R.string.backup_interrupted_body
            RunKind.RESTORE -> R.string.restore_interrupted_body
            RunKind.BROWSER_BOOKMARKS -> R.string.browser_bookmarks_interrupted_body
        },
        state.fileName
    )
    ResultDialog(
        state = state,
        title = title,
        text = body,
        onShown = onShown,
        onClose = onClose,
        confirmLabel = stringResource(if (onOpenBackupRestore != null) R.string.backup_open_backup_restore else R.string.common_close),
        onConfirm = onOpenBackupRestore ?: onClose,
        dismissButton = onOpenBackupRestore?.let {
            { TextButton(onClick = onClose) { Text(stringResource(R.string.common_close)) } }
        }
    )
}

@Composable
private fun ResultDialog(
    state: BackupState,
    title: String,
    text: String,
    onShown: () -> Unit,
    onClose: () -> Unit,
    header: String? = null,
    confirmLabel: String = stringResource(R.string.common_close),
    onConfirm: () -> Unit = onClose,
    dismissButton: (@Composable () -> Unit)? = null
) {
    // A result that arrives in the background has not been seen yet, so wait for RESUMED.
    LifecycleResumeEffect(state) {
        onShown()
        onPauseOrDispose {}
    }
    TidiloAlertDialog(
        onDismissRequest = onClose,
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirmLabel) } },
        dismissButton = dismissButton,
        title = { Text(title) },
        text = {
            if (header != null) {
                Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(header, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(text)
                }
            } else {
                Text(text, Modifier.verticalScroll(rememberScrollState()))
            }
        }
    )
}
