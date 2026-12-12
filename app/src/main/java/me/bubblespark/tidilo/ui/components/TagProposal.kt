package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.outlined.Public
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.EntityTagPolicy
import me.bubblespark.tidilo.data.isEmptyAxis

/** A keyword the user can take or leave in a Tagging Session or Detail AI review. */
@Immutable
data class TagChip(val value: String, val fromPage: Boolean, val selected: Boolean)

/** A proposed category or subcategory the user can take or leave. */
@Immutable
data class AxisChoice(val value: String, val selected: Boolean)

/** Null when nothing is proposed or the proposal is the stored value; selected at first only when none is stored. */
internal fun axisChoice(proposed: String?, stored: String?): AxisChoice? = when {
    proposed == null -> null
    !isEmptyAxis(stored) && stored.equals(proposed, ignoreCase = true) -> null
    else -> AxisChoice(proposed, selected = isEmptyAxis(stored))
}

internal fun AxisChoice.toggled(): AxisChoice = copy(selected = !selected)

/** Toggles [value] in place; unchanged when that would select more than [EntityTagPolicy.MAX_ENTITIES] chips. */
internal fun List<TagChip>.toggled(value: String): List<TagChip> {
    val full = count { it.selected } >= EntityTagPolicy.MAX_ENTITIES
    return map { chip -> if (chip.value != value || (full && !chip.selected)) chip else chip.copy(selected = !chip.selected) }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun KeywordChips(chips: List<TagChip>, enabled: Boolean, onToggle: (String) -> Unit) {
    val fromPage = stringResource(R.string.tagging_from_page)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        chips.forEach { chip ->
            FilterChip(
                selected = chip.selected,
                onClick = { onToggle(chip.value) },
                enabled = enabled,
                label = { Text(chip.value) },
                leadingIcon = when {
                    chip.selected -> { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } }
                    chip.fromPage -> { { Icon(Icons.Outlined.Public, null, Modifier.size(FilterChipDefaults.IconSize)) } }
                    else -> null
                },
                modifier = if (chip.fromPage) Modifier.semantics { contentDescription = "${chip.value}, $fromPage" } else Modifier
            )
        }
    }
}

/** One classification axis: the stored value, then the proposal the user can take, if [axis] holds one. */
@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun AxisRow(label: String, stored: String?, axis: AxisChoice?, labelOf: (String) -> Int?, enabled: Boolean, onToggle: () -> Unit) {
    val resources = LocalResources.current
    fun display(value: String) = labelOf(value)?.let(resources::getString) ?: value
    val current = if (isEmptyAxis(stored)) stringResource(R.string.tagging_axis_not_set) else display(stored.orEmpty())
    // Wraps so the proposal chip stays on screen with long labels and large font scales.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), itemVerticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(current, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurface)
        if (axis != null) {
            val proposed = display(axis.value)
            val description = stringResource(R.string.tagging_axis_change, proposed, current)
            Icon(Icons.AutoMirrored.Filled.ArrowForward, null, Modifier.size(16.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            FilterChip(
                selected = axis.selected,
                onClick = onToggle,
                enabled = enabled,
                label = { Text(proposed) },
                leadingIcon = if (axis.selected) { { Icon(Icons.Filled.Check, null, Modifier.size(FilterChipDefaults.IconSize)) } } else null,
                modifier = Modifier.semantics { contentDescription = description }
            )
        }
    }
}
