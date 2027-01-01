package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.foundation.lazy.LazyItemScope
import androidx.compose.foundation.lazy.grid.LazyGridItemScope
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.IntOffset
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

/** How the items of a lazy list come, move, and go; null plays nothing. Resolve once per list with [rememberItemMotion]. */
@Immutable
internal data class ItemMotion(
    val fadeIn: FiniteAnimationSpec<Float>?,
    val placement: FiniteAnimationSpec<IntOffset>?,
    val fadeOut: FiniteAnimationSpec<Float>?
)

/**
 * What leaves fades out and the rest closes up. Nothing moves when not [enabled] or without system animations.
 * A paged list with placeholders passes [fadesIn] = false, or its pages would fade in while scrolling.
 */
@Composable
internal fun rememberItemMotion(enabled: Boolean = true, fadesIn: Boolean = true): ItemMotion {
    val plays = enabled && !rememberReducedMotion()
    val fade = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val placement = MaterialTheme.motionScheme.defaultSpatialSpec<IntOffset>()
    return ItemMotion(fade.takeIf { plays && fadesIn }, placement.takeIf { plays }, fade.takeIf { plays })
}

internal fun LazyItemScope.itemMotion(motion: ItemMotion): Modifier =
    Modifier.animateItem(motion.fadeIn, motion.placement, motion.fadeOut)

internal fun LazyGridItemScope.itemMotion(motion: ItemMotion): Modifier =
    Modifier.animateItem(motion.fadeIn, motion.placement, motion.fadeOut)
