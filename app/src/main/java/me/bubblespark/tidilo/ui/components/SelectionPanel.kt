package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.ui.screens.discover.contrastRatio
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

private val SelectionPanelMaxWidth = 840.dp

/**
 * What the panel's buttons, chips and icons draw with: its own ink, and a light wash of it for tonal chips. Error stays
 * red unless it cannot be told from the container, which a gray system palette makes a middle gray.
 */
internal fun selectionPanelColors(scheme: ColorScheme, container: Color, ink: Color): ColorScheme = scheme.copy(
    primary = ink, onPrimary = container,
    secondaryContainer = ink.copy(alpha = 0.12f).compositeOver(container), onSecondaryContainer = ink,
    onSurface = ink, onSurfaceVariant = ink, outlineVariant = ink.copy(alpha = 0.5f),
    error = if (contrastRatio(scheme.error, container) >= 3f) scheme.error else ink
)

/** The fixed bottom panel of a selection; the caller places and animates it. */
@Composable
internal fun SelectionPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val style = currentThemeSurfaces().resolve(SurfaceRole.SELECTION_PANEL)
    val scheme = MaterialTheme.colorScheme
    val colors = remember(scheme, style) { selectionPanelColors(scheme, style.containerColor, style.contentColor) }
    ResolvedTidiloSurface(
        style,
        modifier = modifier.widthIn(max = SelectionPanelMaxWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        MaterialTheme(colors) {
            Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}
