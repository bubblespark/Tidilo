package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.material3.SheetValue
import androidx.compose.material3.rememberBottomSheetState
import me.bubblespark.tidilo.ui.theme.ThemeCorner
import me.bubblespark.tidilo.ui.theme.themeCorner
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Tag
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import me.bubblespark.tidilo.ui.components.TidiloModalBottomSheet
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.SurfaceVariant
import me.bubblespark.tidilo.ui.theme.ThemeSurfaceState
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import me.bubblespark.tidilo.R

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun EntityTagPickerBottomSheet(
    selectedEntities: List<String>,
    allEntities: List<String>,
    onToggleEntity: (String) -> Unit,
    onRemoveEntity: (String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    val sheetState = rememberBottomSheetState(SheetValue.Hidden, enabledValues = setOf(SheetValue.Hidden, SheetValue.Expanded))
    val coroutineScope = rememberCoroutineScope()
    var isDismissing by remember { mutableStateOf(false) }
    var showLimitWarning by remember { mutableStateOf(false) }
    val sortedAllEntities = remember(allEntities) {
        allEntities.distinct().sortedWith { a, b -> compareEntityNames(a, b) }
    }

    TidiloModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 6.dp,
        modifier = modifier
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp)
                .verticalScroll(rememberScrollState())
        ) {
            // Header: Title and Done button
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = stringResource(R.string.detail_entity_picker_title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )

                TextButton(
                    onClick = {
                        if (!isDismissing) {
                            isDismissing = true
                            coroutineScope.launch {
                                sheetState.hide()
                                onDismiss()
                            }
                        }
                    }
                ) {
                    Text(
                        text = stringResource(R.string.common_ok),
                        fontWeight = FontWeight.Bold,
                        style = MaterialTheme.typography.titleMedium
                    )
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            // 1. Selected Entities Section
            Text(
                text = "${stringResource(R.string.detail_entity_picker_selected)} (${selectedEntities.size}/${Tag.MAX_ENTITIES})",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.primary
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (selectedEntities.isEmpty()) {
                Surface(
                    shape = themeCorner(ThemeCorner.FIELD),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.detail_entity_picker_no_selection),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    selectedEntities.forEach { entity ->
                        SelectedEntityChip(
                            name = entity,
                            onDelete = {
                                showLimitWarning = false
                                onRemoveEntity(entity)
                            }
                        )
                    }
                }
            }

            if (showLimitWarning && selectedEntities.size >= Tag.MAX_ENTITIES) {
                Spacer(modifier = Modifier.height(12.dp))
                Surface(
                    shape = themeCorner(ThemeCorner.CONTROL),
                    color = MaterialTheme.colorScheme.errorContainer,
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Icon(
                            imageVector = Icons.Default.Info,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = stringResource(R.string.detail_tag_entity_limit_inline),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            // 2. All Entities Section (A-Z)
            Text(
                text = stringResource(R.string.detail_entity_picker_all),
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface
            )

            Spacer(modifier = Modifier.height(8.dp))

            if (sortedAllEntities.isEmpty()) {
                Surface(
                    shape = themeCorner(ThemeCorner.FIELD),
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.35f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Text(
                        text = stringResource(R.string.detail_entity_picker_empty),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.outline,
                        modifier = Modifier.padding(12.dp)
                    )
                }
            } else {
                FlowRow(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    sortedAllEntities.forEach { entity ->
                        val isSelected = selectedEntities.any { it.equals(entity, ignoreCase = true) }
                        AllEntityToggleChip(
                            name = entity,
                            isSelected = isSelected,
                            isAtMaxLimit = selectedEntities.size >= Tag.MAX_ENTITIES,
                            onToggle = {
                                if (isSelected) {
                                    showLimitWarning = false
                                    onToggleEntity(entity)
                                } else if (selectedEntities.size >= Tag.MAX_ENTITIES) {
                                    showLimitWarning = true
                                } else {
                                    showLimitWarning = false
                                    onToggleEntity(entity)
                                }
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

/**
 * Chip in the "Selected" section: features a dedicated 'x' delete button.
 */
@Composable
private fun SelectedEntityChip(
    name: String,
    onDelete: () -> Unit
) {
    val visual = currentThemeSurfaces().resolve(SurfaceRole.ENTITY_CHIP, SurfaceVariant.COMPACT,
        ThemeSurfaceState(selected = true))
    Surface(
        shape = visual.shape,
        color = visual.containerColor,
        contentColor = visual.contentColor,
        border = BorderStroke(visual.borderWidth, visual.borderColor)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Tag,
                contentDescription = null,
                tint = visual.contentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = FontWeight.Bold,
                color = visual.contentColor
            )
            Spacer(modifier = Modifier.width(4.dp))
            IconButton(
                onClick = onDelete,
                modifier = Modifier.size(22.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = stringResource(R.string.detail_tag_remove_entity, name),
                    tint = visual.contentColor,
                    modifier = Modifier.size(14.dp)
                )
            }
        }
    }
}

/**
 * Chip in the "All Entities" section: toggle button that highlights when ON, without delete button.
 */
@Composable
private fun AllEntityToggleChip(
    name: String,
    isSelected: Boolean,
    isAtMaxLimit: Boolean = false,
    onToggle: () -> Unit
) {
    val visual = currentThemeSurfaces().resolve(SurfaceRole.FILTER_CHIP, SurfaceVariant.COMPACT,
        ThemeSurfaceState(enabled = !isAtMaxLimit, selected = isSelected))
    val backgroundColor by animateColorAsState(
        targetValue = visual.containerColor,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "all_chip_bg"
    )

    val contentColor by animateColorAsState(
        targetValue = visual.contentColor,
        animationSpec = MaterialTheme.motionScheme.fastEffectsSpec(),
        label = "all_chip_content"
    )

    Surface(
        shape = visual.shape,
        color = backgroundColor,
        border = BorderStroke(visual.borderWidth, visual.borderColor),
        modifier = Modifier
            .clip(visual.shape)
            .clickable(onClick = onToggle)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
        ) {
            Icon(
                imageVector = Icons.Default.Tag,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(14.dp)
            )
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = name,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal,
                color = contentColor
            )
        }
    }
}
