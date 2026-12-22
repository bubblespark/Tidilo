package me.bubblespark.tidilo.data

import java.text.Collator
import java.util.Locale
import me.bubblespark.tidilo.data.db.CollectionWithCount

/** How the collections that are not pinned are listed. The names are stored in preferences. */
enum class CollectionSort { NEWEST, NAME, COUNT }

/** Pinned collections first, the earliest pin on top, then the rest by [sort]. Expects newest first, which also breaks ties. */
internal fun List<CollectionWithCount>.ordered(sort: CollectionSort): List<CollectionWithCount> {
    val (pinned, rest) = partition { it.collection.pinnedAt != null }
    return pinned.sortedBy { it.collection.pinnedAt } + when (sort) {
        CollectionSort.NEWEST -> rest
        CollectionSort.NAME -> rest.sortedWith(compareBy(libraryNameComparator()) { it.collection.title })
        CollectionSort.COUNT -> rest.sortedByDescending { it.count }
    }
}

/** The name order of every Library list: ASCII first, then Japanese collation. */
internal fun libraryNameComparator(): Comparator<String> =
    compareBy<String> { (it.firstOrNull()?.code ?: Int.MAX_VALUE) >= 128 }.thenComparing(Collator.getInstance(Locale.JAPANESE)::compare)
