package me.bubblespark.tidilo.config

import androidx.annotation.StringRes
import me.bubblespark.tidilo.R

/** The moving background of Discover, Library, and Search. Codes are stored, so they never change. */
enum class BackgroundMotion(val code: String, @StringRes val labelRes: Int) {
    NONE("none", R.string.background_motion_none),
    AURORA("aurora", R.string.background_motion_aurora),
    LIQUID("liquid", R.string.background_motion_liquid),
    WATER("water", R.string.background_motion_water),
    STARDUST("stardust", R.string.background_motion_stardust),
    RAYS("rays", R.string.background_motion_rays);

    companion object {
        fun fromCode(code: String?): BackgroundMotion =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: NONE
    }
}

/** The colors of the moving background. Codes are stored, so they never change. */
enum class BackgroundPalette(val code: String, @StringRes val labelRes: Int) {
    CARDS("cards", R.string.background_palette_cards),
    RANDOM("random", R.string.background_palette_random),
    SUNSET("sunset", R.string.background_palette_sunset),
    DEEP_SEA("deep_sea", R.string.background_palette_deep_sea),
    FOREST("forest", R.string.background_palette_forest),
    POLAR("polar", R.string.background_palette_polar);

    companion object {
        fun fromCode(code: String?): BackgroundPalette =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: CARDS
    }
}
