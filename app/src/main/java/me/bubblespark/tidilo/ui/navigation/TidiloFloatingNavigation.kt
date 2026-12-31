package me.bubblespark.tidilo.ui.navigation

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.FloatingToolbarHorizontalFabPosition
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.rememberVectorPainter
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.components.ChromeBlurBackground
import me.bubblespark.tidilo.ui.components.HeaderDefaults
import me.bubblespark.tidilo.ui.components.iconPop
import me.bubblespark.tidilo.ui.components.rememberAppChromeBackdropInput
import me.bubblespark.tidilo.ui.components.rememberIconPop
import me.bubblespark.tidilo.ui.components.screenActionInsets

private val FabSize = 56.dp
/** The gap that `HorizontalFloatingToolbar` leaves before its button. */
private val FabGap = 8.dp
private val BarPadding = 8.dp
private val ItemSize = 48.dp
private val ItemSpacing = 4.dp
private val LabelGap = 8.dp

/**
 * Whether the bar and its button fit in [available] with a label of [label] width. The toolbar measures its content
 * without a width limit, so a label that does not fit would push both ends off the screen instead of being shortened.
 */
internal fun navigationLabelFits(available: Dp, label: Dp): Boolean {
    val items = TopLevelDestination.entries.size
    return BarPadding * 2 + ItemSize * items + ItemSpacing * (items - 1) + LabelGap + label + FabGap + FabSize <= available
}

@Composable
fun TidiloFloatingNavigation(
    selected: TopLevelDestination,
    visible: Boolean,
    onSelect: (TopLevelDestination) -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier
) {
    val motion = MaterialTheme.motionScheme
    val visibilitySpec = motion.defaultSpatialSpec<IntOffset>()
    AnimatedVisibility(
        visible = visible,
        enter = slideInVertically(animationSpec = visibilitySpec) { it },
        exit = slideOutVertically(animationSpec = visibilitySpec) { it },
        modifier = modifier
    ) {
        val fabInteractionSource = remember { MutableInteractionSource() }
        val fabPressed by fabInteractionSource.collectIsPressedAsState()
        val fabCorner by animateDpAsState(
            targetValue = if (fabPressed) 28.dp else 16.dp,
            animationSpec = motion.fastSpatialSpec(),
            label = "floating_nav_fab_corner"
        )
        val fabScale by animateFloatAsState(
            targetValue = if (fabPressed) 0.94f else 1f,
            animationSpec = motion.fastSpatialSpec(),
            label = "floating_nav_fab_scale"
        )
        val surfaceContainer = MaterialTheme.colorScheme.surfaceContainer

        val label = stringResource(selected.labelRes)
        val labelStyle = MaterialTheme.typography.labelLarge
        val measurer = rememberTextMeasurer()
        val density = LocalDensity.current
        val labelWidth = remember(label, labelStyle, density, measurer) {
            with(density) { measurer.measure(label, labelStyle, softWrap = false, maxLines = 1).size.width.toDp() }
        }
        BoxWithConstraints(Modifier.screenActionInsets().padding(bottom = HeaderDefaults.FloatingNavigationOffset)) {
            val showLabel = navigationLabelFits(maxWidth, labelWidth)
            HorizontalFloatingToolbar(
                expanded = true,
                floatingActionButton = {
                    FloatingActionButton(
                        onClick = onSave,
                        shape = RoundedCornerShape(fabCorner),
                        containerColor = MaterialTheme.colorScheme.primaryContainer,
                        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        interactionSource = fabInteractionSource,
                        modifier = Modifier
                            .size(FabSize)
                            .graphicsLayer {
                                scaleX = fabScale
                                scaleY = fabScale
                            }
                            .testTag("floating_nav_save")
                    ) {
                        Icon(
                            imageVector = ImageVector.vectorResource(R.drawable.ic_add),
                            contentDescription = stringResource(R.string.library_empty_save_url)
                        )
                    }
                },
                modifier = Modifier.testTag("floating_nav"),
                colors = FloatingToolbarDefaults.standardFloatingToolbarColors(
                    toolbarContainerColor = Color.Transparent,
                    toolbarContentColor = MaterialTheme.colorScheme.onSurfaceVariant
                ),
                contentPadding = PaddingValues(0.dp),
                shape = CircleShape,
                floatingActionButtonPosition = FloatingToolbarHorizontalFabPosition.End,
                expandedShadowElevation = 6.dp,
                collapsedShadowElevation = 6.dp
            ) {
                Box(
                    modifier = Modifier
                        .height(HeaderDefaults.FloatingNavigationHeight)
                        .clip(CircleShape)
                ) {
                    ChromeBlurBackground(
                        shape = CircleShape,
                        containerColor = surfaceContainer,
                        unavailableColor = surfaceContainer.copy(alpha = 0.85f),
                        input = rememberAppChromeBackdropInput(),
                        modifier = Modifier.matchParentSize()
                    )
                    Row(
                        modifier = Modifier
                            .padding(BarPadding)
                            .selectableGroup(),
                        horizontalArrangement = Arrangement.spacedBy(ItemSpacing),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TopLevelDestination.entries.forEach { destination ->
                            FloatingNavigationItem(
                                destination = destination,
                                selected = destination == selected,
                                showLabel = destination == selected && showLabel,
                                onClick = { onSelect(destination) }
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FloatingNavigationItem(
    destination: TopLevelDestination,
    selected: Boolean,
    showLabel: Boolean,
    onClick: () -> Unit
) {
    val label = stringResource(destination.labelRes)
    val tag = when (destination) {
        TopLevelDestination.DISCOVER -> "floating_nav_discover"
        TopLevelDestination.LIBRARY -> "floating_nav_library"
        TopLevelDestination.SEARCH -> "floating_nav_search"
    }
    val colors = MaterialTheme.colorScheme
    val motion = MaterialTheme.motionScheme
    // Not Color.Transparent: it is black, so the pill would pass through gray.
    val containerColor = animateColorAsState(
        colors.secondaryContainer.copy(alpha = if (selected) 1f else 0f), motion.fastEffectsSpec(), label = "floating_nav_pill"
    )
    val contentColor = animateColorAsState(
        if (selected) colors.onSecondaryContainer else colors.onSurfaceVariant, motion.fastEffectsSpec(), label = "floating_nav_icon"
    )
    val iconPop = rememberIconPop(selected, armed = true, onFrom = 0.6f, offFrom = 1f)

    Row(
        modifier = Modifier
            .height(ItemSize)
            .widthIn(min = ItemSize)
            .clip(CircleShape)
            .drawBehind { drawRect(containerColor.value) }
            .selectable(
                selected = selected,
                role = Role.Tab,
                onClick = onClick
            )
            .semantics {
                if (!showLabel) {
                    contentDescription = label
                }
            }
            .testTag(tag)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        // An Icon with an animated tint redraws a changed image only once the tint moves, which left the old one for two frames.
        key(selected) {
            Icon(
                painter = rememberVectorPainter(
                    ImageVector.vectorResource(if (selected) destination.selectedIcon else destination.unselectedIcon)
                ),
                tint = { contentColor.value },
                contentDescription = null,
                modifier = Modifier.iconPop(iconPop)
            )
        }
        AnimatedVisibility(
            visible = showLabel,
            enter = expandHorizontally(motion.defaultSpatialSpec(), expandFrom = Alignment.Start) + fadeIn(motion.defaultEffectsSpec()),
            exit = shrinkHorizontally(motion.defaultEffectsSpec(), shrinkTowards = Alignment.Start) + fadeOut(motion.fastEffectsSpec())
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                color = colors.onSecondaryContainer,
                maxLines = 1,
                softWrap = false,
                // While it leaves, the tab is already announced by its description.
                modifier = Modifier.padding(start = LabelGap).then(if (showLabel) Modifier else Modifier.clearAndSetSemantics {})
            )
        }
    }
}
