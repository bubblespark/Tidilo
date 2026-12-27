package me.bubblespark.tidilo.data

import me.bubblespark.tidilo.data.db.CandidateSource
import me.bubblespark.tidilo.data.db.EntityCandidateEntity
import org.junit.Assert.assertEquals
import org.junit.Test

/** A bookmark's candidates when "JScript" is merged into "JavaScript". */
class MergeCandidatesTest {
    private fun tag(position: Int, value: String) = EntityCandidateEntity("a", position, value)
    private fun name(position: Int, value: String, percentage: Double) =
        EntityCandidateEntity("a", position, value, source = CandidateSource.MODEL, percentage = percentage)

    private fun merge(vararg before: EntityCandidateEntity, owned: Set<String> = emptySet()) =
        mergeCandidates(before.toList(), owned, "jscript", "javascript", "JavaScript")

    @Test fun twoNamesOfTheModelBecomeOneWithTheHigherPercentage() {
        assertEquals(listOf(name(0, "JavaScript", 0.9)), merge(name(0, "JScript", 0.9), name(1, "JavaScript", 0.6)))
        assertEquals(listOf(name(0, "JavaScript", 0.9)), merge(name(0, "JavaScript", 0.9), name(1, "JScript", 0.6)))
        assertEquals(listOf(name(0, "JavaScript", 0.8)), merge(name(0, "JScript", 0.8)))
    }

    @Test fun sourcesStayApart() {
        assertEquals(listOf(name(0, "JavaScript", 0.9), tag(1, "JavaScript"), tag(2, "Rust")),
            merge(name(0, "JScript", 0.9), tag(0, "JavaScript"), tag(1, "JScript"), tag(2, "Rust")))
        assertEquals(listOf(name(0, "JavaScript", 0.6), tag(1, "JavaScript")), merge(name(0, "JavaScript", 0.6), tag(0, "JScript")))
    }

    @Test fun aKeywordOfTheBookmarkNeedsNoCandidate() =
        assertEquals(listOf(tag(0, "Rust")), merge(name(0, "JScript", 0.9), tag(0, "JScript"), tag(1, "Rust"), owned = setOf("javascript")))
}
