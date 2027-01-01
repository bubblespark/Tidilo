package me.bubblespark.tidilo.ui.screens.library

import android.content.Context

import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.components.IconWatermark
import me.bubblespark.tidilo.ui.components.rememberCardPress
import me.bubblespark.tidilo.ui.components.rememberDomainVisual

data class DomainGroupItem(
    val domain: String,
    val displayName: String,
    val count: Int
)

/**
 * Subtitle under a deck title, or null when it adds nothing: blank (unknown RSS publisher) or the same
 * as the title ignoring case and surrounding space (an unnamed domain's display name is the domain).
 */
internal fun deckSubtitle(title: String, subtitle: String): String? {
    val trimmed = subtitle.trim()
    return trimmed.takeUnless { it.isEmpty() || it.equals(title.trim(), ignoreCase = true) }
}

/** Strength of the accent wash in the top left corner of a Library deck, where it is strongest. */
internal const val DECK_WASH_ALPHA = 0.28f

/** Opaque [accent]-tinted fill of a count pill, so its `onSurface` count does not depend on the wash behind it. */
internal fun ColorScheme.countPill(accent: Color): Color = accent.copy(alpha = 0.2f).compositeOver(surfaceContainerHigh)

/**
 * Domain-filtered card displayed in 2-column grid in LibraryScreen.
 */
@Composable
fun DomainCard(
    item: DomainGroupItem,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    context: Context = LocalContext.current
) {
    val domainVisual by rememberDomainVisual(item.domain, context = context)

    LibraryDeckCard(item, domainVisual.accentColor, onClick, modifier) { watermarkModifier ->
        IconWatermark(
            bitmap = domainVisual.bitmap,
            modifier = watermarkModifier,
            size = 96.dp,
            alpha = 0.20f
        )
    }
}

/** Grows with the font: 166dp fits 1x; each extra 1x of font scale needs ~100dp for title, subtitle, and pill. */
@Composable
internal fun libraryDeckHeight(): Dp = (166 + 100 * (LocalDensity.current.fontScale.coerceAtLeast(1f) - 1f)).dp

/** The place of a sheet in a Domain or RSS deck; [depth] 0 is the front. */
internal fun Modifier.librarySheet(depth: Int): Modifier = fillMaxSize().then(when (depth) {
    2 -> Modifier.padding(start = 14.dp, bottom = 28.dp)
    1 -> Modifier.padding(start = 7.dp, end = 7.dp, top = 7.dp, bottom = 21.dp)
    else -> Modifier.padding(end = 14.dp, top = 14.dp)
})

/**
 * Library-layer deck (§9) of the Domain and RSS overviews: three tonal layers (`surfaceContainerLow` →
 * `surfaceContainerHigh`) with an accent hairline, an accent wash on the front card, `largeIncreased` corners,
 * the favicon watermark, a 2-line title, the subtitle only when it adds something, and the plural count pill.
 */
@Composable
internal fun LibraryDeckCard(
    item: DomainGroupItem,
    dominantColor: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    watermark: @Composable (Modifier) -> Unit
) {
    val accent = if (dominantColor == Color.Unspecified) MaterialTheme.colorScheme.primary else dominantColor
    val shape = MaterialTheme.shapes.largeIncreased
    val colors = MaterialTheme.colorScheme
    val count = pluralStringResource(R.plurals.domain_card_item_count, item.count, item.count)
    val wash = remember(accent) {
        Brush.linearGradient(listOf(accent.copy(alpha = DECK_WASH_ALPHA), Color.Transparent), start = Offset.Zero, end = Offset(420f, 300f))
    }
    val press = rememberCardPress()
    // Shared, because the whole deck takes the touch and only the front sheet shows it.
    val touches = remember { MutableInteractionSource() }
    Box(
        modifier
            .fillMaxWidth()
            .height(libraryDeckHeight())
            // Not clipped, so that the sheets can fan out; the front one shows the ripple.
            .clickable(interactionSource = touches, indication = null, role = Role.Button, onClick = onClick)
    ) {
        Box(Modifier.librarySheet(2).deckSheet(2, press).clip(shape)
            .background(colors.surfaceContainerLow).border(1.dp, accent.copy(alpha = 0.32f), shape))
        Box(Modifier.librarySheet(1).deckSheet(1, press).clip(shape)
            .background(colors.surfaceContainer).border(1.dp, accent.copy(alpha = 0.32f), shape))
        Box(
            Modifier.librarySheet(0).deckSheet(0, press).clip(shape)
                .background(colors.surfaceContainerHigh)
                .background(wash)
                .border(1.dp, accent.copy(alpha = 0.5f), shape)
                // As large as the deck, which measures the touch, so that the ripple starts under the finger.
                .layout { measurable, sheet ->
                    val inset = 14.dp.roundToPx()
                    val deck = measurable.measure(Constraints.fixed(sheet.maxWidth + inset, sheet.maxHeight + inset))
                    layout(sheet.maxWidth, sheet.maxHeight) { deck.placeRelative(0, -inset) }
                }
                .indication(touches, press.indication(LocalIndication.current))
                .padding(end = 14.dp, top = 14.dp)
        ) {
            // Low enough to clear the subtitle under a 2-line title: a white icon behind it would drop below 4.5:1.
            watermark(Modifier.align(Alignment.BottomEnd).offset(x = 16.dp, y = 26.dp))
            Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(item.displayName, style = MaterialTheme.typography.titleMedium, color = colors.onSurface,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                deckSubtitle(item.displayName, item.domain)?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = colors.onSurface,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                Spacer(Modifier.weight(1f))
                Surface(shape = CircleShape, color = colors.countPill(accent), contentColor = colors.onSurface) {
                    Row(Modifier.padding(start = 6.dp, end = 10.dp, top = 3.dp, bottom = 3.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Icon(ImageVector.vectorResource(R.drawable.ic_bookmark), contentDescription = null, tint = accent, modifier = Modifier.size(16.dp))
                        Text(count, style = MaterialTheme.typography.labelMedium)
                    }
                }
            }
        }
    }
}
