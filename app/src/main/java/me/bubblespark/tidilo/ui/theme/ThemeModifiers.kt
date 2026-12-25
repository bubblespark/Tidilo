package me.bubblespark.tidilo.ui.theme

import androidx.compose.ui.graphics.Color

/**
 * Resolved colors for a tag chip based on category mode and hierarchy.
 */
data class ChipResolvedColors(
    val containerColor: Color,
    val contentColor: Color
)

/** What a tag chip on a bookmark shows. The Private badge looks like an unmatched [SUBCATEGORY]. */
enum class TagChip(val role: SurfaceRole) {
    CATEGORY(SurfaceRole.CLASSIFICATION_CHIP),
    SUBCATEGORY(SurfaceRole.CLASSIFICATION_CHIP),
    ENTITY(SurfaceRole.ENTITY_CHIP)
}

/**
 * Colors of [chip]. With [ChipColorMode.UNIFIED] it is neutral until it is [matched]. The containers are opaque, because
 * Dynamic Color can return a light container for the dark theme, which a dark card behind it would darken.
 */
fun ResolvedThemeSurfaces.tagChipColors(chip: TagChip, matched: Boolean): ChipResolvedColors {
    if (!matched && preset.chipStyle.colorMode == ChipColorMode.UNIFIED) {
        return resolve(chip.role).let { ChipResolvedColors(it.containerColor, it.contentColor) }
    }
    return with(colorScheme) {
        when (chip) {
            TagChip.CATEGORY -> ChipResolvedColors(primaryContainer, onPrimaryContainer)
            TagChip.SUBCATEGORY -> ChipResolvedColors(secondaryContainer, onSecondaryContainer)
            TagChip.ENTITY -> ChipResolvedColors(tertiaryContainer, onTertiaryContainer)
        }
    }
}
