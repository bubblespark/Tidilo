package me.bubblespark.tidilo.ui.navigation

import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.SharedTransitionLayout
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleOut
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onVisibilityChanged
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.graphics.TransformOrigin
import androidx.navigation.NavBackStackEntry
import me.bubblespark.tidilo.ui.components.CardPress
import me.bubblespark.tidilo.ui.components.lift
import me.bubblespark.tidilo.ui.components.pressLayer
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion

/** The `SharedTransitionLayout` around `NavHost`; null under reduced motion. */
internal val LocalSharedTransitionScope = staticCompositionLocalOf<SharedTransitionScope?> { null }

/** The animated scope of the current `NavHost` destination. */
internal val LocalNavAnimatedScope = staticCompositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Shared-element key of a plate and the Detail hero it opens (§7.2). [surface] is the code Detail is opened
 * with, so the same bookmark on two Discover shelves never shares a key. [from] is the bookmark whose Detail shows
 * the plate: related bookmarks list each other, so without it a Detail's hero could match its own card on the next one.
 */
internal data class PlateKey(val id: String, val surface: Int, val from: String? = null)

/** Card ↔ Detail hero morph for one destination. Resolve once per screen with [rememberPlateTransition]. */
@androidx.compose.runtime.Stable
internal class PlateTransition(
    private val scope: SharedTransitionScope,
    private val animatedScope: AnimatedVisibilityScope
) {
    /** True for the whole page transition, not only while a hero is shared. */
    val isRunning: Boolean get() = scope.isTransitionActive || animatedScope.transition.isRunning

    @Composable
    fun Modifier.sharedPlate(key: PlateKey, press: CardPress?): Modifier = with(scope) {
        val motion = MaterialTheme.motionScheme
        val content = rememberSharedContentState(key)
        sharedBounds(
            sharedContentState = content,
            animatedVisibilityScope = animatedScope,
            enter = fadeIn(motion.defaultEffectsSpec()),
            exit = fadeOut(motion.defaultEffectsSpec()),
            boundsTransform = { _, _ -> motion.defaultSpatialSpec() }
        ).then(if (press == null) Modifier else Modifier.pressLayer(press) { progress ->
            // The overlay places the plate where the lifted card has it, but without the card's scale.
            // Other plates stay in their cards during the transition.
            if (scope.isTransitionActive && content.isMatchFound) lift(progress, TransformOrigin(0f, 0f))
        })
    }

    /**
     * Draws Detail chrome over the morphing hero, which renders in the shared overlay above the page. Overlay
     * content skips the page's fade, so the chrome fades itself.
     */
    @Composable
    fun Modifier.aboveSharedPlate(): Modifier = with(scope) {
        val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
        with(animatedScope) {
            // Also when no hero is shared (posters share nothing): inside the fading page the chrome's own fade
            // would compound with the page's.
            renderInSharedTransitionScopeOverlay(
                zIndexInOverlay = 1f,
                renderInOverlay = { isRunning }
            )
                .animateEnterExit(enter = fadeIn(effects), exit = fadeOut(effects))
        }
    }
}

/** Null when no shared scope is provided (reduced motion, or a host without `NavHost`). */
@Composable
internal fun rememberPlateTransition(): PlateTransition? {
    val scope = LocalSharedTransitionScope.current ?: return null
    val animatedScope = LocalNavAnimatedScope.current ?: return null
    return remember(scope, animatedScope) { PlateTransition(scope, animatedScope) }
}

/** Applies [PlateTransition.aboveSharedPlate] when [transition] exists. */
@Composable
internal fun Modifier.aboveSharedPlate(transition: PlateTransition?): Modifier =
    if (transition == null) this else with(transition) { this@aboveSharedPlate.aboveSharedPlate() }

/** Applies [PlateTransition.sharedPlate] when [transition] exists. [press] is that of the card that lifts the plate. */
@Composable
internal fun Modifier.sharedPlate(transition: PlateTransition?, key: PlateKey, press: CardPress? = null): Modifier =
    if (transition == null) this else with(transition) { this@sharedPlate.sharedPlate(key, press) }

/**
 * [sharedPlate] for a plate that stays composed outside the viewport, unlike one in a lazy list: it is shared only
 * while some of it shows, so a hero never morphs to or from a place off the screen.
 */
@Composable
internal fun Modifier.sharedPlateWhileVisible(transition: PlateTransition?, key: PlateKey): Modifier {
    if (transition == null) return this
    var visible by remember { mutableStateOf(false) }
    return onVisibilityChanged(minFractionVisible = 0.001f) { visible = it }
        .then(if (visible) Modifier.sharedPlate(transition, key) else Modifier)
}

/**
 * Page transitions between a plate screen and Detail: the shared plate carries the motion, so pages only fade
 * (§7.2). Detail shrinks on pop and predictive back, except under [reducedMotion] (§7).
 */
internal class PlateNavTransitions(private val effects: FiniteAnimationSpec<Float>, private val reducedMotion: Boolean) {
    val enter: EnterTransition get() = fadeIn(effects)
    val exit: ExitTransition get() = fadeOut(effects)
    val popExit: ExitTransition get() =
        if (reducedMotion) fadeOut(effects) else scaleOut(targetScale = 0.9f) + fadeOut(effects)
}

/** Discover and Library show plates; Detail opened from them receives the shared hero. */
internal fun isPlateRoute(route: String?): Boolean = route == Screen.Discover.route || route == Screen.Library.route

/** Whether the Detail opened with [from] morphs to and from the screen next to it: the list or the Detail that opened it. */
internal fun isPlatePair(parentRoute: String?, parentId: String?, from: String?): Boolean =
    if (from == null) isPlateRoute(parentRoute) else parentRoute == Screen.BookmarkDetail.route && parentId == from

private fun isPlatePair(parent: NavBackStackEntry, detail: NavBackStackEntry): Boolean =
    detail.destination.route == Screen.BookmarkDetail.route &&
        isPlatePair(parent.destination.route, parent.arguments?.getString("bookmarkId"), detail.arguments?.getString("from"))

/** A plate screen or a Detail opening Detail. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.isPlateOpen(): Boolean = isPlatePair(initialState, targetState)

/** Detail returning to the screen it came from. */
internal fun AnimatedContentTransitionScope<NavBackStackEntry>.isPlateReturn(): Boolean = isPlatePair(targetState, initialState)

/**
 * Hosts `NavHost` ([content]) in a `SharedTransitionLayout`. Under [reducedMotion] no scope is
 * provided, so plates attach nothing and Detail only crossfades (§7).
 */
@Composable
internal fun PlateTransitionLayout(
    modifier: Modifier = Modifier,
    reducedMotion: Boolean = rememberReducedMotion(),
    content: @Composable (Modifier) -> Unit
) {
    SharedTransitionLayout(modifier) {
        CompositionLocalProvider(LocalSharedTransitionScope provides this.takeUnless { reducedMotion }) {
            content(Modifier.fillMaxSize())
        }
    }
}
