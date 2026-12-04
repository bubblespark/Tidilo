package me.bubblespark.tidilo.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.statusBars
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp

/** Four-stop gradient scrim protecting status-bar legibility behind scrolled content. */
@Composable
fun StatusBarScrim(
    visible: Boolean,
    modifier: Modifier = Modifier,
    scrimTestTag: String? = null
) {
    val fadeSpec = MaterialTheme.motionScheme.defaultEffectsSpec<Float>()
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(animationSpec = fadeSpec),
        exit = fadeOut(animationSpec = fadeSpec),
        modifier = modifier
    ) {
        val scrimBg = MaterialTheme.colorScheme.background
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 28.dp)
                .then(if (scrimTestTag != null) Modifier.testTag(scrimTestTag) else Modifier)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            scrimBg.copy(alpha = 0.85f),
                            scrimBg.copy(alpha = 0.50f),
                            scrimBg.copy(alpha = 0.15f),
                            Color.Transparent
                        )
                    )
                )
        )
    }
}
