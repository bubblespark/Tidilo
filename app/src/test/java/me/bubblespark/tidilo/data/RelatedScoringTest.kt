package me.bubblespark.tidilo.data

import kotlin.math.ln
import me.bubblespark.tidilo.ui.screens.library.BookmarkItem
import me.bubblespark.tidilo.ui.screens.library.Tag
import org.junit.Assert.assertEquals
import org.junit.Test

class RelatedScoringTest {
    private fun item(id: String, domain: String? = "$id.example", entities: List<String> = listOf("Kotlin")) =
        BookmarkItem(id, id, "https://$id.example/", "", Tag(null, null, entities), createdAt = 1, domain = domain)

    private val source = item("source")
    private val kotlin = mapOf("kotlin" to 2.0)

    @Test fun weightIsLogOfInverseFrequency() {
        val weights = relatedWeights(mapOf("kotlin" to 2, "room" to 4), total = 10)
        assertEquals(RELATED_MIN_SCORE, weights.getValue("kotlin"), 0.0)
        assertEquals(ln(3.5), weights.getValue("room"), 1e-12)
    }

    @Test fun uniqueAndOverCommonKeysHaveNoWeight() {
        val df = mapOf("unique" to 1, "pair" to 2, "limit" to 500, "common" to 501, "" to 3)
        assertEquals(setOf("pair", "limit"), relatedWeights(df, total = 10_000).keys)
    }

    @Test fun keywordCardsKeepOrderAndCapPerDomain() {
        val scored = listOf(item("a1", "a.example"), item("a2", "a.example"), item("a3", "a.example"),
            item("n1", null), item("n2", null), item("n3", null), item("b"), item("c"))
        assertEquals(listOf("a1", "a2", "n1", "n2", "n3", "b"), pickRelated(source, kotlin, scored, emptyList()).map { it.item.id })
    }

    @Test fun reasonListsTwoRarestFirstThenCount() {
        val rich = item("source", entities = listOf("Android", "Room", "Kotlin", "Jetpack Compose", "News"))
        val weights = mapOf("android" to 1.0, "room" to 3.0, "kotlin" to 2.0, "jetpackcompose" to 3.0)
        fun reason(vararg shared: String) =
            pickRelated(rich, weights, listOf(item("b", entities = shared.toList())), emptyList()).single().reason
        assertEquals(RelatedReason.Keywords("Room", "Jetpack Compose", 2), reason("android", "kotlin", "jetpack-compose", "room", "News"))
        assertEquals(RelatedReason.Keywords("Kotlin", "Android", 0), reason("Android", "Kotlin"))
        assertEquals(RelatedReason.Keywords("Kotlin", null, 0), reason("Kotlin", "News"))
    }

    @Test fun sameSiteFillDependsOnKeywordCount() {
        for ((keywords, fill) in listOf(0 to 3, 2 to 3, 3 to 2, 6 to 2)) {
            val scored = List(keywords) { item("k$it") }
            val site = scored.take(1) + List(4) { item("s$it") }
            val picked = pickRelated(source, kotlin, scored, site)
            assertEquals("$keywords keyword cards", scored.map { it.id } + List(fill) { "s$it" }, picked.map { it.item.id })
            assertEquals(fill, picked.count { it.reason == RelatedReason.SameSite })
        }
        assertEquals(emptyList<RelatedBookmark>(), pickRelated(source, emptyMap(), emptyList(), emptyList()))
    }
}
