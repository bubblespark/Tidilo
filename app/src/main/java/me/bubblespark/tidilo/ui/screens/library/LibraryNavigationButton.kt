package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R

/** One stable navigation action; only its decorative glyph participates in the transition. */
@Composable
internal fun LibraryNavigationButton(
    isDrillDown: Boolean,
    backContentDescription: String,
    onOpenNavigation: () -> Unit,
    onNavigateUp: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    val description = if (isDrillDown) backContentDescription else stringResource(R.string.navigation_open)
    IconButton(
        onClick = { if (isDrillDown) onNavigateUp() else onOpenNavigation() },
        enabled = enabled,
        modifier = modifier.padding(end = 4.dp).size(48.dp).semantics { contentDescription = description }
    ) {
        Crossfade(
            targetState = isDrillDown,
            animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(),
            label = "library_navigation_icon"
        ) { drillDown ->
            Icon(
                imageVector = ImageVector.vectorResource(if (drillDown) R.drawable.ic_arrow_back else R.drawable.ic_menu),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onBackground.copy(alpha = if (enabled) 1f else 0.38f)
            )
        }
    }
}
