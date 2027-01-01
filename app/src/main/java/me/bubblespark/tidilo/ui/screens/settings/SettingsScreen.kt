package me.bubblespark.tidilo.ui.screens.settings

import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import me.bubblespark.tidilo.ui.theme.LocalOverlayBlurSetting
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import android.widget.Toast
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.data.keywordmodel.KeywordModelStore
import me.bubblespark.tidilo.data.discover.DiscoverRepository
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.bubblespark.tidilo.BuildConfig
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.config.AppTheme
import me.bubblespark.tidilo.config.chooseAppLanguage
import me.bubblespark.tidilo.config.chosenAppLanguage
import me.bubblespark.tidilo.data.notifications.NotificationCoordinator
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold

/** Readable maximum width for the Settings list on expanded windows. */
internal val SettingsContentMaxWidth: Dp = 840.dp

/** Names everything that is on, whether or not it can work at the moment. */
@StringRes
internal fun aiAnalysisSummary(mode: AiAnalysisMode, taggingOn: Boolean): Int = when (mode) {
    AiAnalysisMode.AICORE -> if (taggingOn) R.string.settings_ai_analysis_both else R.string.settings_ai_analysis_aicore
    AiAnalysisMode.DISABLE -> if (taggingOn) R.string.keyword_model_title else R.string.settings_ai_analysis_disable
}

@Composable
fun SettingsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToAiAnalysis: () -> Unit,
    modifier: Modifier = Modifier,
    onNavigateToPrivateContent: () -> Unit = {},
    onNavigateToDebug: () -> Unit = {},
    onNavigateToStorage: () -> Unit = {},
    onNavigateToBackup: () -> Unit = {},
    onNavigateToRss: () -> Unit = {},
    onNavigateToKeywords: () -> Unit = {},
    onNavigateToBackground: () -> Unit = {},
    onNavigateToChangelog: () -> Unit = {},
    onNavigateToFeedback: () -> Unit = {},
    onNavigateToLicenses: () -> Unit = {},
    onResetDiscoverHistory: (suspend () -> Unit)? = null
) {
    val currentTheme by AppConfig.currentTheme.collectAsStateWithLifecycle()
    val backgroundMotion by AppConfig.backgroundMotion.collectAsStateWithLifecycle()
    val backgroundPalette by AppConfig.backgroundPalette.collectAsStateWithLifecycle()
    val blurSetting = LocalOverlayBlurSetting.current
    val aiAnalysisMode by AppConfig.aiAnalysisMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val taggingOn by remember(context) {
        flow { emitAll(KeywordModelStore.getInstance(context).taggingOn()) }.flowOn(Dispatchers.IO)
    }.collectAsStateWithLifecycle(initialValue = null)
    var chosenLanguage by remember { mutableStateOf(context.chosenAppLanguage()) }
    // Android's settings can change the choice without recreating this screen when the device has the same language.
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { chosenLanguage = context.chosenAppLanguage() }
    var showLanguageDialog by rememberSaveable { mutableStateOf(false) }
    var showThemeDialog by rememberSaveable { mutableStateOf(false) }
    var showNotificationDialog by rememberSaveable { mutableStateOf(false) }
    var showResetDialog by rememberSaveable { mutableStateOf(false) }
    val resetScope = rememberCoroutineScope()
    val resetDone = stringResource(R.string.settings_discover_reset_done)
    val dialogSurface = currentThemeSurfaces().resolve(SurfaceRole.DIALOG)

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), modifier = modifier, header = {
        TidiloPageHeader(title = stringResource(R.string.settings_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)
            .padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth()) {
                SettingsSectionTitle(stringResource(R.string.settings_section_general))
                SettingsGroup {
                    SettingsNavigationRow(stringResource(R.string.settings_language_title), languageLabel(chosenLanguage),
                        ImageVector.vectorResource(R.drawable.ic_language), onClick = { showLanguageDialog = true })
                    SettingsDivider()
                    SettingsNavigationRow(
                        title = stringResource(R.string.settings_theme_title),
                        subtitle = stringResource(currentTheme.labelRes),
                        icon = ImageVector.vectorResource(R.drawable.ic_palette),
                        onClick = { showThemeDialog = true }
                    )
                    SettingsDivider()
                    SettingsNavigationRow(
                        title = stringResource(R.string.background_title),
                        subtitle = if (backgroundMotion == BackgroundMotion.NONE) stringResource(backgroundMotion.labelRes)
                            else stringResource(R.string.background_summary, stringResource(backgroundMotion.labelRes),
                                stringResource(backgroundPalette.labelRes)),
                        icon = ImageVector.vectorResource(R.drawable.ic_wallpaper),
                        onClick = onNavigateToBackground
                    )
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.settings_notification_title),
                        stringResource(R.string.settings_notification_description), ImageVector.vectorResource(R.drawable.ic_notifications),
                        onClick = { showNotificationDialog = true })
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.settings_ai_analysis_title),
                        // Empty until it is known, because "Disable" could be wrong.
                        taggingOn?.let { stringResource(aiAnalysisSummary(aiAnalysisMode, it)) }.orEmpty(), ImageVector.vectorResource(R.drawable.ic_auto_awesome), onNavigateToAiAnalysis)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.settings_private_title),
                        stringResource(R.string.settings_private_subtitle), ImageVector.vectorResource(R.drawable.ic_lock), onNavigateToPrivateContent)
                }
                Spacer(Modifier.height(24.dp))
                SettingsSectionTitle(stringResource(R.string.settings_section_data))
                SettingsGroup {
                    SettingsNavigationRow(stringResource(R.string.summary_title), stringResource(R.string.summary_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_summarize), onNavigateToStorage)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.backup_title), stringResource(R.string.backup_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_settings_backup_restore), onNavigateToBackup)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.rss_title), stringResource(R.string.rss_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_rss_feed), onNavigateToRss)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.settings_keywords_title),
                        stringResource(R.string.settings_keywords_subtitle), ImageVector.vectorResource(R.drawable.ic_tag), onNavigateToKeywords)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.settings_discover_reset_title),
                        stringResource(R.string.settings_discover_reset_subtitle), ImageVector.vectorResource(R.drawable.ic_history),
                        onClick = { showResetDialog = true }, modifier = Modifier.testTag("discover_reset_history"))
                }
                Spacer(Modifier.height(24.dp))
                SettingsSectionTitle(stringResource(R.string.settings_section_about))
                SettingsGroup {
                    SettingsNavigationRow(stringResource(R.string.changelog_title),
                        stringResource(R.string.whats_new_version, BuildConfig.VERSION_NAME), ImageVector.vectorResource(R.drawable.ic_release_alert),
                        onNavigateToChangelog)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.feedback_title), stringResource(R.string.feedback_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_feedback), onNavigateToFeedback)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.licenses_title), subtitle = null,
                        ImageVector.vectorResource(R.drawable.ic_license), onNavigateToLicenses)
                }
                Spacer(Modifier.height(24.dp))
                SettingsSectionTitle(stringResource(R.string.settings_section_debug))
                SettingsGroup {
                    SettingsNavigationRow(stringResource(R.string.settings_debug_title), stringResource(R.string.settings_debug_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_bug_report), onNavigateToDebug)
                }
            }
        }
    }

    if (showResetDialog) {
        TidiloAlertDialog(
            containerColor = dialogSurface.containerColor,
            onDismissRequest = { showResetDialog = false },
            title = { Text(stringResource(R.string.settings_discover_reset_dialog_title), fontWeight = FontWeight.Bold) },
            text = { Text(stringResource(R.string.settings_discover_reset_dialog_body)) },
            confirmButton = {
                TextButton(onClick = {
                    showResetDialog = false
                    resetScope.launch {
                        // Clears roll back on failure; a later recompute failure leaves them applied. Neither may crash Settings.
                        val reset = try {
                            onResetDiscoverHistory?.invoke() ?: DiscoverRepository.getInstance(context).resetHistory()
                            true
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (error: Exception) {
                            android.util.Log.e("SettingsScreen", "Failed to reset rediscovery history", error)
                            false
                        }
                        if (reset) Toast.makeText(context, resetDone, Toast.LENGTH_SHORT).show()
                    }
                }) {
                    Text(stringResource(R.string.settings_discover_reset_confirm), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = {
                TextButton(onClick = { showResetDialog = false }) { Text(stringResource(R.string.common_cancel)) }
            },
            shape = dialogSurface.shape
        )
    }

    if (showLanguageDialog) {
        TidiloAlertDialog(
            containerColor = dialogSurface.containerColor,
            onDismissRequest = { showLanguageDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.settings_language_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).selectableGroup()) {
                    (listOf(null) + AppLanguage.entries).forEach { language ->
                        val isSelected = language == chosenLanguage
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = isSelected,
                                    role = Role.RadioButton,
                                    onClick = {
                                        chosenLanguage = language
                                        showLanguageDialog = false
                                        context.chooseAppLanguage(language)
                                    }
                                )
                                .padding(vertical = 12.dp, horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = isSelected,
                                onClick = null
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = languageLabel(language),
                                style = MaterialTheme.typography.bodyLarge,
                                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showLanguageDialog = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
            shape = dialogSurface.shape
        )
    }

    if (showNotificationDialog) {
        val shareAnimationEnabled by AppConfig.shareAnimationEnabled.collectAsStateWithLifecycle()
        NotificationSettingsDialog(shareAnimationEnabled, AppConfig::setShareAnimationEnabled,
            onOpenSystemSettings = {
                val intent = NotificationCoordinator.getInstance(context).settingsIntent()
                if (context !is android.app.Activity) intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(intent)
            },
            onDismiss = { showNotificationDialog = false })
    }

    if (showThemeDialog) {
        TidiloAlertDialog(
            containerColor = dialogSurface.containerColor,
            onDismissRequest = { showThemeDialog = false },
            title = {
                Text(
                    text = stringResource(R.string.settings_theme_dialog_title),
                    fontWeight = FontWeight.Bold
                )
            },
            text = {
                Column(modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Column(modifier = Modifier.selectableGroup()) {
                        AppTheme.entries.forEach { theme ->
                            val isSelected = theme == currentTheme
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .selectable(
                                        selected = isSelected,
                                        role = Role.RadioButton,
                                        onClick = {
                                            AppConfig.setTheme(theme)
                                            showThemeDialog = false
                                        }
                                    )
                                    .padding(vertical = 12.dp, horizontal = 8.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                RadioButton(
                                    selected = isSelected,
                                    onClick = null
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Text(
                                    text = stringResource(theme.labelRes),
                                    style = MaterialTheme.typography.bodyLarge,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            }
                        }
                    }
                    ThemeBlurSetting(blurSetting, AppConfig::setOverlayBlurEnabled)
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeDialog = false }) {
                    Text(stringResource(R.string.common_close))
                }
            },
            shape = dialogSurface.shape
        )
    }
}

@Composable
private fun languageLabel(language: AppLanguage?): String =
    language?.displayName ?: stringResource(R.string.settings_language_device)
