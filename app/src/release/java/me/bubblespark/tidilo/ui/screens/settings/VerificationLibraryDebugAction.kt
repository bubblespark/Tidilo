package me.bubblespark.tidilo.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier

/** Release builds omit the debug verification library loader UI and asset completely. */
@Composable
internal fun VerificationLibraryDebugSection(modifier: Modifier = Modifier) {
    // No-op in release builds.
}
