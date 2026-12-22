package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.data.CollectionSort
import me.bubblespark.tidilo.ui.components.TidiloDropdownMenu
import me.bubblespark.tidilo.ui.theme.SurfaceRole
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

@Composable
internal fun CollectionSortMenu(sort: CollectionSort, onSort: (CollectionSort) -> Unit) {
    var expanded by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current
    val configuration = LocalConfiguration.current
    val surface = currentThemeSurfaces().resolve(SurfaceRole.MENU)
    val colors = MaterialTheme.colorScheme
    Box {
        IconButton(onClick = { expanded = true }, modifier = Modifier.size(48.dp).testTag("collection_sort")) {
            Icon(
                ImageVector.vectorResource(R.drawable.ic_sort),
                contentDescription = stringResource(R.string.tag_sort_content_desc),
                tint = colors.onSurface
            )
        }
        TidiloDropdownMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
            shape = surface.shape,
            containerColor = surface.containerColor,
            tonalElevation = surface.tonalElevation
        ) {
            // The menu window would otherwise fall back to the device language.
            CompositionLocalProvider(LocalContext provides context, LocalConfiguration provides configuration) {
                CollectionSort.entries.forEach { option ->
                    val chosen = option == sort
                    DropdownMenuItem(
                        text = {
                            Text(
                                stringResource(when (option) {
                                    CollectionSort.NEWEST -> R.string.collection_sort_newest
                                    CollectionSort.NAME -> R.string.collection_sort_name
                                    CollectionSort.COUNT -> R.string.collection_sort_count
                                }),
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = if (chosen) FontWeight.Bold else FontWeight.Normal,
                                color = if (chosen) colors.primary else colors.onSurface
                            )
                        },
                        onClick = {
                            expanded = false
                            onSort(option)
                        },
                        modifier = Modifier.semantics { selected = chosen },
                        trailingIcon = if (chosen) {
                            { Icon(Icons.Default.Check, contentDescription = null, Modifier.size(20.dp), tint = colors.primary) }
                        } else null
                    )
                }
            }
        }
    }
}
