package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.computedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreDownloadResult
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.AiCoreStatusStore
import me.bubblespark.tidilo.data.TaggingSessionRepository
import me.bubblespark.tidilo.data.downloadAiCoreModel
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.aiCoreStatusText
import me.bubblespark.tidilo.ui.components.screenSystemInsets

internal data class AiModelSetupState(
    val checking: Boolean = false,
    val readiness: AiCoreReadiness? = null,
    val downloading: Boolean = false,
    val downloadFailed: Boolean = false
)

internal fun isAiCoreChoiceEnabled(mode: AiAnalysisMode, state: AiModelSetupState): Boolean = when {
    state.checking || state.downloading -> false
    mode == AiAnalysisMode.AICORE -> state.readiness?.isAvailable == true
    else -> state.readiness != AiCoreReadiness.Status(FeatureStatus.UNAVAILABLE) &&
        state.readiness != AiCoreReadiness.Status(FeatureStatus.DOWNLOADABLE)
}

internal fun aiModelSetupStatusText(mode: AiAnalysisMode, state: AiModelSetupState): Int = when {
    state.downloading -> R.string.ai_model_downloading
    state.downloadFailed -> R.string.ai_model_download_failed
    state.checking -> R.string.settings_ai_analysis_checking
    state.readiness == null -> if (mode == AiAnalysisMode.DISABLE) R.string.ai_model_off_hint else R.string.settings_ai_analysis_checking
    else -> aiCoreStatusText(state.readiness)
}

internal class AiModelSetupViewModel : ViewModel() {
    private val _state = MutableStateFlow(AiModelSetupState())
    val state = _state.asStateFlow()
    private val _progress = MutableStateFlow<Float?>(null)
    val progress = _progress.asStateFlow()
    private var operation: Job? = null

    /** Checks readiness on entry only when AI Analysis is already on. */
    fun initialize(mode: AiAnalysisMode, inspect: suspend () -> AiCoreReadiness) {
        if (mode == AiAnalysisMode.AICORE && operation == null) refresh(inspect)
    }

    /** Checks readiness on demand when the user selects AICore, enabling it only if ready. */
    fun selectAiCore(inspect: suspend () -> AiCoreReadiness, onEnable: () -> Unit) {
        if (operation?.isCompleted == false) return
        if (_state.value.readiness?.isAvailable == true) {
            onEnable()
            return
        }
        _state.value = AiModelSetupState(checking = true)
        operation = viewModelScope.launch {
            val readiness = inspectSafely(inspect)
            ensureActive()
            _state.value = AiModelSetupState(readiness = readiness)
            if (readiness.isAvailable) onEnable()
        }
    }

    /** Cancels any active check or download and returns the setup panel to the idle off state. */
    fun selectDisable(onDisable: () -> Unit) {
        operation?.cancel()
        operation = null
        _progress.value = null
        _state.value = AiModelSetupState()
        onDisable()
    }

    fun refresh(inspect: suspend () -> AiCoreReadiness) {
        if (operation?.isCompleted == false) return
        _state.value = AiModelSetupState(checking = true)
        operation = viewModelScope.launch {
            val readiness = inspectSafely(inspect)
            ensureActive()
            _state.value = AiModelSetupState(readiness = readiness)
        }
    }

    fun download(
        inspect: suspend () -> AiCoreReadiness,
        requestDownload: suspend ((Float?) -> Unit) -> AiCoreDownloadResult
    ) {
        if (operation?.isCompleted == false ||
            _state.value.readiness != AiCoreReadiness.Status(FeatureStatus.DOWNLOADABLE)) return
        _progress.value = null
        _state.value = AiModelSetupState(downloading = true)
        operation = viewModelScope.launch {
            val result = requestDownload { fraction -> _progress.value = fraction }
            ensureActive()
            val readiness = inspectSafely(inspect)
            ensureActive()
            // The latest SDK status takes precedence over a failed local download attempt.
            _state.value = AiModelSetupState(
                readiness = readiness,
                downloadFailed = result == AiCoreDownloadResult.FAILED &&
                    !readiness.isAvailable && readiness != AiCoreReadiness.Status(FeatureStatus.DOWNLOADING)
            )
            _progress.value = null
        }
    }

    private suspend fun inspectSafely(inspect: suspend () -> AiCoreReadiness): AiCoreReadiness = try {
        inspect()
    } catch (e: CancellationException) {
        throw e
    } catch (_: Exception) {
        AiCoreReadiness.Failed
    }
}

/** Availability restricts selection without changing the user's persisted mode unless explicitly chosen. */
@Composable
internal fun AiAnalysisScreen(
    onNavigateBack: () -> Unit,
    onNavigateToGenerateContentRequest: () -> Unit,
    modifier: Modifier = Modifier,
    checkAiCoreReadiness: suspend () -> AiCoreReadiness = { AiCoreAvailability.inspect() },
    requestDownload: suspend ((Float?) -> Unit) -> AiCoreDownloadResult = { downloadAiCoreModel(it) },
    onStartTagging: () -> Unit = {},
    taggingCountFlow: Flow<Int?>? = null,
    onNavigateToKeywordModel: (() -> Unit)? = null
) {
    val mode by AppConfig.aiAnalysisMode.collectAsStateWithLifecycle()
    val countFlow = remember(taggingCountFlow) {
        taggingCountFlow ?: TaggingSessionRepository.getInstance().observeEntryCount(
            AppConfig.aiAnalysisMode, AiCoreStatusStore.shared.status, AppConfig.isPrivateContentVisible
        )
    }
    val taggingCount by countFlow.collectAsStateWithLifecycle(initialValue = null)
    val setupModel = viewModel<AiModelSetupViewModel>()
    val modelState by setupModel.state.collectAsStateWithLifecycle()
    LaunchedEffect(setupModel) { setupModel.initialize(mode, checkAiCoreReadiness) }

    AiAnalysisContent(
        mode = mode,
        readiness = modelState.readiness,
        onNavigateBack = onNavigateBack,
        onModeChange = { selected ->
            when (selected) {
                AiAnalysisMode.DISABLE -> setupModel.selectDisable { AppConfig.setAiAnalysisMode(AiAnalysisMode.DISABLE) }
                AiAnalysisMode.AICORE -> setupModel.selectAiCore(checkAiCoreReadiness) {
                    AppConfig.setAiAnalysisMode(AiAnalysisMode.AICORE)
                }
            }
        },
        onNavigateToParameters = onNavigateToGenerateContentRequest,
        modifier = modifier,
        checking = modelState.checking,
        downloading = modelState.downloading,
        downloadProgress = setupModel.progress,
        downloadFailed = modelState.downloadFailed,
        onRefresh = { setupModel.refresh(checkAiCoreReadiness) },
        onDownload = { setupModel.download(checkAiCoreReadiness, requestDownload) },
        taggingCount = taggingCount,
        onStartTagging = onStartTagging,
        onNavigateToKeywordModel = onNavigateToKeywordModel
    )
}

@Composable
internal fun AiAnalysisContent(
    mode: AiAnalysisMode,
    readiness: AiCoreReadiness?,
    onNavigateBack: () -> Unit,
    onModeChange: (AiAnalysisMode) -> Unit,
    onNavigateToParameters: () -> Unit,
    modifier: Modifier = Modifier,
    checking: Boolean = false,
    downloading: Boolean = false,
    downloadProgress: StateFlow<Float?>? = null,
    downloadFailed: Boolean = false,
    onRefresh: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    taggingCount: Int? = null,
    onStartTagging: () -> Unit = {},
    /** Null on a phone that cannot run the keyword model. */
    onNavigateToKeywordModel: (() -> Unit)? = null
) {
    val setupState = AiModelSetupState(checking, readiness, downloading, downloadFailed)
    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), modifier = modifier, header = {
        TidiloPageHeader(title = stringResource(R.string.settings_ai_analysis_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)
            .padding(bottom = 32.dp)) {
            SettingsSectionTitle(stringResource(R.string.settings_ai_analysis_using_model_title))
            AiModelChoices(mode, setupState, onModeChange)
            Spacer(Modifier.height(20.dp))
            AiModelSetup(mode, setupState, downloadProgress, onRefresh, onDownload)
            // Shown only while AI is ready (mode AICORE and the remembered status AVAILABLE).
            if (taggingCount != null) {
                Spacer(Modifier.height(20.dp))
                SettingsSectionTitle(stringResource(R.string.tagging_title))
                SettingsGroup {
                    SettingsNavigationRow(
                        title = stringResource(R.string.settings_tagging_title),
                        subtitle = stringResource(if (taggingCount > 0) R.string.settings_tagging_subtitle else R.string.settings_tagging_none),
                        icon = ImageVector.vectorResource(R.drawable.ic_auto_awesome),
                        onClick = onStartTagging,
                        enabled = taggingCount > 0
                    )
                }
            }
            val motion = MaterialTheme.motionScheme
            // The exit uses effects specs so a spatial spring cannot overshoot the collapse past zero height.
            AnimatedVisibility(visible = mode == AiAnalysisMode.AICORE,
                enter = slideInVertically(motion.defaultSpatialSpec()) { -it / 3 } +
                    fadeIn(motion.defaultEffectsSpec()) +
                    expandVertically(motion.defaultSpatialSpec()),
                exit = slideOutVertically(motion.defaultEffectsSpec()) { -it / 3 } +
                    fadeOut(motion.defaultEffectsSpec()) +
                    shrinkVertically(motion.defaultEffectsSpec())) {
                Column {
                    Spacer(Modifier.height(20.dp))
                    SettingsSectionTitle(stringResource(R.string.settings_section_aicore_parameters))
                    SettingsGroup {
                        SettingsNavigationRow(stringResource(R.string.settings_generate_content_title),
                            stringResource(R.string.settings_generate_content_subtitle), ImageVector.vectorResource(R.drawable.ic_tune), onNavigateToParameters)
                    }
                }
            }
            // Needs no AICore, so it is here in every mode and status, below everything about AICore.
            if (onNavigateToKeywordModel != null) {
                Spacer(Modifier.height(20.dp))
                SettingsSectionTitle(stringResource(R.string.keyword_model_title))
                SettingsGroup {
                    SettingsNavigationRow(stringResource(R.string.keyword_model_manage), stringResource(R.string.keyword_model_entry_text),
                        ImageVector.vectorResource(R.drawable.ic_sell), onNavigateToKeywordModel)
                }
            }
        }
    }
}

@Composable
private fun AiModelChoices(mode: AiAnalysisMode, state: AiModelSetupState, onModeChange: (AiAnalysisMode) -> Unit) {
    SettingsGroup(Modifier.selectableGroup()) {
        SettingsRadioRow(stringResource(R.string.settings_ai_analysis_aicore), mode == AiAnalysisMode.AICORE,
            onClick = { onModeChange(AiAnalysisMode.AICORE) }, enabled = isAiCoreChoiceEnabled(mode, state),
            subtitle = stringResource(R.string.settings_ai_analysis_aicore_desc))
        SettingsDivider()
        SettingsRadioRow(stringResource(R.string.settings_ai_analysis_disable), mode == AiAnalysisMode.DISABLE,
            onClick = { onModeChange(AiAnalysisMode.DISABLE) }, subtitle = stringResource(R.string.settings_ai_analysis_disable_desc))
    }
}

@Composable
private fun AiModelSetup(
    mode: AiAnalysisMode,
    state: AiModelSetupState,
    progress: StateFlow<Float?>?,
    onRefresh: (() -> Unit)?,
    onDownload: (() -> Unit)?
) {
    SettingsSectionTitle(stringResource(R.string.ai_model_status_title))
    val status = aiModelSetupStatusText(mode, state)
    SettingsGroup {
        Column(
            Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Text(
                stringResource(status),
                modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                style = MaterialTheme.typography.bodyMedium
            )
            if (state.downloading) {
                DownloadProgress(progress)
            } else if (state.readiness == AiCoreReadiness.Status(FeatureStatus.DOWNLOADING)) {
                LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (!state.checking && !state.downloading &&
                state.readiness == AiCoreReadiness.Status(FeatureStatus.DOWNLOADABLE) && onDownload != null) {
                Button(onClick = onDownload) {
                    Text(stringResource(if (state.downloadFailed) R.string.common_retry else R.string.ai_model_download))
                }
            }
            if (mode == AiAnalysisMode.AICORE && !state.checking && !state.downloading &&
                state.readiness != null && onRefresh != null) {
                TextButton(onClick = onRefresh) { Text(stringResource(R.string.ai_model_check_again)) }
            }
        }
    }
}

@Composable
private fun DownloadProgress(progress: StateFlow<Float?>?) {
    val observed = progress?.collectAsStateWithLifecycle()
    val hasProgress by remember(observed) {
        computedStateOf { observed?.value != null }
    }
    if (hasProgress) LinearProgressIndicator(progress = { observed?.value ?: 0f }, modifier = Modifier.fillMaxWidth())
    else LinearProgressIndicator(Modifier.fillMaxWidth())
}
