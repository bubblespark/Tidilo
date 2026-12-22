package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.config.AppConfig
import me.bubblespark.tidilo.config.BackgroundMotion
import me.bubblespark.tidilo.config.BackgroundPalette
import me.bubblespark.tidilo.ui.components.AmbientLightingState
import me.bubblespark.tidilo.ui.components.BackgroundLight
import me.bubblespark.tidilo.ui.components.BackgroundMotionClock
import me.bubblespark.tidilo.ui.components.BackgroundMotionEffect
import me.bubblespark.tidilo.ui.components.BackgroundPlace
import me.bubblespark.tidilo.ui.components.BackgroundPresence
import me.bubblespark.tidilo.ui.components.LocalAmbientLighting
import me.bubblespark.tidilo.ui.components.TidiloPageHeader
import me.bubblespark.tidilo.ui.components.TidiloScreenScaffold
import me.bubblespark.tidilo.ui.components.rememberPowerSaveMode
import me.bubblespark.tidilo.ui.components.screenSystemInsets
import me.bubblespark.tidilo.ui.components.wakesBackground
import me.bubblespark.tidilo.ui.screens.discover.rememberReducedMotion
import me.bubblespark.tidilo.ui.theme.BackgroundColors
import me.bubblespark.tidilo.ui.theme.colors
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces

private val PreviewHeight = 200.dp

/** The card color the preview and the card palette's dots use: the one Discover showed last. */
private val PreviewLightOwners = mapOf(BackgroundPlace.DISCOVER to AmbientLightingState.DISCOVER_OWNER)

/** Chooses the background of Discover, Library, and Search. Choices apply at once. */
@Composable
fun BackgroundSettingsScreen(onNavigateBack: () -> Unit, modifier: Modifier = Modifier) {
    val motion by AppConfig.backgroundMotion.collectAsStateWithLifecycle()
    val palette by AppConfig.backgroundPalette.collectAsStateWithLifecycle()
    val moving = motion != BackgroundMotion.NONE
    val powerSaving = rememberPowerSaveMode()
    val reducedMotion = rememberReducedMotion()
    val clock = remember { BackgroundMotionClock() }
    BackgroundMotionEffect(clock, enabled = moving && !powerSaving && !reducedMotion, wakeKey = motion to palette)

    TidiloScreenScaffold(contentWindowInsets = screenSystemInsets(), modifier = modifier, header = {
        TidiloPageHeader(title = stringResource(R.string.background_title), onNavigateBack = onNavigateBack)
    }) { contentPadding ->
        Column(Modifier.fillMaxSize().wakesBackground(clock).verticalScroll(rememberScrollState()).padding(contentPadding)
            .padding(bottom = 32.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Column(Modifier.widthIn(max = SettingsContentMaxWidth).fillMaxWidth()) {
                BackgroundPreview(motion, palette, clock)
                val pause = when {
                    !moving -> null
                    reducedMotion -> R.string.background_paused_animations
                    powerSaving -> R.string.background_paused_battery_saver
                    else -> null
                }
                if (pause != null) {
                    Text(stringResource(pause), Modifier.padding(start = 4.dp, top = 8.dp),
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                Spacer(Modifier.height(24.dp))
                SettingsSectionTitle(stringResource(R.string.background_motion_title))
                SettingsGroup(Modifier.selectableGroup()) {
                    for (choice in BackgroundMotion.entries) {
                        SettingsRadioRow(stringResource(choice.labelRes), selected = choice == motion,
                            onClick = { AppConfig.setBackgroundMotion(choice) })
                    }
                }
                Spacer(Modifier.height(24.dp))
                SettingsSectionTitle(stringResource(R.string.background_palette_title))
                SettingsGroup(Modifier.selectableGroup()) {
                    for (choice in BackgroundPalette.entries) {
                        SettingsRadioRow(stringResource(choice.labelRes), selected = choice == palette, enabled = moving,
                            onClick = { AppConfig.setBackgroundPalette(choice) },
                            trailing = { PaletteDots(choice.colors(lastCardColor(), MaterialTheme.colorScheme.primary), moving) })
                    }
                }
            }
        }
    }
}

@Composable
private fun lastCardColor(): Color? = LocalAmbientLighting.current.colorOf(AmbientLightingState.DISCOVER_OWNER)
    ?.let { currentThemeSurfaces().preset.resolveAmbient(MaterialTheme.colorScheme, it) }

/** The background as Discover shows it. */
@Composable
private fun BackgroundPreview(motion: BackgroundMotion, palette: BackgroundPalette, clock: BackgroundMotionClock) {
    val presence = remember {
        BackgroundPresence().apply { show(BackgroundPlace.DISCOVER, mutableFloatStateOf(1f)) }
    }
    Box(Modifier.fillMaxWidth().height(PreviewHeight).clip(MaterialTheme.shapes.extraLarge)
        .background(currentThemeSurfaces().canvasColor)) {
        BackgroundLight(PreviewLightOwners, motion, palette, BackgroundPlace.DISCOVER, clock, presence)
    }
}

@Composable
private fun PaletteDots(colors: BackgroundColors, enabled: Boolean) {
    Row(Modifier.alpha(if (enabled) 1f else 0.38f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (color in listOf(colors.a, colors.b, colors.c)) Box(Modifier.size(16.dp).background(color, CircleShape))
    }
}
