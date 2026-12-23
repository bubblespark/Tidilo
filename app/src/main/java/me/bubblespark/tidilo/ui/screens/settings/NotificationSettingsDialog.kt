package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.components.TidiloAlertDialog
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/** Settings > Notification: the sharing animation, and the way to the notification settings of the system. */
@Composable
internal fun NotificationSettingsDialog(
    animationEnabled: Boolean,
    onAnimationChange: (Boolean) -> Unit,
    onOpenSystemSettings: () -> Unit,
    onDismiss: () -> Unit
) {
    // The dialog window has the context of the Activity; its text follows the language of the screen.
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val localized: @Composable (@Composable () -> Unit) -> Unit = { content ->
        CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides configuration, content = content)
    }
    TidiloAlertDialog(
        onDismissRequest = onDismiss,
        shape = currentThemeSurfaces().resolve(SurfaceRole.DIALOG).shape,
        title = { localized { Text(stringResource(R.string.settings_notification_title), fontWeight = FontWeight.Bold) } },
        text = {
            localized {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState())) {
                    Row(
                        Modifier.fillMaxWidth()
                            .toggleable(animationEnabled, role = Role.Switch, onValueChange = onAnimationChange)
                            .padding(vertical = 12.dp, horizontal = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(stringResource(R.string.settings_share_animation), style = MaterialTheme.typography.bodyLarge)
                            Text(stringResource(R.string.settings_share_animation_description),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(12.dp))
                        Switch(checked = animationEnabled, onCheckedChange = null)
                    }
                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(onOpenSystemSettings, Modifier.fillMaxWidth()) {
                        Icon(Icons.AutoMirrored.Filled.OpenInNew, contentDescription = null, Modifier.size(ButtonDefaults.IconSize))
                        Spacer(Modifier.width(ButtonDefaults.IconSpacing))
                        Text(stringResource(R.string.settings_notification_open_system))
                    }
                }
            }
        },
        confirmButton = { localized { TextButton(onDismiss) { Text(stringResource(R.string.common_close)) } } }
    )
}
