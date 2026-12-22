package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.EnterExitState
import androidx.compose.animation.core.animateFloat
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.State
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.staticCompositionLocalOf

/**
 * How far each page with a moving background is faded in, from 0 to 1. The pages report it from their own
 * transition, so the root background follows a held back swipe, which changes no route until it is released.
 */
@Stable
internal class BackgroundPresence {
    private val pages = mutableStateMapOf<BackgroundPlace, State<Float>>()

    fun of(place: BackgroundPlace): Float = pages[place]?.value ?: 0f

    fun show(place: BackgroundPlace, shown: State<Float>) {
        pages[place] = shown
    }

    /** Ignored when another page of the same [place] has taken over. */
    fun hide(place: BackgroundPlace, shown: State<Float>) {
        if (pages[place] === shown) pages.remove(place)
    }
}

internal val LocalBackgroundPresence = staticCompositionLocalOf { BackgroundPresence() }

/** Shows the moving background of [place] while this destination is visible, fading with its transition. */
@Composable
internal fun AnimatedVisibilityScope.BackgroundPage(place: BackgroundPlace) {
    val presence = LocalBackgroundPresence.current
    val effects = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    val shown = transition.animateFloat({ effects }, label = "backgroundPresence") {
        if (it == EnterExitState.Visible) 1f else 0f
    }
    DisposableEffect(presence, place, shown) {
        presence.show(place, shown)
        onDispose { presence.hide(place, shown) }
    }
}
