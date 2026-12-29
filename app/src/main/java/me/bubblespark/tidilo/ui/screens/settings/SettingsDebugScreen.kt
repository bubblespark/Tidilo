package me.bubblespark.tidilo.ui.screens.settings

import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.themeCorner
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold

import android.content.ClipData
import android.content.Context
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.toClipEntry
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.mlkit.genai.common.FeatureStatus
import kotlinx.coroutines.flow.Flow
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.data.AiCoreAvailability
import me.bubblespark.tidilo.data.AiCoreReadiness
import me.bubblespark.tidilo.data.EntityMergeRepository
import me.bubblespark.tidilo.data.VocabularyHealth
import me.bubblespark.tidilo.data.VocabularyHealthFormatter
import me.bubblespark.tidilo.data.db.AppDatabase
import me.bubblespark.tidilo.data.debug.CrashLogEntry
import me.bubblespark.tidilo.data.debug.CrashLogManager
import me.bubblespark.tidilo.data.observeVocabularyHealth
import me.bubblespark.tidilo.ui.screens.debug.DebugPromptTester
import me.bubblespark.tidilo.ui.screens.debug.GenAiTestState
import me.bubblespark.tidilo.ui.screens.debug.WebParserTestSection
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import androidx.core.content.edit
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.Switch
import androidx.compose.foundation.layout.heightIn
import me.bubblespark.tidilo.data.KEY_USE_PREFIX_CACHING
import me.bubblespark.tidilo.data.TAGGING_PREFS_NAME

@Composable
internal fun SettingsDebugScreen(
    onNavigateBack: () -> Unit,
    modifier: Modifier = Modifier,
    checkAiCoreReadiness: suspend () -> AiCoreReadiness = { AiCoreAvailability.inspect() },
    vocabularyHealthFlow: Flow<VocabularyHealth>? = null
) {
    val context = LocalContext.current
    val appContext = remember(context) { context.applicationContext ?: context }
    val coroutineScope = rememberCoroutineScope()
    val clipboard = LocalClipboard.current
    val applicationInfo = context.applicationInfo
    val aiMode by AppConfig.aiAnalysisMode.collectAsStateWithLifecycle()
    val aiEnabled = aiMode == AiAnalysisMode.AICORE
    var readiness by remember { mutableStateOf<AiCoreReadiness?>(null) }
    var statusRequest by remember { mutableIntStateOf(0) }
    val currentCheck by rememberUpdatedState(checkAiCoreReadiness)
    LaunchedEffect(aiMode, statusRequest) {
        readiness = null
        if (aiMode == AiAnalysisMode.AICORE) readiness = currentCheck()
    }
    val resolvedHealthFlow = remember(vocabularyHealthFlow, appContext) {
        vocabularyHealthFlow ?: observeVocabularyHealth(
            AppDatabase.getInstance(appContext).discoverDao(),
            AppConfig.isPrivateContentVisible
        ) { showPrivate -> EntityMergeRepository.getInstance(appContext).suggestions(showPrivate).size }
    }
    val vocabularyHealth by resolvedHealthFlow.collectAsStateWithLifecycle(initialValue = null)
    var genAiState by remember { mutableStateOf<GenAiTestState>(GenAiTestState.Idle) }
    var crashLogs by remember { mutableStateOf<List<CrashLogEntry>>(emptyList()) }
    LaunchedEffect(Unit) {
        crashLogs = withContext(Dispatchers.IO) { CrashLogManager.getCrashLogs(context) }
    }
    var selectedLog by remember { mutableStateOf<CrashLogEntry?>(null) }
    var showClearConfirmDialog by remember { mutableStateOf(false) }

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), avoidIme = true,
        modifier = modifier,
        // Top Header
        header = {
            TidiloPageHeader(
                title = stringResource(R.string.settings_debug_title),
                onNavigateBack = onNavigateBack,
                subtitle = {
                    Text(
                        text = stringResource(R.string.settings_debug_subtitle),
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.tertiary,
                        maxLines = 1,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                    )
                }
            )
        }
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()

                .verticalScroll(rememberScrollState())
                .padding(contentPadding)
        ) {
            // Device & SDK Info Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = themeCorner(ThemeCorner.PROMINENT_CARD),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_phone_android),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.debug_device_sdk_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    InfoRow(
                        label = stringResource(R.string.debug_device_model),
                        value = "${Build.MANUFACTURER} ${Build.MODEL}"
                    )
                    InfoRow(
                        label = stringResource(R.string.debug_android_os),
                        value = stringResource(R.string.debug_android_os_value, Build.VERSION.RELEASE, Build.VERSION.SDK_INT)
                    )
                    InfoRow(
                        label = stringResource(R.string.debug_app_min_sdk),
                        value = stringResource(R.string.debug_api_level, applicationInfo.minSdkVersion)
                    )
                    InfoRow(
                        label = stringResource(R.string.debug_app_target_sdk),
                        value = stringResource(R.string.debug_api_level, applicationInfo.targetSdkVersion)
                    )
                    InfoRow(
                        label = stringResource(R.string.debug_app_compile_sdk),
                        value = if (applicationInfo.compileSdkVersion > 0) {
                            stringResource(R.string.debug_api_level, applicationInfo.compileSdkVersion)
                        } else {
                            stringResource(R.string.debug_sdk_unspecified)
                        }
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // Gemini Nano / AICore Status Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = themeCorner(ThemeCorner.PROMINENT_CARD),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_memory),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.tertiary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.debug_aicore_status_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    val result = readiness
                    InfoRow(
                        label = stringResource(R.string.debug_prompt_api_readiness),
                        value = stringResource(if (!aiEnabled) R.string.ai_analysis_off_state else when (result) {
                            null -> R.string.settings_ai_analysis_checking
                            AiCoreReadiness.Failed -> R.string.settings_ai_analysis_check_failed
                            is AiCoreReadiness.Status -> when (result.code) {
                                FeatureStatus.AVAILABLE -> R.string.debug_prompt_api_ready
                                FeatureStatus.DOWNLOADABLE -> R.string.debug_prompt_api_download_required
                                FeatureStatus.DOWNLOADING -> R.string.debug_prompt_api_downloading
                                FeatureStatus.UNAVAILABLE -> R.string.settings_ai_analysis_unavailable
                                else -> R.string.debug_prompt_api_unknown_status
                            }
                        })
                    )
                    if (aiEnabled && result is AiCoreReadiness.Status) {
                        InfoRow(
                            label = stringResource(R.string.debug_prompt_api_status_code),
                            value = result.code.toString()
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            if (aiEnabled && readiness != null) {
                                readiness = null
                                statusRequest++
                            }
                        },
                        enabled = aiEnabled && result != null,
                        shape = themeCorner(ThemeCorner.FIELD)
                    ) {
                        Icon(ImageVector.vectorResource(R.drawable.ic_refresh), contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.debug_prompt_api_check_status))
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // ML Kit GenAI Prompt API Diagnostic & Test Card
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = themeCorner(ThemeCorner.PROMINENT_CARD),
                colors = CardDefaults.cardColors(
                    containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Column(modifier = Modifier.padding(20.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_auto_awesome),
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.debug_mlkit_genai_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Button(
                        onClick = {
                            if (!aiEnabled) return@Button
                            coroutineScope.launch {
                                genAiState = GenAiTestState.Loading("Running on-device inference via AICore...")
                                try {
                                    val currentConfig = DebugPromptTester.loadCurrentConfig(context)
                                    val (output, latency) = DebugPromptTester.testGenerateContent(
                                        prompt = "Reply with 'Hello from Gemini Nano!' in English.",
                                        config = currentConfig
                                    )
                                    genAiState = GenAiTestState.InferenceResult(output, latency)
                                } catch (e: Exception) {
                                    genAiState = GenAiTestState.Error(
                                        errorMessage = e.message ?: "Unknown inference error",
                                        cause = e
                                    )
                                }
                            }
                        },
                        enabled = aiEnabled && genAiState !is GenAiTestState.Loading,
                        shape = themeCorner(ThemeCorner.FIELD),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary
                        )
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_play_arrow_filled),
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(stringResource(R.string.debug_prompt_api_run_test))
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    // Inference Result Area
                    when (val state = genAiState) {
                        is GenAiTestState.Idle -> {
                            Text(
                                text = stringResource(
                                    if (aiEnabled) R.string.debug_prompt_api_test_hint else R.string.debug_prompt_api_off_hint
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        is GenAiTestState.Loading -> {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.padding(vertical = 8.dp)
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(modifier = Modifier.width(10.dp))
                                Text(
                                    text = state.message,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.primary
                                )
                            }
                        }
                        is GenAiTestState.InferenceResult -> {
                            Surface(
                                shape = themeCorner(ThemeCorner.FIELD),
                                color = MaterialTheme.colorScheme.primaryContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "AICore Response (${state.latencyMs} ms):",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = state.responseText,
                                        style = MaterialTheme.typography.bodyMedium,
                                        fontWeight = FontWeight.Medium,
                                        color = MaterialTheme.colorScheme.onPrimaryContainer
                                    )
                                }
                            }
                        }
                        is GenAiTestState.Error -> {
                            Surface(
                                shape = themeCorner(ThemeCorner.FIELD),
                                color = MaterialTheme.colorScheme.errorContainer,
                                modifier = Modifier.fillMaxWidth()
                            ) {
                                Column(modifier = Modifier.padding(12.dp)) {
                                    Text(
                                        text = "Error:",
                                        style = MaterialTheme.typography.labelSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                    Spacer(modifier = Modifier.height(4.dp))
                                    Text(
                                        text = state.errorMessage,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onErrorContainer
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // URL Web Parser & Inspector Section
            WebParserTestSection()

            Spacer(modifier = Modifier.height(16.dp))

            VocabularyHealthCard(health = vocabularyHealth)

            VerificationLibraryDebugSection()

            Spacer(modifier = Modifier.height(16.dp))

            TaggingPrefixCachingSwitch()

            Spacer(modifier = Modifier.height(16.dp))

            // Crash Logs Section
            CrashLogsSection(
                crashLogs = crashLogs,
                onLogClick = { selectedLog = it },
                onClearClick = { showClearConfirmDialog = true }
            )

            Spacer(modifier = Modifier.height(40.dp))
        }
    }

    if (showClearConfirmDialog) {
        TidiloAlertDialog(
            containerColor = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).containerColor,
            shape = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).shape,
            onDismissRequest = { showClearConfirmDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.debug_crash_logs_clear_confirm_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.debug_crash_logs_clear_confirm_message),
                    style = MaterialTheme.typography.bodyMedium
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        coroutineScope.launch(Dispatchers.IO) {
                            CrashLogManager.clearLogs(context)
                            val updated = CrashLogManager.getCrashLogs(context)
                            withContext(Dispatchers.Main) {
                                crashLogs = updated
                                showClearConfirmDialog = false
                            }
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.debug_crash_logs_clear),
                        color = MaterialTheme.colorScheme.error,
                        fontWeight = FontWeight.Bold
                    )
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { showClearConfirmDialog = false }
                ) {
                    Text(stringResource(R.string.common_cancel))
                }
            }
        )
    }

    selectedLog?.let { entry ->
        CrashLogDetailsDialog(
            entry = entry,
            onDismiss = { selectedLog = null },
            onCopy = {
                val formatted = CrashLogUiFormatter.formatForClipboard(entry)
                coroutineScope.launch {
                    clipboard.setClipEntry(ClipData.newPlainText("Crash Log", formatted).toClipEntry())
                }
            }
        )
    }
}

@Composable
internal fun CrashLogDetailsDialog(
    entry: CrashLogEntry,
    onDismiss: () -> Unit,
    onCopy: () -> Unit,
    modifier: Modifier = Modifier
) {
    TidiloAlertDialog(
            containerColor = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).containerColor,
            shape = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).shape,
        onDismissRequest = onDismiss,
        modifier = modifier,
        title = {
            Text(
                text = entry.exceptionClass.substringAfterLast('.'),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold
            )
        },
        text = {
            CrashLogDetailsContent(entry)
        },
        confirmButton = {
            TextButton(onClick = onCopy) {
                Text(stringResource(R.string.debug_crash_logs_copy))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.debug_crash_logs_close))
            }
        }
    )
}

@Composable
internal fun CrashLogDetailsContent(
    entry: CrashLogEntry,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = entry.exceptionClass,
            style = MaterialTheme.typography.labelSmall,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = "App: ${entry.appVersion} | ${entry.deviceModel} (${entry.osVersion})",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = CrashLogUiFormatter.formatTimestamp(entry.timestamp),
            style = MaterialTheme.typography.labelMedium,
            fontWeight = FontWeight.Medium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Text(
            text = stringResource(R.string.debug_crash_logs_thread, entry.threadName),
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.secondary
        )
        if (!entry.message.isNullOrBlank()) {
            Spacer(modifier = Modifier.height(8.dp))
            Text(
                text = entry.message,
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.Medium,
                color = MaterialTheme.colorScheme.error
            )
        }
        Spacer(modifier = Modifier.height(12.dp))
        Surface(
            shape = themeCorner(ThemeCorner.SMALL),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.5f),
            modifier = Modifier.fillMaxWidth()
        ) {
            Text(
                text = entry.stackTrace,
                style = MaterialTheme.typography.bodySmall,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(10.dp)
            )
        }
    }
}

@Composable
internal fun CrashLogsSection(
    crashLogs: List<CrashLogEntry>,
    onLogClick: (CrashLogEntry) -> Unit,
    onClearClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = themeCorner(ThemeCorner.PROMINENT_CARD),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = ImageVector.vectorResource(R.drawable.ic_bug_report),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(R.string.debug_crash_logs_title),
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                if (crashLogs.isNotEmpty()) {
                    TextButton(onClick = onClearClick) {
                        Text(
                            text = stringResource(R.string.debug_crash_logs_clear),
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (crashLogs.isEmpty()) {
                Surface(
                    shape = themeCorner(ThemeCorner.FIELD),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.3f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.debug_crash_logs_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp)
                    )
                }
            } else {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    crashLogs.forEach { entry ->
                        CrashLogItemCard(
                            entry = entry,
                            onClick = { onLogClick(entry) }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun CrashLogItemCard(
    entry: CrashLogEntry,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        onClick = onClick,
        shape = themeCorner(ThemeCorner.CHIP),
        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.8f),
        tonalElevation = 1.dp,
        modifier = modifier.fillMaxWidth()
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = CrashLogUiFormatter.formatTimestamp(entry.timestamp),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary,
                    fontWeight = FontWeight.Medium
                )
                Text(
                    text = stringResource(R.string.debug_crash_logs_thread, entry.threadName),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            Spacer(modifier = Modifier.height(4.dp))

            Text(
                text = entry.exceptionClass.substringAfterLast('.'),
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = FontWeight.SemiBold,
                fontFamily = FontFamily.Monospace,
                color = MaterialTheme.colorScheme.onSurface
            )

            if (!entry.message.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = entry.message,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

object CrashLogUiFormatter {
    private val TIMESTAMP_FORMATTER = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    fun formatTimestamp(
        timestamp: Long,
        locale: Locale = Locale.getDefault(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        return TIMESTAMP_FORMATTER.withLocale(locale)
            .format(Instant.ofEpochMilli(timestamp).atZone(zoneId))
    }

    fun formatForClipboard(
        entry: CrashLogEntry,
        locale: Locale = Locale.getDefault(),
        zoneId: ZoneId = ZoneId.systemDefault()
    ): String {
        val dateStr = formatTimestamp(entry.timestamp, locale, zoneId)
        return buildString {
            appendLine("Timestamp: $dateStr")
            appendLine("App Version: ${entry.appVersion}")
            appendLine("Device: ${entry.deviceModel}")
            appendLine("OS: ${entry.osVersion}")
            appendLine("Thread: ${entry.threadName}")
            appendLine("Exception: ${entry.exceptionClass}")
            appendLine("Message: ${entry.message ?: "None"}")
            appendLine("Stack Trace:")
            append(entry.stackTrace)
        }
    }
}

/** Measurement switch: a session started after a change reads it once, so latency can be compared with and without the prefix. */
@Composable
private fun TaggingPrefixCachingSwitch() {
    val context = LocalContext.current
    val prefs = remember(context) { context.applicationContext.getSharedPreferences(TAGGING_PREFS_NAME, Context.MODE_PRIVATE) }
    var enabled by remember(prefs) { mutableStateOf(prefs.getBoolean(KEY_USE_PREFIX_CACHING, true)) }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(enabled, role = Role.Switch, onValueChange = {
            enabled = it
            prefs.edit { putBoolean(KEY_USE_PREFIX_CACHING, it) }
        }).padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(stringResource(R.string.settings_debug_tagging_prefix), style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = null)
    }
}

@Composable
internal fun VocabularyHealthCard(
    health: VocabularyHealth?,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = themeCorner(ThemeCorner.PROMINENT_CARD),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.4f),
            contentColor = MaterialTheme.colorScheme.onSurface
        )
    ) {
        Column(modifier = Modifier.padding(20.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = ImageVector.vectorResource(R.drawable.ic_sell),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.tertiary
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.debug_vocabulary_health_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (health == null) {
                Text(
                    text = stringResource(R.string.debug_vocabulary_health_loading),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            } else {
                InfoRow(
                    label = stringResource(R.string.debug_vocabulary_health_one_plus),
                    value = VocabularyHealthFormatter.formatShare(health.bookmarksWithAtLeast1Entity, health.totalBookmarks)
                )
                InfoRow(
                    label = stringResource(R.string.debug_vocabulary_health_two_plus),
                    value = VocabularyHealthFormatter.formatShare(health.bookmarksWithAtLeast2Entities, health.totalBookmarks)
                )
                InfoRow(
                    label = stringResource(R.string.debug_vocabulary_health_connections_pool),
                    value = health.connectionsPoolEntities.toString()
                )
                InfoRow(
                    label = stringResource(R.string.debug_vocabulary_health_singletons),
                    value = VocabularyHealthFormatter.formatShare(health.singletonEntities, health.totalEntities)
                )
                InfoRow(
                    label = stringResource(R.string.debug_vocabulary_health_merge_suggestions),
                    value = VocabularyHealthFormatter.formatMergeSuggestions(health.mergeSuggestions)
                )
            }
        }
    }
}

@Composable
internal fun InfoRow(label: String, value: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Text(
            text = value,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium,
            fontFamily = FontFamily.Monospace,
            color = MaterialTheme.colorScheme.onSurface
        )
    }
}
