package me.bubblespark.tidilo.service

import me.bubblespark.tidilo.config.AppLanguage
import me.bubblespark.tidilo.data.Category
import me.bubblespark.tidilo.data.Subcategory
import me.bubblespark.tidilo.parser.PreparedArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TaggingPromptTest {
    private val article = PreparedArticle(
        url = "https://example.com/kotlin", title = "Kotlin Flow guide", siteName = "Example Site", description = "About flows",
        bodySnippet = "Flows are cold streams.", ogImageUrl = null, isPrivate = false
    )

    private fun prompt(vocabulary: List<String> = emptyList(), structured: Boolean = false, language: AppLanguage = AppLanguage.ENGLISH) =
        buildTaggingPrompt(vocabulary, article, structured, language)

    @Test
    fun instructionsComeBeforeThePageAndItsSpellings() {
        val (instructions, page) = prompt(listOf("Jetpack Compose", "Kotlin")).split("Preferred spellings: ")
        (Category.entries.map { it.id } + Subcategory.entries.map { it.id }).forEach { assertTrue(it, it in instructions) }
        listOf("Jetpack Compose, Kotlin", "https://example.com/kotlin", "Example Site", "Kotlin Flow guide", "About flows", "Flows are cold streams.")
            .forEach {
                assertTrue(it, it in page)
                assertFalse(it, it in instructions)
            }
    }

    @Test
    fun emptyVocabularyOmitsPreferredSpellingsLine() {
        assertFalse("Preferred spellings" in prompt())
    }

    @Test
    fun rulesKeepTheDetailedGuidance() {
        val rules = prompt(structured = true)
        listOf(
            "- Tech: Software, hardware, AI, programming, IT gadgets, engineering, internet infrastructure.",
            "- Education: Academic subjects, language learning, tutorials, study resources, qualifications, courses.",
            "- Extract between 2 to 10 specific noun keywords",
            "STRICTLY PROHIBIT the following noise expressions"
        ).forEach { assertTrue(it, it in rules) }
    }

    @Test
    fun asksForASummaryInTheLanguageOfTheScreen() {
        for (structured in listOf(true, false)) for ((language, name) in listOf(AppLanguage.JAPANESE to "Japanese", AppLanguage.ENGLISH to "English")) {
            val prompt = prompt(listOf("Kotlin"), structured, language)
            listOf("[Summary Rules]", "Language: $name.", "NOT the dictionary definition of the subject").forEach { assertTrue(it, it in prompt) }
            assertEquals(!structured, "\"summary\":" in prompt)
            assertTrue(name, "Write the summary in $name," in prompt.substringAfter("Content: Flows are cold streams."))
        }
    }

    @Test
    fun summaryIsParsedAndBlankIsNoProposal() {
        assertEquals("S", parseTaggingJson("{\"summary\":\" S \"}")!!.summary)
        listOf("{}", "{\"summary\":\"  \"}", "{\"summary\":null}").forEach { assertNull(it, parseTaggingJson(it)!!.summary) }
        assertEquals(
            TaggingProposal(listOf("Kotlin"), "Reference", "Tech", "S"),
            DetailTagging(listOf("Kotlin"), "reference", "TECH", "S").toProposal()
        )
        assertNull(DetailTagging(summary = " ").toProposal().summary)
    }

    @Test
    fun spellingVariantsAreMergedBeforeTheTenEntityLimit() {
        val raw = """{"entities":["GitHub","git-hub","git_hub","git.hub","Git Hub","A","B","C","D","E","F","G","H","I","J"]}"""
        assertEquals(listOf("GitHub", "A", "B", "C", "D", "E", "F", "G", "H", "I"), parseTaggingJson(raw)!!.entities)
    }

    @Test
    fun joinedKeywordsBecomeSeparateProposals() {
        val joined = "Linux」「macOS」「FreeBSD」「OpenBSD」「NetBSD"
        val parts = listOf("Linux", "macOS", "FreeBSD", "OpenBSD", "NetBSD")
        assertEquals(listOf("PostgreSQL") + parts, parseTaggingJson("{\"entities\":[\"PostgreSQL\",\"$joined\"]}")!!.entities)
        assertEquals(listOf("PostgreSQL") + parts, DetailTagging(listOf("PostgreSQL", joined)).toProposal().entities)

        val nine = ('A'..'I').map(Char::toString)
        assertEquals(nine + "Linux", DetailTagging(nine + joined).toProposal().entities)
        assertEquals(listOf("Linux", "macOS"), DetailTagging(listOf("「Linux」「macOS」")).toProposal().entities)
        assertEquals(listOf("「A", "B」"), DetailTagging(listOf("「A", "B」")).toProposal().entities)
    }

    @Test
    fun structuredPromptOmitsOutputFormat() {
        assertFalse("[Output Format]" in prompt(structured = true))
        assertTrue("[Output Format]" in prompt(structured = false))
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
        val proposal = parseTaggingJson(
            "{\"entities\":[\"2026\",\"Kotlin\",\"kotlin\",\"latest\",\"engineering\",\"software development\",\"patterns\",\"webassembly/spec/issues/\",\"https://example.com/a\",\"CI/CD\",\"Design Patterns\"]}"
        )!!
        assertEquals(listOf("Kotlin", "CI/CD", "Design Patterns"), proposal.entities)
        assertEquals(
            listOf("Kotlin", "CI/CD", "Software Engineering at Google"),
            DetailTagging(listOf("Kotlin", "user", "module", "https://example.com/a", "CI/CD", "Software Engineering at Google")).toProposal().entities
        )
    }

    @Test
    fun garbageReturnsNull() {
        assertNull(parseTaggingJson("I cannot help"))
    }

    @Test
    fun dropsUngroundedCategoryExamplesOnly() {
        val examples = listOf(
            "Pixiv", "YouTube", "GitHub", "Figma", "Amazon", "X/Twitter", "X", "Twitter",
            "Reddit", "Discord", "MDN", "Android Docs", "Wikipedia", "mdn", "android-docs"
        )
        assertEquals(
            listOf("WebAssembly", "React"),
            dropUngroundedPromptExamples(listOf("WebAssembly") + examples + "React", grounded = emptySet())
        )
        assertEquals(
            listOf("Android Docs", "Wikipedia", "React"),
            dropUngroundedPromptExamples(listOf("MDN", "Android Docs", "Wikipedia", "React"), grounded = setOf("wikipedia", "androiddocs"))
        )
    }

    @Test
    fun everyCategoryGuidelineExampleNameIsDroppedWhenUngrounded() {
        val guidelines = prompt(structured = true)
            .substringAfter("[Category Guidelines]")
            .substringBefore("[Subcategory Rules]")
        val examples = Regex("""\(e\.g\., ([^)]+)\)""").findAll(guidelines)
            .flatMap { it.groupValues[1].split(", ") }
            .filter { it.first().isUpperCase() }
            .flatMap { if ('/' in it) listOf(it) + it.split('/') else listOf(it) }
            .toList()
        assertTrue(examples.isNotEmpty())
        assertEquals(emptyList<String>(), dropUngroundedPromptExamples(examples, grounded = emptySet()))
    }
}
