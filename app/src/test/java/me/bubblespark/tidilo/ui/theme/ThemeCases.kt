package me.bubblespark.tidilo.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color
import me.bubblespark.tidilo.config.AppTheme

/** A color scheme as the app shows it, with its canvas. */
internal class ThemeCase(private val name: String, val style: AppThemeStyle, val dark: Boolean, base: ColorScheme) {
    val scheme = resolveMaterialColors(base, dark, style)
    val canvas = resolveThemeSurfaces(style.theme, dark, scheme, style).canvasColor
    override fun toString() = "$name dark=$dark"
}

/**
 * Dynamic Color as Android 17 returns it. Its supporting text is fainter than in the Material baseline, which has the
 * tones of Android 14.
 */
private val dynamicSamples = listOf(
    sample("Android 17, default", false,
        0x4C5E8B, 0xF9F8FF, 0xB9CBFF, 0x30436E, 0xB8C6EE, 0x585F72, 0xF9F8FF, 0xDCE2F9, 0x4B5164, 0x6B5780,
        0xFFF6FF, 0xE1C8F8, 0x523F67, 0xFAF8FE, 0xFAF8FE, 0x30323A, 0xE1E2ED, 0x5D5F68, 0x0D0E12, 0xE4E5F0,
        0xB3261E, 0xFFFFFF, 0xF9DEDC, 0x410E0B, 0xFFFFFF, 0xF3F3FA, 0xEDEDF6, 0xE7E7F1, 0xE1E2ED),
    sample("Android 17, default", true,
        0xB8C6EE, 0x323F60, 0x445274, 0xDAE3FF, 0x4C5E8B, 0xC0C6DC, 0x394052, 0x353B4D, 0xB8BFD5, 0xEDD8FF,
        0x5B4870, 0xE1C8F8, 0x523F67, 0x0D0E12, 0x0D0E12, 0xE4E5F0, 0x23262E, 0xA9AAB5, 0xFAF8FE, 0x30323A,
        0xF2B8B5, 0x601410, 0x8C1D18, 0xF9DEDC, 0x000000, 0x121318, 0x17191F, 0x1D1F26, 0x23262E),
    sample("Android 17, amber, Tonal Spot", false,
        0x7C581C, 0xFFF8F2, 0xFDCD85, 0x634306, 0xE8C088, 0x6F5C40, 0xFFF8F2, 0xF9DEBB, 0x614F34, 0x865239,
        0xFFF7F5, 0xFEBA9A, 0x63361F, 0xFFF8F3, 0xFFF8F3, 0x3A3125, 0xF0E0CE, 0x685D4F, 0x120E08, 0xF3E3D1,
        0xB3261E, 0xFFFFFF, 0xF9DEDC, 0x410E0B, 0xFFFFFF, 0xFEF2E4, 0xFAECDD, 0xF4E6D6, 0xF0E0CE),
    sample("Android 17, amber, Tonal Spot", true,
        0xE8C088, 0x553B0F, 0x6A4D20, 0xFFDEB2, 0x7C581C, 0xDCC3A1, 0x4E3D24, 0x493920, 0xD5BB9A, 0xFFCCB5,
        0x6E3F26, 0xFEBA9A, 0x63361F, 0x120E08, 0x120E08, 0xF3E3D1, 0x2D2419, 0xB7A998, 0xFFF8F3, 0x3A3125,
        0xF2B8B5, 0x601410, 0x8C1D18, 0xF9DEDC, 0x000000, 0x18120B, 0x1F1910, 0x261E15, 0x2D2419),
    sample("Android 17, green, Expressive", false,
        0x1D6D31, 0xE9FFE5, 0xA4F5A9, 0x075F25, 0xEBFFE7, 0x80553B, 0xFFF7F5, 0xFFDBC9, 0x71482F, 0x994719,
        0xFFF7F5, 0xFFA274, 0x602400, 0xE9FFED, 0xE9FFED, 0x093A22, 0xBCEECB, 0x3B684D, 0x031108, 0xCAEED3,
        0xB3261E, 0xFFFFFF, 0xF9DEDC, 0x410E0B, 0xFFFFFF, 0xDBFCE2, 0xD0F7DB, 0xC6F3D3, 0xBCEECB),
    sample("Android 17, green, Expressive", true,
        0xEBFFE7, 0x376A3E, 0xC1F9C1, 0x2F6136, 0x1D6D31, 0xE5BFAA, 0x553A2B, 0x372013, 0xC09C89, 0xFFB693,
        0x6F2B00, 0xFFA274, 0x602400, 0x031108, 0x031108, 0xCAEED3, 0x0B2B1A, 0x90B39A, 0xE9FFED, 0x093A22,
        0xF2B8B5, 0x601410, 0x8C1D18, 0xF9DEDC, 0x000000, 0x04170C, 0x061E11, 0x082515, 0x0B2B1A)
)

/** Every preset in light and dark, and Gallery with [dynamicSamples]. */
internal val themeCases: List<ThemeCase> = AppTheme.entries.flatMap { theme ->
    listOf(false, true).map { dark ->
        ThemeCase(theme.name, AppThemeStyle.forTheme(theme), dark, if (dark) darkColorScheme() else lightColorScheme())
    }
} + dynamicSamples

private fun sample(name: String, dark: Boolean, vararg rgb: Int): ThemeCase {
    val c = rgb.map { Color(0xFF000000 or it.toLong()) }
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return ThemeCase(name, AppThemeStyle.Default, dark, base.copy(
        primary = c[0], onPrimary = c[1], primaryContainer = c[2], onPrimaryContainer = c[3],
        inversePrimary = c[4], secondary = c[5], onSecondary = c[6], secondaryContainer = c[7],
        onSecondaryContainer = c[8], tertiary = c[9], onTertiary = c[10], tertiaryContainer = c[11],
        onTertiaryContainer = c[12], background = c[13], surface = c[14], onSurface = c[15], onBackground = c[15],
        surfaceVariant = c[16], onSurfaceVariant = c[17], inverseSurface = c[18], inverseOnSurface = c[19],
        error = c[20], onError = c[21], errorContainer = c[22], onErrorContainer = c[23],
        surfaceContainerLowest = c[24], surfaceContainerLow = c[25], surfaceContainer = c[26], surfaceContainerHigh = c[27],
        surfaceContainerHighest = c[28]
    ))
}
