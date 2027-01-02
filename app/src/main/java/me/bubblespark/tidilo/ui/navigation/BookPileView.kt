package me.bubblespark.tidilo.ui.navigation

import android.animation.ValueAnimator
import android.text.format.DateFormat
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.text
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import java.time.Year
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import me.bubblespark.tidilo.R
import me.bubblespark.tidilo.ui.components.LocalCacheVisualSource
import me.bubblespark.tidilo.ui.util.currentAppLocale

/** Above this font scale a spine has room for its date only, and the caption for its title and total. */
private const val LARGE_FONT = 1.5f

private data class BoundBook(val book: PileBook, val cloth: Color)

/**
 * The pages the user saved as a pile of books, for the free part of the navigation rail. Display only.
 *
 * Draws nothing when the place is too low for the caption and one book, as on a phone in landscape.
 */
@Composable
internal fun BookPile(books: List<PileBook>, modifier: Modifier = Modifier) {
    BoxWithConstraints(modifier, contentAlignment = Alignment.BottomCenter) {
        // The most lines that the caption takes on a narrow rail: three of title and total, and two of the sentence.
        val caption = with(LocalDensity.current) { 20.sp.toDp() * 3 + if (fontScale > LARGE_FONT) 0.dp else 16.sp.toDp() * 2 }
        if (maxHeight < 72.dp + caption) return@BoxWithConstraints
        // The ground that the books lie on.
        HorizontalDivider()
        if (books.isEmpty()) {
            Text(stringResource(R.string.book_pile_empty), Modifier.padding(bottom = 12.dp), textAlign = TextAlign.Center,
                color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        } else {
            Column(Modifier.fillMaxWidth().padding(bottom = 1.dp)) {
                Caption(books.sumOf { it.pages })
                Pile(books, Modifier.weight(1f, fill = false))
            }
        }
    }
}

@Composable
private fun Caption(total: Int) {
    Column(Modifier.fillMaxWidth().padding(bottom = 10.dp).semantics(mergeDescendants = true) {}) {
        // The total moves to a line of its own when a large font leaves no room beside the title.
        FlowRow(Modifier.fillMaxWidth(), Arrangement.SpaceBetween) {
            Text(stringResource(R.string.book_pile_title), style = MaterialTheme.typography.labelLarge)
            Text(pluralStringResource(R.plurals.book_pile_count, total, total), style = MaterialTheme.typography.labelLarge)
        }
        if (LocalDensity.current.fontScale <= LARGE_FONT) {
            Text(stringResource(R.string.book_pile_hint), color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun Pile(books: List<PileBook>, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth()) {
        val minHeight = with(LocalDensity.current) { MaterialTheme.typography.labelMedium.lineHeight.toDp() }.value + 8f
        // Each book rounds to whole pixels, so the sum can be slightly higher than calculated.
        val room = maxHeight.value - 3f
        val fitted = remember(books, room, minHeight) { fitBooks(books, room, minHeight) }
        val visuals = LocalCacheVisualSource.current
        val context = LocalContext.current
        val bound by produceState<List<BoundBook>?>(null, fitted) {
            value = fitted.map { book ->
                val accent = if (book.site.isEmpty()) Color.Unspecified else visuals.getDominantColor(context, book.site)
                BoundBook(book, bookCloth(accent, book.opened.toFloat() / book.pages))
            }
        }
        // Holds the place while the colors load, so that the caption does not move.
        Box(Modifier.fillMaxWidth().height(pileHeight(fitted, minHeight).dp + 3.dp), Alignment.BottomCenter) {
            bound?.let { DroppingBooks(it, minHeight) }
        }
    }
}

@Composable
private fun DroppingBooks(books: List<BoundBook>, minHeight: Float) {
    // Saved, so that the books do not drop again after a rotation. Closing the rail forgets it.
    var dropped by rememberSaveable { mutableStateOf(false) }
    val drops = remember { !dropped && ValueAnimator.areAnimatorsEnabled() }
    val duration = dropDuration(books.size)
    val clock = remember { Animatable(if (drops) 0f else Float.MAX_VALUE) }
    LaunchedEffect(Unit) {
        dropped = true
        if (drops) clock.animateTo(duration.toFloat(), tween(duration, easing = LinearEasing))
        // Books that appear later, when the rail grows, start later than the clock has run. They lie in place at once.
        clock.snapTo(Float.MAX_VALUE)
    }
    val starts = remember(books.size) { dropStarts(books.size) }
    val locale = currentAppLocale()
    val (monthFormat, yearFormat) = remember(locale) {
        listOf("yMMM", "y").map { DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, it), locale) }
    }
    Column(Modifier.fillMaxWidth().semantics(mergeDescendants = true) {}) {
        books.forEachIndexed { index, (book, cloth) ->
            val start = starts[books.lastIndex - index]
            val period = if (book.month == null) Year.of(book.year).format(yearFormat)
                else YearMonth.of(book.year, book.month).format(monthFormat)
            val label = if (book.until) stringResource(R.string.book_pile_until, period) else period
            val count = pluralStringResource(R.plurals.book_pile_count, book.pages, book.pages)
            // The period decides place and width, so a book lies the same way on every opening.
            val random = Random(book.year * 12 + (book.month ?: 0))
            val width = if (book.month == null || book.until) 0.98f else 0.83f + 0.12f * random.nextFloat()
            // One line only, so a count that does not fit beside the date is left out as a whole. It is still read aloud.
            FlowRow(
                Modifier
                    .padding(top = BOOK_GAP.dp)
                    .align(BiasAlignment.Horizontal(random.nextFloat() * 2f - 1f))
                    .fillMaxWidth(width)
                    .height(bookHeight(book, minHeight).dp)
                    .graphicsLayer {
                        val elapsed = clock.value - start
                        translationY = dropOffset(elapsed).dp.toPx()
                        alpha = dropAlpha(elapsed)
                    }
                    .spine(cloth)
                    .padding(horizontal = 25.dp)
                    .clearAndSetSemantics { text = AnnotatedString("$label, $count") },
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalArrangement = Arrangement.Center,
                maxLines = 1
            ) {
                Text(label, color = PileGold, overflow = TextOverflow.Ellipsis, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                if (LocalDensity.current.fontScale <= LARGE_FONT) {
                    Text(count, Modifier.padding(start = 8.dp), color = PileGold, maxLines = 1, style = MaterialTheme.typography.labelMedium)
                }
            }
        }
    }
}

/** A cloth spine seen from the side: lit from above, with a groove and two gold lines at each end. */
private fun Modifier.spine(cloth: Color): Modifier = drawWithCache {
    val corner = CornerRadius(3.dp.toPx())
    val shade = Brush.verticalGradient(
        0f to Color.White.copy(alpha = 0.16f), 0.25f to Color.White.copy(alpha = 0f),
        0.7f to Color.Black.copy(alpha = 0f), 1f to Color.Black.copy(alpha = 0.34f)
    )
    val line = Size(1.dp.toPx(), size.height)
    val groove = Color.Black.copy(alpha = 0.35f)
    val gold = PileGold.copy(alpha = 0.75f)
    onDrawBehind {
        drawRoundRect(cloth, cornerRadius = corner)
        drawRoundRect(shade, cornerRadius = corner)
        for ((inset, color) in listOf(7.dp to groove, 13.dp to gold, 16.dp to gold)) {
            drawRect(color, Offset(inset.toPx(), 0f), line)
            drawRect(color, Offset(size.width - inset.toPx() - line.width, 0f), line)
        }
    }
}
