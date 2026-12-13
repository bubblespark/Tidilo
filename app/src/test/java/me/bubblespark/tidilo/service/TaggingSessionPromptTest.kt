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
            assertEquals(
                buildTaggingPrompt(listOf("Android"), article(), structured, AppLanguage.JAPANESE).prefix,
                buildTaggingPrompt(emptyList(), article("https://other.example/x", "Other"), structured, AppLanguage.JAPANESE).prefix
            )
        }
    }

    @Test
    fun emptyVocabularyOmitsPreferredSpellingsLine() {
        assertFalse("Preferred spellings" in buildTaggingPrompt(emptyList(), article(), structured = false).full)
    }

    @Test
    fun detailAndSessionShareTheirRules() {
        fun rules(structured: Boolean, language: AppLanguage?) =
            buildTaggingPrompt(emptyList(), article(), structured, language).prefix
                .substringAfter("[Category Guidelines]").substringBefore("[Output Format]")
        listOf(true, false).forEach { structured ->
            AppLanguage.entries.forEach { assertEquals(rules(structured, null), rules(structured, it)) }
        }
    }

    @Test
    fun rulesKeepTheDetailedGuidance() {
        val rules = buildTaggingPrompt(emptyList(), article(), structured = true).prefix
        listOf(
            "- Tech: Software, hardware, AI, programming, IT gadgets, engineering, internet infrastructure.",
            "- Education: Academic subjects, language learning, tutorials, study resources, qualifications, courses.",
            "- Extract between 2 to 10 specific noun keywords",
            "STRICTLY PROHIBIT the following noise expressions"
        ).forEach { assertTrue(it, it in rules) }
    }

    @Test
    fun onlyDetailAsksForASummary() {
        listOf(true, false).forEach { structured ->
            val session = buildTaggingPrompt(listOf("Kotlin"), article(), structured).full
            assertFalse("[Summary Rules]" in session)
            assertFalse("\"summary\":" in session)
            assertTrue(session.endsWith("Content: Flows are cold streams."))
            mapOf(AppLanguage.JAPANESE to "Language: Japanese.", AppLanguage.ENGLISH to "Language: English.").forEach { (language, line) ->
                val detail = buildTaggingPrompt(listOf("Kotlin"), article(), structured, language).full
                listOf("[Summary Rules]", line, "NOT the dictionary definition of the subject").forEach { assertTrue(it, it in detail) }
                assertEquals(!structured, "\"summary\":" in detail)
                val reminder = "Write the summary in ${line.substringAfter(": ").removeSuffix(".")},"
                assertTrue(reminder, reminder in detail.substringAfter("Content: Flows are cold streams."))
            }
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
        assertEquals(listOf("PostgreSQL") + parts, SessionTagging(listOf("PostgreSQL", joined)).toProposal().entities)
        assertEquals(listOf("PostgreSQL") + parts, DetailTagging(listOf("PostgreSQL", joined)).toProposal().entities)

        val nine = ('A'..'I').map(Char::toString)
        assertEquals(nine + "Linux", SessionTagging(nine + joined).toProposal().entities)
        assertEquals(listOf("Linux", "macOS"), SessionTagging(listOf("「Linux」「macOS」")).toProposal().entities)
        assertEquals(listOf("「A", "B」"), SessionTagging(listOf("「A", "B」")).toProposal().entities)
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
        val proposal = parseTaggingJson(
            "{\"entities\":[\"2026\",\"Kotlin\",\"kotlin\",\"latest\",\"engineering\",\"software development\",\"patterns\",\"webassembly/spec/issues/\",\"https://example.com/a\",\"CI/CD\",\"Design Patterns\"]}"
        )!!
        assertEquals(listOf("Kotlin", "CI/CD", "Design Patterns"), proposal.entities)
        assertEquals(
            listOf("Kotlin", "TCP/IP", "Design Patterns"),
            SessionTagging(listOf("Kotlin", "Development", "types", "webassembly/spec/issues/", "TCP/IP", "Design Patterns")).toProposal().entities
        )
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
    fun typedOutputMapsLikeJson() {
        assertEquals(
            TaggingProposal(listOf("Kotlin"), "Reference", "Tech"),
            SessionTagging(listOf("Kotlin"), "reference", "TECH").toProposal()
        )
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
        val guidelines = buildTaggingPrompt(emptyList(), article(), structured = true).prefix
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
