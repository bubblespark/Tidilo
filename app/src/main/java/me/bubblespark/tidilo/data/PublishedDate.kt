package me.bubblespark.tidilo.data

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo

/** Where a publication date was read. Stored by name in Room and in backups, so the names must not change. */
enum class PublishedSource {
    /** Stated by the page for machines, or in its URL. */
    PAGE,
    FEED,
    /** Text next to the title; an estimate. */
    TEXT
}

/**
 * When a page was published. [at] is in epoch milliseconds; with [dateOnly] it is 00:00 UTC of a day without a time
 * zone, which must be read in UTC so that it stays the same day on every device.
 */
@Immutable
data class PublishedDate(
    @ColumnInfo(name = "publishedAt") val at: Long,
    @ColumnInfo(name = "publishedDateOnly") val dateOnly: Boolean,
    @ColumnInfo(name = "publishedSource") val source: PublishedSource
)

/** A date the page states wins over [known] (the feed's, or an earlier attempt's); an estimate only fills a gap. */
internal fun preferredPublished(page: PublishedDate?, known: PublishedDate?): PublishedDate? =
    if (page?.source == PublishedSource.TEXT) known ?: page else page ?: known
