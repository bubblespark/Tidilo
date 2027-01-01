package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.MutableTransitionState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.offset
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

private val ShadowRoom = 8.dp

private class Started { var value = false }

/** [current] in its order; names that are only in [shown] stay behind the name they followed. */
internal fun mergeLeaving(shown: List<String>, current: List<String>): List<String> {
    val merged = current.toMutableList()
    shown.forEachIndexed { index, name ->
        if (name !in current) merged.add(if (index == 0) 0 else merged.indexOf(shown[index - 1]) + 1, name)
    }
    return merged
}

/**
 * Chips of [names]: a new one springs in, a removed one fades out, and the height follows. The first composition plays
 * nothing. [empty] fades in as the last chip leaves.
 */
@Composable
internal fun AnimatedChipGroup(
    names: List<String>,
    horizontalGap: Dp,
    verticalGap: Dp,
    modifier: Modifier = Modifier,
    empty: @Composable () -> Unit,
    chip: @Composable (String) -> Unit
) {
    val motion = MaterialTheme.motionScheme
    val reducedMotion = rememberReducedMotion()
    val started = remember { Started() }
    var shown by remember { mutableStateOf(names) }
    val all = if (reducedMotion) names else remember(shown, names) { mergeLeaving(shown, names) }
    SideEffect {
        started.value = true
        shown = all
    }
    val enter = if (reducedMotion) EnterTransition.None
        else scaleIn(motion.fastSpatialSpec(), initialScale = 0.44f) + fadeIn(motion.defaultEffectsSpec())
    val exit = if (reducedMotion) ExitTransition.None
        else fadeOut(motion.defaultEffectsSpec()) + shrinkHorizontally(motion.defaultEffectsSpec(), shrinkTowards = Alignment.Start)
    // Fast, because what is below moves too, possibly under a finger.
    val height = if (reducedMotion) Modifier else Modifier
        // animateContentSize always clips, which would cut the shadows of the chips.
        .layout { measurable, constraints ->
            val room = ShadowRoom.roundToPx()
            val placeable = measurable.measure(constraints.offset(room * 2, room * 2))
            layout(placeable.width - room * 2, placeable.height - room * 2) { placeable.place(-room, -room) }
        }
        .animateContentSize(motion.fastEffectsSpec())
        .padding(ShadowRoom)
    Box(modifier.fillMaxWidth().then(height)) {
        AnimatedVisibility(
            names.isEmpty(),
            enter = if (reducedMotion) EnterTransition.None else fadeIn(motion.defaultEffectsSpec()),
            exit = ExitTransition.None
        ) { empty() }
        if (all.isNotEmpty()) FlowRow(
            // Each chip brings its gap, which closes with it; the last one of a row may reach past the edge.
            modifier = Modifier.layout { measurable, constraints ->
                val gap = horizontalGap.roundToPx()
                val placeable = measurable.measure(constraints.offset(horizontal = gap))
                layout(placeable.width - gap, placeable.height) { placeable.placeRelative(0, 0) }
            },
            verticalArrangement = Arrangement.spacedBy(verticalGap)
        ) {
            all.forEach { name ->
                key(name) {
                    val present = name in names
                    val visible = remember { MutableTransitionState(!started.value) }
                    visible.targetState = present
                    AnimatedVisibility(visible, enter = enter, exit = exit) {
                        Box(Modifier.padding(end = horizontalGap).then(if (present) Modifier else Modifier.clearAndSetSemantics {})) { chip(name) }
                    }
                    if (!present && visible.isIdle && !visible.currentState) SideEffect { shown = shown - name }
                }
            }
        }
    }
}
