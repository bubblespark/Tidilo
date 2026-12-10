package me.bubblespark.tidilo.service

import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerateTypedContentRequest
import com.google.mlkit.genai.prompt.TextPart
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.config.AiAnalysisMode
import me.bubblespark.tidilo.data.AiCoreUsageRepository
import me.bubblespark.tidilo.data.AiUsageStorage
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class EntityMergeChoiceTest {
    private val usage = AiCoreUsageRepository(object : AiUsageStorage {
        override fun read(): String? = null
        override fun write(value: String) = true
    })
    private val textRequests = mutableListOf<GenerateContentRequest>()
    private val typedRequests = mutableListOf<GenerateTypedContentRequest<EntityMergeAnswer>>()

    private fun model(
        structured: Boolean,
        mode: AiAnalysisMode = AiAnalysisMode.AICORE,
        text: () -> String? = { "B" },
        typed: () -> EntityMergeAnswer? = { EntityMergeAnswer("A") }
    ) = GeminiMergeChoiceModel(
        structured = structured,
        usage = usage,
        readMode = { mode },
        generateText = { textRequests += it; text() },
        generateTyped = { typedRequests += it; typed() },
        closeModel = {}
    )

    @Test
    fun parsesEachAnswerAndRejectsOthers() {
        assertEquals(MergeChoice.A, parseMergeChoice("A"))
        assertEquals(MergeChoice.B, parseMergeChoice(" b. Because..."))
        assertEquals(MergeChoice.NEITHER, parseMergeChoice("Neither"))
        assertEquals(MergeChoice.A, parseMergeChoice("\"A\""))
        assertEquals(MergeChoice.B, parseMergeChoice("(B)"))
        assertEquals(MergeChoice.NEITHER, parseMergeChoice("**neither**"))
        assertNull(parseMergeChoice("Both"))
        assertNull(parseMergeChoice(""))
        assertNull(parseMergeChoice(null))
    }

    @Test
    fun structuredPathMapsAnswer() = runBlocking {
        assertEquals(MergeChoice.A, model(structured = true).choose("p"))
        assertEquals(EntityMergeAnswer::class, typedRequests.single().outputClass)
        assertTrue(textRequests.isEmpty())
        assertEquals(MergeChoice.NEITHER, model(structured = true, typed = { EntityMergeAnswer("neither") }).choose("p"))
    }

    @Test
    fun textPathParsesAnswer() = runBlocking {
        assertEquals(MergeChoice.B, model(structured = false).choose("prompt"))
        assertEquals("prompt", (textRequests.single().contents.single().parts.single() as TextPart).textString)
        assertTrue(typedRequests.isEmpty())
    }

    @Test
    fun anyExceptionYieldsNull() = runBlocking {
        assertNull(model(structured = true, typed = { throw IllegalStateException("boom") }).choose("p"))
        assertNull(model(structured = false, text = { throw RuntimeException("boom") }).choose("p"))
        assertNull(model(structured = false, text = { "maybe" }).choose("p"))
    }

    @Test
    fun cancellationPropagates() = runBlocking {
        try {
            model(structured = false, text = { throw CancellationException("left") }).choose("p")
            fail("expected cancellation")
        } catch (_: CancellationException) {
        }
    }

    @Test
    fun disabledModeYieldsNullWithoutSdkCall() = runBlocking {
        assertNull(model(structured = true, mode = AiAnalysisMode.DISABLE).choose("p"))
        assertTrue(textRequests.isEmpty() && typedRequests.isEmpty())
    }

    private fun answering(vararg answers: MergeChoice?) = object : MergeChoiceModel {
        val prompts = mutableListOf<String>()
        override suspend fun choose(prompt: String): MergeChoice? { prompts += prompt; return answers[prompts.size - 1] }
        override fun close() {}
    }

    @Test
    fun bothOrdersMustAgree() = runBlocking {
        // Kotlin is B in the first order and A once swapped: they agree.
        val model = answering(MergeChoice.B, MergeChoice.A)
        assertEquals(MergeChoice.B, model.chooseInBothOrders("コトリン", "Kotlin", emptyList(), emptyList()))
        assertTrue(model.prompts[0].contains("A: コトリン") && model.prompts[1].contains("A: Kotlin"))
        assertEquals(MergeChoice.NEITHER, answering(MergeChoice.NEITHER, MergeChoice.NEITHER).chooseInBothOrders("x", "y", emptyList(), emptyList()))
        assertEquals(MergeChoice.UNDECIDED, answering(MergeChoice.A, MergeChoice.A).chooseInBothOrders("x", "y", emptyList(), emptyList()))
        assertEquals(MergeChoice.UNDECIDED, answering(MergeChoice.NEITHER, MergeChoice.A).chooseInBothOrders("x", "y", emptyList(), emptyList()))
        assertNull(answering(MergeChoice.A, null).chooseInBothOrders("x", "y", emptyList(), emptyList()))
        assertNull(answering(null, MergeChoice.A).chooseInBothOrders("x", "y", emptyList(), emptyList()))
    }

    @Test
    fun promptListsBothSpellingsAndAtMostThreeTitles() {
        val prompt = mergeChoicePrompt("コトリン", "Kotlin", listOf("t1", "t2", "t3", "t4"), listOf("u1"))
        assertTrue(prompt.contains("A: コトリン"))
        assertTrue(prompt.contains("B: Kotlin"))
        assertTrue(prompt.contains("t3"))
        assertFalse(prompt.contains("t4"))
        assertTrue(prompt.contains("u1"))
        assertTrue(prompt.contains("neither"))
    }
}
