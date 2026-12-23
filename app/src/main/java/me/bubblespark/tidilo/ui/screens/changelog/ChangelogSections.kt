package me.bubblespark.tidilo.ui.screens.changelog

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.data.changelog.ChangelogEntry
import me.bubblespark.tidilo.data.changelog.ChangelogSection
import me.bubblespark.tidilo.ui.components.ResolvedTidiloSurface
import me.bubblespark.tidilo.ui.screens.settings.SettingsSectionTitle
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/** The changes of one version: each section is a heading over a group of connected entries. */
@Composable
internal fun ChangelogSections(sections: List<ChangelogSection>, modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(28.dp)) {
        sections.forEach { section ->
            Column {
                SettingsSectionTitle(section.title)
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    section.entries.forEachIndexed { index, entry ->
                        ChangelogEntryRow(entry, first = index == 0, last = index == section.entries.lastIndex)
                    }
                }
            }
        }
    }
}

@Composable
private fun ChangelogEntryRow(entry: ChangelogEntry, first: Boolean, last: Boolean) {
    ChangelogSurface(first, last) {
        Column(
            Modifier.semantics(mergeDescendants = true) {}.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(entry.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Text(entry.description, style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** One row of a connected group. Only the outer corners of the [first] and [last] rows are large. */
@Composable
internal fun ChangelogSurface(first: Boolean, last: Boolean, content: @Composable () -> Unit) {
    val surfaces = currentThemeSurfaces()
    val corners = surfaces.preset.shapeScale
    val top = corners.radius(if (first) ThemeCorner.SHEET else ThemeCorner.SMALL)
    val bottom = corners.radius(if (last) ThemeCorner.SHEET else ThemeCorner.SMALL)
    ResolvedTidiloSurface(
        surfaces.resolve(SurfaceRole.SETTINGS_GROUP).copy(shape = RoundedCornerShape(top, top, bottom, bottom)),
        Modifier.fillMaxWidth(),
        content = content
    )
}
