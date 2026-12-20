package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.ui.theme.SurfaceRole

private val SelectionPanelMaxWidth = 840.dp

/** The fixed bottom panel of a selection; the caller places and animates it. */
@Composable
internal fun SelectionPanel(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    TidiloSurface(
        role = SurfaceRole.TOOLBAR, // Fixed corners: the pill of FLOATING_BAR clips the count when the panel grows.
        modifier = modifier.widthIn(max = SelectionPanelMaxWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)
    ) {
        Column(Modifier.padding(horizontal = 24.dp, vertical = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
    }
}
