package me.bubblespark.tidilo.ui.screens.settings

import android.text.format.Formatter
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelConnection
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelDownload
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelFailure
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelState
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelStore
import me.bubblespark.tidilo.data.keywordmodel.KeywordRunCard
import me.bubblespark.tidilo.data.keywordmodel.KeywordTaggingJob
import me.bubblespark.tidilo.data.keywordmodel.StoredKeywordRuns
import me.bubblespark.tidilo.data.licenses.KEYWORD_MODEL_LICENSE
import me.bubblespark.tidilo.ui.components.KeywordRunCardContent
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.screens.licenses.LicenseSheet

/** Settings > AI Analysis > Manage model. */
@Composable
internal fun KeywordModelScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current.applicationContext
    val viewModel = viewModel {
        KeywordModelViewModel(
            openStore = { KeywordModelStore.getInstance(context) },
            job = KeywordModelDownload.observe(context),
            startJob = { KeywordModelDownload.start(context, it) },
            stopJob = { KeywordModelDownload.stop(context) },
            dismissed = AppConfig.dismissedKeywordModelFailure,
            dismiss = AppConfig::dismissKeywordModelFailure,
            enableTagging = { AppConfig.setKeywordTaggingSwitch(true) },
            stopTagging = { KeywordTaggingJob.stop(context) },
            startTagging = { KeywordTaggingJob.startIfWaiting(context) },
            runs = StoredKeywordRuns.create(context)
        )
    }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val runCard by viewModel.runCard.collectAsStateWithLifecycle()
    val taggingSwitch by AppConfig.keywordTaggingSwitch.collectAsStateWithLifecycle()
    LifecycleStartEffect(Unit) {
        KeywordModelDownload.isScreenOpen = true
        onStopOrDispose { KeywordModelDownload.isScreenOpen = false }
    }
    KeywordModelContent(
        state = state,
        taggingSwitch = taggingSwitch,
        runCard = runCard,
        isMetered = { KeywordModelDownload.connection(context) == KeywordModelConnection.METERED },
        onNavigateBack = onNavigateBack,
        onTaggingChange = AppConfig::setKeywordTaggingSwitch,
        onDownload = viewModel::download,
        onStop = viewModel::stop,
        onDeletePartial = viewModel::deletePartial,
        onDeleteModel = viewModel::deleteModel,
        onUseAnyway = viewModel::useUndecided,
        onStartRun = viewModel::startRun,
        onStopRun = viewModel::stopRun,
        onCloseRun = viewModel::closeRun
    )
}

private enum class KeywordModelDialog { METERED, DELETE, LICENSE }

@Composable
internal fun KeywordModelContent(
    state: KeywordModelUiState?,
    taggingSwitch: Boolean,
    runCard: KeywordRunCard?,
    isMetered: () -> Boolean,
    onNavigateBack: () -> Unit,
    onTaggingChange: (Boolean) -> Unit,
    onDownload: (allowMetered: Boolean) -> Unit,
    onStop: () -> Unit,
    onDeletePartial: () -> Unit,
    onDeleteModel: () -> Unit,
    onUseAnyway: () -> Unit,
    onStartRun: () -> Unit,
    onStopRun: () -> Unit,
    onCloseRun: (KeywordRunCard) -> Unit
) {
    var dialog by rememberSaveable { mutableStateOf<KeywordModelDialog?>(null) }
    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), header = {
        TidiloPageHeader(title = stringResource(R.string.keyword_model_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)
            .padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            if (state != null) {
                val status = stringResource(state.card?.let { cardTitle(it, state.model) } ?: R.string.keyword_model_ready)
                // TalkBack reads a changed pane title, also when the card goes away. It never reads the progress.
                Column(Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth().semantics { paneTitle = status },
                    verticalArrangement = Arrangement.spacedBy(20.dp)) {
                    if (state.card != null) SettingsGroup {
                        StatusCard(state, state.card, taggingSwitch, onStop, onDeletePartial, onUseAnyway,
                            onDownloadMetered = { onDownload(true) },
                            onDownload = { if (isMetered()) dialog = KeywordModelDialog.METERED else onDownload(false) })
                    }
                    if (state.number != null) {
                        SettingsGroup {
                            SettingsSwitchRow(stringResource(R.string.keyword_model_intro_title),
                                stringResource(R.string.keyword_model_switch_text), taggingSwitch, onTaggingChange)
                        }
                        if (runCard != null) SettingsGroup {
                            KeywordRunCardContent(runCard, onStartRun, onStopRun, onCloseRun, onOpenModel = null)
                        }
                        Column {
                            SettingsSectionTitle(stringResource(R.string.keyword_model_on_device))
                            SettingsGroup {
                                Row(Modifier.fillMaxWidth().padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
                                    SettingsIcon(ImageVector.vectorResource(R.drawable.ic_memory))
                                    Spacer(Modifier.width(16.dp))
                                    SettingsRowText(stringResource(R.string.keyword_model_number, state.number), keywordModelSize(state.bytes))
                                }
                                SettingsDivider()
                                DeleteRow(enabled = !state.card.isDownload(), onClick = { dialog = KeywordModelDialog.DELETE })
                            }
                        }
                    }
                    SettingsGroup {
                        SettingsNavigationRow(stringResource(R.string.keyword_model_license), subtitle = null, icon = null,
                            onClick = { dialog = KeywordModelDialog.LICENSE })
                    }
                }
            }
        }
    }

    if (state != null) when (dialog) {
        KeywordModelDialog.METERED -> TidiloAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.keyword_model_metered_title)) },
            text = { Text(stringResource(R.string.keyword_model_metered_text, keywordModelSize(state.missingBytes))) },
            dismissButton = {
                TextButton({ dialog = null; onDownload(false) }) { Text(stringResource(R.string.keyword_model_metered_wait)) }
            },
            confirmButton = {
                TextButton({ dialog = null; onDownload(true) }) { Text(stringResource(R.string.keyword_model_metered_download)) }
            }
        )
        KeywordModelDialog.DELETE -> TidiloAlertDialog(
            onDismissRequest = { dialog = null },
            title = { Text(stringResource(R.string.keyword_model_delete_title)) },
            text = { Text(stringResource(R.string.keyword_model_delete_text, keywordModelSize(state.bytes))) },
            dismissButton = { TextButton({ dialog = null }) { Text(stringResource(R.string.common_cancel)) } },
            confirmButton = {
                TextButton({ dialog = null; onDeleteModel() },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) {
                    Text(stringResource(R.string.common_delete))
                }
            }
        )
        KeywordModelDialog.LICENSE -> LicenseSheet(KEYWORD_MODEL_LICENSE, onClosed = { dialog = null })
        null -> Unit
    }
}

private fun KeywordModelCard?.isDownload() = when (this) {
    is KeywordModelCard.Waiting, is KeywordModelCard.Retrying, is KeywordModelCard.Downloading, KeywordModelCard.Checking -> true
    KeywordModelCard.Offer, is KeywordModelCard.Stopped, is KeywordModelCard.Failed, is KeywordModelCard.Undecided, null -> false
}

@StringRes
private fun cardTitle(card: KeywordModelCard, model: KeywordModelState): Int = when (card) {
    KeywordModelCard.Offer -> when (model) {
        KeywordModelState.UPDATE_OFFERED -> R.string.keyword_model_update_offered
        KeywordModelState.UPDATE_NEEDED -> R.string.keyword_model_update_needed
        KeywordModelState.NOT_LOADABLE -> R.string.keyword_model_not_loadable
        KeywordModelState.NOT_DOWNLOADED, KeywordModelState.UP_TO_DATE -> R.string.keyword_model_intro_title
    }
    is KeywordModelCard.Waiting ->
        if (card.unmetered) R.string.keyword_model_waiting_wifi else R.string.keyword_model_waiting_network
    is KeywordModelCard.Retrying -> R.string.keyword_model_retrying
    is KeywordModelCard.Downloading -> R.string.keyword_model_downloading
    KeywordModelCard.Checking -> R.string.keyword_model_checking
    is KeywordModelCard.Stopped -> R.string.keyword_model_stopped
    is KeywordModelCard.Failed ->
        if (card.reason == KeywordModelFailure.NO_SPACE) R.string.keyword_model_no_space else R.string.keyword_model_broken
    is KeywordModelCard.Undecided -> R.string.keyword_model_undecided
}

@Composable
private fun cardText(card: KeywordModelCard, state: KeywordModelUiState): String? = when (card) {
    KeywordModelCard.Offer -> when (state.model) {
        KeywordModelState.UPDATE_OFFERED -> stringResource(R.string.keyword_model_update_offered_text)
        KeywordModelState.UPDATE_NEEDED, KeywordModelState.NOT_LOADABLE -> null
        KeywordModelState.NOT_DOWNLOADED, KeywordModelState.UP_TO_DATE -> stringResource(R.string.keyword_model_intro_text)
    }
    is KeywordModelCard.Waiting -> stringResource(
        if (card.unmetered) R.string.keyword_model_waiting_wifi_text else R.string.keyword_model_waiting_network_text)
    is KeywordModelCard.Retrying -> stringResource(R.string.keyword_model_retrying_text)
    is KeywordModelCard.Downloading, KeywordModelCard.Checking -> null
    is KeywordModelCard.Stopped -> stringResource(R.string.keyword_model_stopped_text, keywordModelSize(card.bytes), keywordModelSize(state.totalBytes))
    is KeywordModelCard.Failed -> when (card.reason) {
        KeywordModelFailure.NO_SPACE -> stringResource(R.string.keyword_model_no_space_text, keywordModelSize(state.missingBytes))
        KeywordModelFailure.BROKEN_FILE -> stringResource(R.string.keyword_model_broken_text)
        KeywordModelFailure.NOT_LOADABLE -> stringResource(R.string.keyword_model_rejected_text)
    }
    is KeywordModelCard.Undecided -> stringResource(R.string.keyword_model_undecided_text, confidenceText(card.confidence))
}

/** Why no page gets keywords at the moment. The second sentence would be wrong while the switch is off. */
@Composable
private fun pausedText(model: KeywordModelState, taggingSwitch: Boolean): String? {
    val (now, later) = when (model) {
        KeywordModelState.UPDATE_NEEDED -> R.string.keyword_model_paused_update to R.string.keyword_model_paused_update_later
        KeywordModelState.NOT_LOADABLE -> R.string.keyword_model_paused_reload to R.string.keyword_model_paused_reload_later
        else -> return null
    }
    return if (taggingSwitch) stringResource(now) + "\n" + stringResource(later) else stringResource(now)
}

@Composable
private fun StatusCard(
    state: KeywordModelUiState,
    card: KeywordModelCard,
    taggingSwitch: Boolean,
    onStop: () -> Unit,
    onDeletePartial: () -> Unit,
    onUseAnyway: () -> Unit,
    onDownloadMetered: () -> Unit,
    onDownload: () -> Unit
) {
    val isError = card is KeywordModelCard.Failed || card == KeywordModelCard.Offer && state.model == KeywordModelState.NOT_LOADABLE
    Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(cardTitle(card, state.model)), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
        val received = when (card) {
            is KeywordModelCard.Downloading -> card.bytes
            is KeywordModelCard.Waiting -> card.bytes.takeIf { it > 0 }
            is KeywordModelCard.Retrying -> card.bytes.takeIf { it > 0 }
            else -> null
        }
        // The model that cannot be loaded was already downloaded again, so "until you download it again" would be wrong.
        val paused = if (card is KeywordModelCard.Undecided && state.model == KeywordModelState.NOT_LOADABLE) null
            else pausedText(state.model, taggingSwitch)
        val texts = listOfNotNull(cardText(card, state), paused,
            received?.let { stringResource(R.string.keyword_model_progress, keywordModelSize(it), keywordModelSize(state.totalBytes)) })
        for (text in texts) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (card is KeywordModelCard.Downloading) {
            LinearWavyProgressIndicator(progress = { card.bytes.toFloat() / state.totalBytes }, modifier = Modifier.fillMaxWidth())
        } else if (card == KeywordModelCard.Checking) {
            LinearWavyProgressIndicator(Modifier.fillMaxWidth())
        }
        Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            when (card) {
                KeywordModelCard.Offer -> Button(onDownload, Modifier.fillMaxWidth()) {
                    Text(stringResource(when (state.model) {
                        KeywordModelState.UPDATE_OFFERED, KeywordModelState.UPDATE_NEEDED -> R.string.keyword_model_update
                        KeywordModelState.NOT_LOADABLE -> R.string.keyword_model_download_again
                        KeywordModelState.NOT_DOWNLOADED, KeywordModelState.UP_TO_DATE -> R.string.keyword_model_download
                    }, keywordModelSize(state.totalBytes)))
                }
                is KeywordModelCard.Stopped -> Button(onDownload, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.keyword_model_resume))
                }
                is KeywordModelCard.Failed -> Button(onDownload, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.keyword_model_try_again))
                }
                is KeywordModelCard.Waiting -> if (card.unmetered) FilledTonalButton(onDownloadMetered, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.keyword_model_use_mobile))
                }
                is KeywordModelCard.Undecided -> {
                    Button(onUseAnyway, Modifier.fillMaxWidth()) { Text(stringResource(R.string.keyword_model_use_anyway)) }
                    OutlinedButton(onDeletePartial, Modifier.fillMaxWidth()) {
                        Text(stringResource(R.string.keyword_model_delete_unused))
                    }
                }
                is KeywordModelCard.Retrying, is KeywordModelCard.Downloading, KeywordModelCard.Checking -> Unit
            }
            if (card.isDownload()) OutlinedButton(onStop, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.keyword_model_stop))
            }
            if (card is KeywordModelCard.Stopped || card is KeywordModelCard.Failed && card.bytes > 0) {
                OutlinedButton(onDeletePartial, Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.keyword_model_delete_partial))
                }
            }
        }
    }
}

@Composable
private fun DeleteRow(enabled: Boolean, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .alpha(if (enabled) 1f else 0.38f).padding(20.dp), verticalAlignment = Alignment.CenterVertically) {
        // As wide as the icon plate of the row above.
        Box(Modifier.size(40.dp), contentAlignment = Alignment.Center) {
            Icon(ImageVector.vectorResource(R.drawable.ic_delete), contentDescription = null, tint = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.width(16.dp))
        Text(stringResource(R.string.keyword_model_delete), style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.error)
    }
}

/** Decimal, like the size of the release: 49 MB on every screen. */
@Composable
internal fun keywordModelSize(bytes: Long): String = Formatter.formatShortFileSize(LocalContext.current, bytes)
