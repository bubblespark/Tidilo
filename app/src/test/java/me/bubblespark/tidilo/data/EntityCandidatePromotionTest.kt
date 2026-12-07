package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.CandidateHolder
import org.junit.Assert.assertEquals
import org.junit.Test

class EntityCandidatePromotionTest {
    private fun public(id: String, entityCount: Int = 0) = CandidateHolder(id, "Kotlin", isPrivate = false, entityCount = entityCount)
    private fun private(id: String) = CandidateHolder(id, "Kotlin", isPrivate = true, entityCount = 0)

    @Test fun singleHolderWithoutEntityIsNotPromoted() {
        assertEquals(emptyList<String>(), promotionTargets(listOf(public("a")), emptyList()))
        assertEquals(emptyList<String>(), promotionTargets(listOf(private("p")), emptyList()))
    }

    @Test fun twoNonPrivateHoldersAreBothPromoted() {
        assertEquals(listOf("a", "b"), promotionTargets(listOf(public("a"), public("b")), emptyList()))
    }

    @Test fun privateOnlyEvidenceNeverPromotesNonPrivate() {
        assertEquals(listOf("p"), promotionTargets(listOf(public("a"), private("p")), emptyList()))
    }

    @Test fun privateEntityDoesNotCountForNonPrivate() {
        assertEquals(listOf("p"), promotionTargets(listOf(public("a"), private("p")), listOf(true)))
        assertEquals(emptyList<String>(), promotionTargets(listOf(public("a")), listOf(true)))
    }

    @Test fun nonPrivateEntityPromotesEveryHolder() {
        assertEquals(listOf("a", "p"), promotionTargets(listOf(public("a"), private("p")), listOf(false)))
    }

    @Test fun holderAtLimitIsSkipped() {
        assertEquals(listOf("b"), promotionTargets(listOf(public("a", entityCount = EntityTagPolicy.MAX_ENTITIES), public("b", 9)), emptyList()))
    }
}
