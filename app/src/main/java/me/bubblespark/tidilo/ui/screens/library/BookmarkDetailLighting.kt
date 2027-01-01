package me.bubblespark.tidilo.ui.screens.library

import me.bubblespark.tidilo.data.cache.DetailHeroPalette
import me.bubblespark.tidilo.ui.theme.BackgroundDark
import me.bubblespark.tidilo.ui.theme.BackgroundLight
import me.bubblespark.tidilo.ui.theme.ModernDarkColorScheme
import me.bubblespark.tidilo.ui.theme.ModernLightColorScheme
import me.bubblespark.tidilo.ui.theme.OnSurfaceDark
import me.bubblespark.tidilo.ui.theme.OnSurfaceLight
import me.bubblespark.tidilo.ui.theme.currentThemeSurfaces
import android.os.SystemClock
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.tween
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.data.cache.MediaColorPalette
import me.bubblespark.tidilo.ui.components.DomainIconVisual
import me.bubblespark.tidilo.ui.components.DEFAULT_OG_ASPECT_RATIO
import me.bubblespark.tidilo.ui.components.LATE_IMAGE_MS
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.components.OgImageState
import me.bubblespark.tidilo.ui.components.calculateOgAspectRatio

internal val DETAIL_HERO_MAX_BANNER_HEIGHT = 300.dp

/**
 * The place of the banner in Detail, as the aspect ratio of the image, or null for the layout without one. It follows
 * the image until [LATE_IMAGE_MS] after the page is first drawn and then stays, so that the text below does not move.
 * Saved with the page, which therefore looks the same after a rotation or on the way back to it.
 */
internal class DetailBannerPlace(private var ratio: Float? = null, private val decided: Boolean = false) {
    private var openedAt: Long? = null

    fun onDrawn(nowMs: Long = SystemClock.uptimeMillis()) {
        if (openedAt == null) openedAt = nowMs
    }

    fun ratioFor(image: OgImageState, nowMs: Long = SystemClock.uptimeMillis()): Float? {
        val opened = openedAt
        if (!decided && (opened == null || nowMs - opened <= LATE_IMAGE_MS)) {
            ratio = when {
                image.bitmap != null -> calculateOgAspectRatio(image.bitmap.width, image.bitmap.height)
                image.resolved -> null
                else -> DEFAULT_OG_ASPECT_RATIO
            }
        }
        return ratio
    }

    companion object {
        private const val NO_BANNER = 0f
        val Saver = Saver<DetailBannerPlace, Float>(
            save = { it.ratio ?: NO_BANNER },
            restore = { saved -> DetailBannerPlace(saved.takeIf { it != NO_BANNER }, decided = true) }
        )
    }
}

/**
 * Formats the plain-text Classification Breadcrumb displayed above the Bookmark Title:
 * - Category + Subcategory + Private -> `"Category > Subcategory - Private"`
 * - Category + Subcategory -> `"Category > Subcategory"`
 * - Single Category or Subcategory (+ optional `" - Private"`)
 * - Private only -> `"Private"`
 * - None present -> `null` (omits the row with zero vertical gap)
 */
fun formatClassificationBreadcrumb(
    localizedCategory: String,
    localizedSubcategory: String,
    isPrivate: Boolean,
    privateLabel: String = "Private"
): String? {
    val cat = localizedCategory.trim()
    val sub = localizedSubcategory.trim()
    val hierarchy = when {
        cat.isNotEmpty() && sub.isNotEmpty() -> "$cat > $sub"
        cat.isNotEmpty() -> cat
        sub.isNotEmpty() -> sub
        else -> ""
    }
    return when {
        hierarchy.isNotEmpty() && isPrivate -> "$hierarchy - $privateLabel"
        hierarchy.isNotEmpty() -> hierarchy
        isPrivate -> privateLabel
        else -> null
    }
}

/**
 * Computes the WCAG 2.1 contrast ratio between [foreground] and [background].
 */
fun detailContrastRatio(foreground: Color, background: Color): Float {
    val fgLum = foreground.luminance()
    val bgLum = background.luminance()
    val lighter = maxOf(fgLum, bgLum)
    val darker = minOf(fgLum, bgLum)
    return (lighter + 0.05f) / (darker + 0.05f)
}

/**
 * Calibrates a sampled edge color so status bar icons (top edge) and metadata/title text (bottom edge)
 * achieve at least [minContrastRatio] against [foregroundColor] and its gradient composition over [backgroundColor],
 * while preserving the hue and seamless transition of the artwork.
 */
fun calibrateDetailEdgeColor(
    color: Color,
    isDark: Boolean,
    isTopEdge: Boolean,
    foregroundColor: Color = if (isDark) {
        if (isTopEdge) OnSurfaceDark else ModernDarkColorScheme.onSurfaceVariant
    } else {
        if (isTopEdge) OnSurfaceLight else ModernLightColorScheme.onSurfaceVariant
    },
    backgroundColor: Color = if (isDark) BackgroundDark else BackgroundLight,
    minContrastRatio: Float = 4.5f
): Color {
    if (color == Color.Transparent) return Color.Transparent
    val argb = ((color.alpha * 255).toInt() shl 24) or
        ((color.red * 255).toInt() shl 16) or
        ((color.green * 255).toInt() shl 8) or
        (color.blue * 255).toInt()
    val hsv = FloatArray(3)
    MediaColorPalette.colorToHsv(argb, hsv)
    val hue = hsv[0]
    var sat = hsv[1]
    var value = hsv[2]
    val fgLum = foregroundColor.luminance()

    if (isDark) {
        val maxVal = if (isTopEdge) 0.40f else 0.48f
        if (value > maxVal) {
            value = maxVal
        }
        val contrastLimit = ((fgLum + 0.05f) / minContrastRatio - 0.05f).coerceAtLeast(0.01f)
        val maxLum = minOf(if (isTopEdge) 0.12f else 0.08f, contrastLimit)
        var candidate = Color.hsv(hue, sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
        var step = 0
        while (
            (candidate.luminance() > maxLum ||
                detailContrastRatio(foregroundColor, candidate) < minContrastRatio ||
                detailContrastRatio(foregroundColor, candidate.copy(alpha = 0.45f).compositeOver(backgroundColor)) < minContrastRatio) &&
            step < 16
        ) {
            value *= 0.82f
            candidate = Color.hsv(hue, sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
            step++
        }
        return candidate
    } else {
        if (isTopEdge) {
            val minVal = 0.60f
            if (value < minVal) value = minVal
        } else {
            val minVal = 0.72f
            if (value < minVal) {
                value = minVal
                sat *= 0.55f
            }
        }
        val contrastLimit = ((fgLum + 0.05f) * minContrastRatio - 0.05f).coerceAtMost(0.92f)
        val minLum = maxOf(if (isTopEdge) 0.35f else 0.48f, contrastLimit)
        var candidate = Color.hsv(hue, sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
        var step = 0
        while (
            (candidate.luminance() < minLum ||
                detailContrastRatio(foregroundColor, candidate) < minContrastRatio ||
                detailContrastRatio(foregroundColor, candidate.copy(alpha = 0.45f).compositeOver(backgroundColor)) < minContrastRatio) &&
            step < 16
        ) {
            value = (value + (1f - value) * 0.35f).coerceAtMost(1f)
            sat *= 0.75f
            candidate = Color.hsv(hue, sat.coerceIn(0f, 1f), value.coerceIn(0f, 1f))
            step++
        }
        return candidate
    }
}

/** The bookmark key owns animation state so a new detail never inherits its predecessor's hue. */
@Composable
internal fun rememberDetailHeroPalette(
    bookmarkId: String,
    domain: String?,
    imageKey: String?,
    bitmap: ImageBitmap?,
    showFallback: Boolean,
    fallbackVisual: DomainIconVisual
): State<DetailHeroPalette> = key(bookmarkId, domain) {
    val visualSource = LocalCacheVisualSource.current
    val surfaces = currentThemeSurfaces()
    val themeStyle = surfaces.preset
    val isDark = surfaces.isDark
    val colorScheme = MaterialTheme.colorScheme
    val ogPalette by produceState(DetailHeroPalette.Transparent, bitmap, imageKey, domain, visualSource) {
        value = if (bitmap != null && domain != null) {
            visualSource.getDetailHeroPalette(domain, imageKey, bitmap) ?: DetailHeroPalette.Transparent
        } else {
            DetailHeroPalette.Transparent
        }
    }
    val rawPalette = when {
        // While the colors of a late image are being sampled, those of the domain stay.
        bitmap != null && domain != null && (ogPalette != DetailHeroPalette.Transparent || !showFallback) -> ogPalette
        showFallback && domain != null && fallbackVisual.accentColor != Color.Unspecified -> DetailHeroPalette(
            topEdgeColor = Color.Transparent,
            bottomEdgeColor = Color.Transparent,
            accentColor = fallbackVisual.accentColor
        )
        else -> DetailHeroPalette.Transparent
    }
    val targetAccent = if (rawPalette.accentColor != Color.Transparent) {
        themeStyle.resolveColor(colorScheme, rawPalette.accentColor)
    } else {
        Color.Transparent
    }
    val targetTop = if (rawPalette.topEdgeColor != Color.Transparent) {
        calibrateDetailEdgeColor(
            color = rawPalette.topEdgeColor,
            isDark = isDark,
            isTopEdge = true,
            foregroundColor = colorScheme.onSurface,
            backgroundColor = surfaces.canvasColor
        )
    } else {
        Color.Transparent
    }
    val targetBottom = if (rawPalette.bottomEdgeColor != Color.Transparent) {
        calibrateDetailEdgeColor(
            color = rawPalette.bottomEdgeColor,
            isDark = isDark,
            isTopEdge = false,
            foregroundColor = colorScheme.onSurfaceVariant,
            backgroundColor = surfaces.canvasColor
        )
    } else {
        Color.Transparent
    }
    val animatedAccent by animateColorAsState(targetAccent, tween(350, easing = EaseOutCubic), label = "detailAccent")
    // Edges fade in from the canvas: Color.Transparent is black at alpha 0, so animating from it passes
    // through dark gray that the status-bar scrim (which sets its own alpha) would draw as a gray band.
    val clearCanvas = surfaces.canvasColor.copy(alpha = 0f)
    fun Color.fromCanvas() = if (this == Color.Transparent) clearCanvas else this
    fun Color.orTransparent() = if (alpha == 0f) Color.Transparent else this
    val animatedTop by animateColorAsState(targetTop.fromCanvas(), tween(350, easing = EaseOutCubic), label = "detailTopEdge")
    val animatedBottom by animateColorAsState(targetBottom.fromCanvas(), tween(350, easing = EaseOutCubic), label = "detailBottomEdge")
    rememberUpdatedState(
        DetailHeroPalette(
            topEdgeColor = animatedTop.orTransparent(),
            bottomEdgeColor = animatedBottom.orTransparent(),
            accentColor = animatedAccent
        )
    )
}

/**
 * Computes the center coordinates of the detail ambient light in the local draw space, before any scroll.
 * Matches layout bounds mathematically without requiring per-frame onGloballyPositioned callbacks.
 */
internal fun calculateAmbientLightCenter(
    bannerAspectRatio: Float?,
    statusBarTopPx: Float,
    containerWidth: Float,
    maxBannerHeightPx: Float
): Offset {
    return if (bannerAspectRatio != null) {
        val bannerHeight = minOf(containerWidth / bannerAspectRatio, maxBannerHeightPx)
        Offset(containerWidth / 2f, statusBarTopPx + bannerHeight / 2f)
    } else {
        Offset(containerWidth, 0f)
    }
}

/** The strongest alpha of the light on Detail. Without an image only light mode can take a stronger one (§1). */
internal fun detailBloomAlpha(dark: Boolean, showFallback: Boolean): Float = when {
    dark -> 0.15f
    showFallback -> 0.10f
    else -> 0.07f
}

/** The strongest alpha of the downward wash over the bloom, at the same point. */
internal fun detailDownwashAlpha(dark: Boolean, showFallback: Boolean): Float =
    detailBloomAlpha(dark, showFallback) * if (showFallback && !dark) 0.65f else 0.40f

/** Draws ambient light gradients matching hero banner position during scroll in Draw phase. */
internal fun Modifier.detailAmbientLight(
    color: State<Color>,
    dark: Boolean,
    scrollYProvider: () -> Int,
    bannerAspectRatio: Float?,
    statusBarTopPadding: Dp
): Modifier = drawWithCache {
    val accent = color.value
    if (accent.alpha == 0f) return@drawWithCache onDrawBehind {}
    val center = calculateAmbientLightCenter(
        bannerAspectRatio = bannerAspectRatio,
        statusBarTopPx = statusBarTopPadding.toPx(),
        containerWidth = size.width,
        maxBannerHeightPx = DETAIL_HERO_MAX_BANNER_HEIGHT.toPx()
    )
    val showFallback = bannerAspectRatio == null
    val strength = detailBloomAlpha(dark, showFallback)
    val bloom = Brush.radialGradient(
        0f to accent.copy(alpha = accent.alpha * strength),
        0.55f to accent.copy(alpha = accent.alpha * strength * 0.45f),
        1f to Color.Transparent,
        center = center, radius = size.width * 1.05f
    )
    val downwash = Brush.linearGradient(
        0f to accent.copy(alpha = accent.alpha * detailDownwashAlpha(dark, showFallback)),
        0.65f to accent.copy(alpha = accent.alpha * strength * 0.18f),
        1f to Color.Transparent,
        start = center, end = center + Offset(0f, size.width * 1.6f)
    )
    onDrawBehind {
        // The brushes are built for scroll 0 and move with the canvas, so scrolling reuses them.
        val scrollY = scrollYProvider().toFloat()
        translate(top = -scrollY) {
            // The default size shrinks by the offset, which would leave the bottom unlit.
            drawRect(bloom, Offset(0f, scrollY), size)
            drawRect(downwash, Offset(0f, scrollY), size)
        }
    }
}
