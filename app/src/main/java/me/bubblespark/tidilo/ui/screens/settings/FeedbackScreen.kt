package me.bubblespark.tidilo.ui.screens.settings

import android.os.Build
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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.BuildConfig
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.util.currentAppLanguage

/** Settings > About Tidilo > Feedback. Shows the values of a bug report before the link hands them to GitHub. */
@Composable
fun FeedbackScreen(onNavigateBack: () -> Unit) {
    val context = LocalContext.current
    val language = currentAppLanguage()
    val appVersion = BuildConfig.VERSION_NAME
    val androidVersion = Build.VERSION.RELEASE
    val device = "${Build.MANUFACTURER} ${Build.MODEL}"

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), header = {
        TidiloPageHeader(title = stringResource(R.string.feedback_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(contentPadding)
            .padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth()) {
                SettingsGroup {
                    Row(Modifier.padding(20.dp)) {
                        SettingsIcon(ImageVector.vectorResource(R.drawable.ic_language))
                        Spacer(Modifier.width(16.dp))
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.feedback_intro_title), style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold)
                            Spacer(Modifier.height(4.dp))
                            Text(stringResource(R.string.feedback_intro_text), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
                SettingsGroup {
                    SettingsNavigationRow(stringResource(R.string.feedback_bug_title), stringResource(R.string.feedback_bug_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_bug_report),
                        onClick = { openFeedbackForm(context, bugReportUrl(language, appVersion, androidVersion, device)) },
                        endIcon = R.drawable.ic_open_in_new)
                    SettingsDivider()
                    SettingsNavigationRow(stringResource(R.string.feedback_feature_title), stringResource(R.string.feedback_feature_subtitle),
                        ImageVector.vectorResource(R.drawable.ic_lightbulb),
                        onClick = { openFeedbackForm(context, featureRequestUrl(language)) }, endIcon = R.drawable.ic_open_in_new)
                }
                Spacer(Modifier.height(24.dp))
                SettingsSectionTitle(stringResource(R.string.feedback_values_title))
                SettingsGroup {
                    FeedbackValue(stringResource(R.string.feedback_app_version), appVersion)
                    SettingsDivider()
                    FeedbackValue(stringResource(R.string.feedback_android_version), androidVersion)
                    SettingsDivider()
                    FeedbackValue(stringResource(R.string.feedback_device), device)
                }
            }
        }
    }
}

@Composable
private fun FeedbackValue(label: String, value: String) =
    SettingsRowText(label, value, Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}.padding(20.dp))
