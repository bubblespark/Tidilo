package me.bubblespark.tidilo.service

import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.parser.PreparedArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaggingSessionPromptTest {
    private fun article(url: String = "https://example.com/kotlin", title: String = "Kotlin Flow guide") = PreparedArticle(
        url = url, title = title, siteName = "Example Site", description = "About flows",
        bodySnippet = "Flows are cold streams.", ogImageUrl = null, isPrivate = false
    )

    @Test
    fun prefixHoldsInstructionsOnly() {
        val prompt = buildTaggingPrompt(listOf("Jetpack Compose", "Kotlin"), article(), structured = false)
        (Category.entries.map { it.id } + Subcategory.entries.map { it.id }).forEach {
            assertTrue(it, it in prompt.prefix)
        }
        assertFalse("Jetpack Compose" in prompt.prefix)
        assertFalse("https://example.com/kotlin" in prompt.prefix)
        assertFalse("Kotlin Flow guide" in prompt.prefix)
        listOf("Jetpack Compose, Kotlin", "https://example.com/kotlin", "Example Site", "Kotlin Flow guide", "About flows", "Flows are cold streams.")
            .forEach { assertTrue(it, it in prompt.suffix) }
    }

    @Test
    fun prefixIsIdenticalAcrossPages() {
        listOf(true, false).forEach { structured ->
            assertEquals(
                buildTaggingPrompt(listOf("Android"), article(), structured).prefix,
                buildTaggingPrompt(emptyList(), article("https://other.example/x", "Other"), structured).prefix
            )
        }
    }

    @Test
    fun emptyVocabularyOmitsPreferredSpellingsLine() {
        assertFalse("Preferred spellings" in buildTaggingPrompt(emptyList(), article(), structured = false).full)
    }

    @Test
    fun promptNeverAsksForASummary() {
        listOf(true, false).forEach { structured ->
            assertFalse(buildTaggingPrompt(listOf("Kotlin"), article(), structured).full.contains("summary", ignoreCase = true))
        }
    }

    @Test
    fun structuredPromptOmitsOutputFormat() {
        assertFalse("[Output Format]" in buildTaggingPrompt(emptyList(), article(), structured = true).prefix)
        assertTrue("[Output Format]" in buildTaggingPrompt(emptyList(), article(), structured = false).prefix)
    }

    @Test
    fun parsesFencedJson() {
        val raw = "```json\n{\"category\":\"Reference\",\"subcategory\":\"Tech\",\"entities\":[\"Kotlin\",\"Flow\"]}\n```"
        assertEquals(TaggingProposal(listOf("Kotlin", "Flow"), "Reference", "Tech"), parseTaggingJson(raw))
    }

    @Test
    fun invalidAxisBecomesNull() {
        val proposal = parseTaggingJson("{\"category\":\"Blog\",\"subcategory\":\"tech\",\"entities\":[]}")!!
        assertNull(proposal.category)
        assertEquals("Tech", proposal.subcategory)
    }

    @Test
    fun entitiesPassTheAutomaticNoisePolicy() {
        val proposal = parseTaggingJson("{\"entities\":[\"2026\",\"Kotlin\",\"kotlin\",\"latest\"]}")!!
        assertEquals(listOf("Kotlin"), proposal.entities)
    }

    @Test
    fun garbageReturnsNull() {
        assertNull(parseTaggingJson("I cannot help"))
    }

    @Test
    fun typedOutputMapsLikeJson() {
        assertEquals(
            TaggingProposal(listOf("Kotlin"), "Reference", "Tech"),
            SessionTagging(listOf("Kotlin"), "reference", "TECH").toProposal()
        )
    }
}
