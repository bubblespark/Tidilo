package me.bubblespark.tidilo.ui.screens.library

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.ceil
import me.bubblespark.tidilo.ui.components.LoadingFade
import me.bubblespark.tidilo.ui.screens.discover.PLATE_RATIO
import me.bubblespark.tidilo.ui.screens.discover.PlateSize

/** Columns and gaps of each Library layout, shared with its loading state so that nothing moves when the content arrives. */
internal object LibraryGrid {
    val PlateColumns = GridCells.Adaptive(LibraryPlateMinCellWidth)
    val PlateGap = 16.dp
    val PlateLineGap = 20.dp
    val RowGap = 4.dp
    val DeckColumns = GridCells.Fixed(2)
    val DeckGap = 12.dp
    val CollectionGap = 14.dp
}

internal enum class LibraryLoadingShape { PLATES, ROWS, DECKS, COLLECTIONS }

/** More than fit on any screen; only those that fit are composed. */
private const val PlaceholderCount = 60

/**
 * The loading state of Library in the [shape] of the content that follows. It stands still and does not scroll.
 * [leadingContent] is the scope row of Newest first, which stays usable. Once the content is there, its own row takes over
 * and only the place of this one is kept: the chip is translucent, so two of them would look darker.
 */
@Composable
internal fun LibraryLoading(
    shape: LibraryLoadingShape,
    contentPadding: PaddingValues,
    fade: LoadingFade,
    leadingContent: (@Composable () -> Unit)? = null
) {
    val modifier = Modifier.fillMaxSize().then(if (fade.leaving) Modifier.clearAndSetSemantics {} else Modifier)
    val layer = fade.loadingLayer
    val scope: (@Composable () -> Unit)? = leadingContent?.let { row ->
        { if (fade.leaving) Spacer(Modifier.height(rememberNewestFirstScopeRowHeight())) else row() }
    }
    when (shape) {
        LibraryLoadingShape.PLATES -> LazyVerticalGrid(
            LibraryGrid.PlateColumns, modifier, contentPadding = contentPadding, userScrollEnabled = false,
            horizontalArrangement = Arrangement.spacedBy(LibraryGrid.PlateGap),
            verticalArrangement = Arrangement.spacedBy(LibraryGrid.PlateLineGap)
        ) {
            if (scope != null) item(key = NewestFirstScopeKey, span = { GridItemSpan(maxLineSpan) }, contentType = NewestFirstScopeKey) {
                scope()
            }
            items(PlaceholderCount, key = { it }, contentType = { "plate_placeholder" }) { PlateCardPlaceholder(layer) }
        }
        LibraryLoadingShape.ROWS -> LazyColumn(
            modifier, contentPadding = contentPadding, userScrollEnabled = false,
            verticalArrangement = Arrangement.spacedBy(LibraryGrid.RowGap)
        ) {
            if (scope != null) item(key = NewestFirstScopeKey, contentType = NewestFirstScopeKey) { scope() }
            items(PlaceholderCount, key = { it }, contentType = { "row_placeholder" }) { PlateRowPlaceholder(layer) }
        }
        LibraryLoadingShape.DECKS -> LazyVerticalGrid(
            LibraryGrid.DeckColumns, modifier, contentPadding = contentPadding, userScrollEnabled = false,
            horizontalArrangement = Arrangement.spacedBy(LibraryGrid.DeckGap),
            verticalArrangement = Arrangement.spacedBy(LibraryGrid.DeckGap)
        ) {
            items(PlaceholderCount, key = { it }, contentType = { "deck_placeholder" }) {
                Box(layer.fillMaxWidth().height(libraryDeckHeight())) {
                    for (depth in 2 downTo 0) SheetPlaceholder(depth, Modifier.librarySheet(depth))
                }
            }
        }
        LibraryLoadingShape.COLLECTIONS -> LazyColumn(
            modifier, contentPadding = contentPadding, userScrollEnabled = false,
            verticalArrangement = Arrangement.spacedBy(LibraryGrid.CollectionGap)
        ) {
            items(PlaceholderCount, key = { it }, contentType = { "collection_placeholder" }) {
                val sheetHeight = collectionSheetHeight()
                Box(layer.fillMaxWidth().height(collectionDeckHeight(sheetHeight))) {
                    for (depth in 2 downTo 0) SheetPlaceholder(depth, Modifier.collectionSheet(depth, sheetHeight))
                }
            }
        }
    }
}

/** Like [LibraryPlateCard] with a title of two lines. */
@Composable
private fun PlateCardPlaceholder(modifier: Modifier) {
    val type = MaterialTheme.typography
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        PlatePlaceholder(Modifier.fillMaxWidth().padding(bottom = 6.dp))
        LinePlaceholder(type.labelMedium, 0.4f)
        Column {
            LinePlaceholder(type.titleSmall, 0.95f)
            LinePlaceholder(type.titleSmall, 0.7f)
        }
        LinePlaceholder(type.labelMedium, 0.3f)
    }
}

/** Like [LibraryPlateRow] with a title of two lines. */
@Composable
private fun PlateRowPlaceholder(modifier: Modifier) {
    val type = MaterialTheme.typography
    Row(
        modifier.fillMaxWidth().padding(vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        PlatePlaceholder(Modifier.width(PlateSize.XS.width))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Column {
                LinePlaceholder(type.titleSmall, 0.95f)
                LinePlaceholder(type.titleSmall, 0.6f)
            }
            LinePlaceholder(type.labelMedium, 0.45f)
        }
    }
}

/** The color of a plate whose image is still loading. */
@Composable
private fun PlatePlaceholder(modifier: Modifier) {
    Spacer(modifier.aspectRatio(PLATE_RATIO).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceContainerHigh))
}

/** A sheet of a deck without the accent, which is not known yet. */
@Composable
private fun SheetPlaceholder(depth: Int, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val type = MaterialTheme.typography
    val shape = MaterialTheme.shapes.largeIncreased
    val color = when (depth) {
        2 -> colors.surfaceContainerLow
        1 -> colors.surfaceContainer
        else -> colors.surfaceContainerHigh
    }
    Box(modifier.clip(shape).background(color).border(1.dp, colors.outlineVariant.copy(alpha = 0.5f), shape)) {
        if (depth == 0) Column(Modifier.fillMaxSize().padding(14.dp)) {
            LinePlaceholder(type.titleMedium, 0.6f)
            LinePlaceholder(type.bodySmall, 0.4f)
            Spacer(Modifier.weight(1f))
            Spacer(Modifier.size(72.dp, 24.dp).background(lineColor(), CircleShape))
        }
    }
}

@Composable
private fun lineColor() = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.14f)

/** A bar as tall as the letters of a line in [style], in the space of that line. */
@Composable
private fun LinePlaceholder(style: TextStyle, fraction: Float) {
    val color = lineColor()
    // As Text does: the line keeps its ratio to the letters at large font scales, and is rounded up to whole pixels.
    val height = with(LocalDensity.current) { ceil(style.fontSize.toPx() * style.lineHeight.value / style.fontSize.value).toDp() }
    Spacer(Modifier.fillMaxWidth().height(height).drawBehind {
        val bar = Size(size.width * fraction, size.height * 0.6f)
        val left = if (layoutDirection == LayoutDirection.Rtl) size.width - bar.width else 0f
        drawRoundRect(color, Offset(left, (size.height - bar.height) / 2), bar, CornerRadius(bar.height / 2))
    })
}
