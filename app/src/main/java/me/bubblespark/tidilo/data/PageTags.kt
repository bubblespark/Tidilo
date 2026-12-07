package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.parser.PageTagSource

/** Most page tags kept per page, after splitting and noise filtering. */
const val MAX_PAGE_TAGS = 5

private val PAGE_TAG_DELIMITERS = Regex("[,、，]")

/**
 * Turns raw publisher keyword values into entity candidates: delimited values are split on
 * `,`, `、`, and `，`, whole values are kept intact, and the result passes the automatic noise policy.
 */
fun selectPageTags(sources: List<PageTagSource>): List<String> =
    EntityTagPolicy.filterAutomatic(
        sources.flatMap { if (it.delimited) it.value.split(PAGE_TAG_DELIMITERS) else listOf(it.value) },
        MAX_PAGE_TAGS
    )
