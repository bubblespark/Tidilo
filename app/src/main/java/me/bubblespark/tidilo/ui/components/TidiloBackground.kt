package me.bubblespark.tidilo.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

/**
 * Root-level centralized background layer for Tidilo.
 *
 * Renders the active theme's background layer, and the moving background on it, while remaining stationary
 * during screen-to-screen slide transitions. See [BackgroundLight] for the parameters.
 */
@Composable
internal fun TidiloBackground(
    modifier: Modifier = Modifier,
    lightOwners: Map<BackgroundPlace, String> = emptyMap(),
    motion: BackgroundMotion = BackgroundMotion.NONE,
    palette: BackgroundPalette = BackgroundPalette.CARDS,
    place: BackgroundPlace? = null,
    clock: BackgroundMotionClock = remember { BackgroundMotionClock() },
    presence: BackgroundPresence = LocalBackgroundPresence.current
) {
    Box(modifier.screenCanvasSource().fillMaxSize().background(currentThemeSurfaces().canvasColor)) {
        BackgroundLight(lightOwners, motion, palette, place, clock, presence)
    }
}

/**
 * The moving background on the canvas; [BackgroundMotion.NONE] leaves the canvas plain.
 *
 * Each page is lit as far as [presence] says it is shown. In card colors it takes the color of its own owner in
 * [lightOwners] only, so requests kept for back-stack screens never leak. [place] is the current page, or null on
 * screens without this background.
 */
@Composable
internal fun BackgroundLight(
    lightOwners: Map<BackgroundPlace, String>,
    motion: BackgroundMotion,
    palette: BackgroundPalette,
    place: BackgroundPlace?,
    clock: BackgroundMotionClock,
    presence: BackgroundPresence
) {
    if (motion == BackgroundMotion.NONE) return
    val cardColor = lightOwners[place]?.let(LocalAmbientLighting.current::colorOf)?.takeIf { it != Color.Transparent }
        ?.let { currentThemeSurfaces().preset.resolveAmbient(MaterialTheme.colorScheme, it) }
    AnimatedBackground(motion, palette, place, cardColor, clock, presence)
}
