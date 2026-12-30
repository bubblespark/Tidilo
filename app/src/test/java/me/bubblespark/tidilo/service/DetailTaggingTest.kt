package me.bubblespark.tidilo.service

import com.google.mlkit.genai.common.GenAiException
import com.google.mlkit.genai.common.GenAiException.ErrorCode
import com.google.mlkit.genai.prompt.Feature
import com.google.mlkit.genai.prompt.GenerateContentRequest
import com.google.mlkit.genai.prompt.GenerateTypedContentRequest
import com.google.mlkit.genai.prompt.GenerativeModel
import com.google.mlkit.genai.prompt.TextPart
import java.lang.reflect.Proxy
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.LibraryVocabulary
import me.bubblespark.tidilo.parser.WebArticleExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Requests and proposals of Detail AI review. */
class DetailTaggingTest {
    private val proposal = TaggingProposal(listOf("Kotlin"), "Reference", "Tech", "S")
    private val textRequests = mutableListOf<GenerateContentRequest>()
    private val typedRequests = mutableListOf<GenerateTypedContentRequest<DetailTagging>>()

    private fun request(structured: Boolean, text: () -> String? = { null }, typed: () -> DetailTagging? = { null }) = runBlocking {
        requestDetailTagging("PROMPT", structured, { textRequests += it; text() }, { typedRequests += it; typed() })
    }

    private fun result(body: String, proposal: TaggingProposal, vocabulary: LibraryVocabulary = LibraryVocabulary(emptyList(), emptyMap()),
        spellings: Map<String, String> = emptyMap()) =
        GeminiTaggingService.proposalResult(
            GeminiTaggingService.ProposalInput(
                WebArticleExtractor.extractHtml("https://example.com/post", "<title>Title</title><p>$body</p>"), vocabulary
            ),
            proposal, spellings
        )

    @Test
    fun structuredOutputUsesTheDetailSchema() {
        assertEquals(proposal, request(structured = true, typed = { DetailTagging(listOf("Kotlin"), "Reference", "Tech", "S") }))
        assertEquals(DetailTagging::class, typedRequests.single().outputClass)
        assertTrue(textRequests.isEmpty())
    }

    @Test
    fun withoutStructuredOutputParsesText() {
        val json = """{"summary":"S","category":"Reference","subcategory":"Tech","entities":["Kotlin"]}"""
        assertEquals(proposal, request(structured = false, text = { json }))
        val sent = textRequests.single()
        assertEquals("PROMPT", (sent.contents.single().parts.single() as TextPart).textString)
        assertTrue(typedRequests.isEmpty())
    }

    @Test
    fun aFailedFeatureLookupMeansNoStructuredOutput() = runBlocking {
        assertTrue(modelWithFeatures { listOf(Feature.STRUCTURED_OUTPUT) }.supportsStructuredOutput())
        assertFalse(modelWithFeatures { emptyList() }.supportsStructuredOutput())
        assertFalse(modelWithFeatures { throw IllegalStateException("old AICore") }.supportsStructuredOutput())
        val cancelled = runCatching { modelWithFeatures { throw CancellationException("stop") }.supportsStructuredOutput() }
        assertTrue(cancelled.exceptionOrNull() is CancellationException)
    }

    private fun modelWithFeatures(features: () -> List<Int>): GenerativeModel = Proxy.newProxyInstance(
        GenerativeModel::class.java.classLoader, arrayOf(GenerativeModel::class.java)
    ) { _, method, _ ->
        if (method.name == "getAvailableFeatures") features() else throw AssertionError("Unexpected model call: ${method.name}")
    } as GenerativeModel

    @Test
    fun unreadableResponseIsNull() {
        assertNull(request(structured = false, text = { "I cannot help" }))
        assertNull(request(structured = false))
        assertNull(request(structured = true))
    }

    @Test
    fun emptyObjectIsAParsedProposalWithoutFields() {
        val parsed = request(structured = false, text = { "{}" })!!
        assertEquals(TaggingResult(null, null, null), result("Body", parsed))
    }

    @Test
    fun sdkErrorsAreThrownAfterOneCall() {
        for (code in listOf(ErrorCode.BUSY, ErrorCode.STRUCTURED_OUTPUT_MAX_TOKENS_ERROR)) {
            typedRequests.clear()
            val error = runCatching { request(structured = true, typed = { throw GenAiException("e", null, code) }) }.exceptionOrNull()
            assertEquals(code, (error as GenAiException).errorCode)
            assertEquals(1, typedRequests.size)
        }
    }

    @Test
    fun keepsEveryProposalAndMarksTheOnesInTheText() {
        assertEquals(
            listOf(ProposedKeyword("React", inText = false), ProposedKeyword("Kotlin", inText = true)),
            result("Learn Kotlin", TaggingProposal(listOf("React", "Kotlin"), null, null)).keywords
        )
        val aliased = LibraryVocabulary(listOf("Kubernetes"), mapOf("k8s" to "kubernetes"))
        assertEquals(listOf(ProposedKeyword("Kubernetes", inText = true)),
            result("Running k8s", TaggingProposal(listOf("Kubernetes"), null, null), aliased).keywords)
    }

    /** Without vocabulary aliases, as for an alias that is hidden with Private content. */
    @Test
    fun inTextIsDecidedBeforeResolving() {
        assertEquals(listOf(ProposedKeyword("Kotlin", inText = true)),
            result("コトリン 入門", TaggingProposal(listOf("コトリン"), null, null), spellings = mapOf("コトリン" to "Kotlin")).keywords)
    }

    @Test
    fun proposalsThatResolveToOneEntityMerge() {
        assertEquals(listOf(ProposedKeyword("Kotlin", inText = true), ProposedKeyword("Go", inText = false)),
            resolveKeywords(listOf("kotlin", "Go", "コトリン"), inText = setOf("コトリン"),
                spellings = mapOf("kotlin" to "Kotlin", "コトリン" to "Kotlin")))
    }

    @Test
    fun unknownAxisIsNoProposal() {
        val parsed = request(structured = false, text = { """{"category":"Blog","subcategory":"Tech"}""" })!!
        assertEquals(TaggingResult(null, null, "Tech"), result("Body", parsed))
    }

    @Test
    fun dropsUngroundedPromptExamplesAndKeepsMentionedOnes() {
        assertEquals(
            listOf(ProposedKeyword("WebAssembly", inText = true), ProposedKeyword("React", inText = false)),
            result("WebAssembly specification", TaggingProposal(listOf("WebAssembly", "MDN", "Android Docs", "Wikipedia", "React"), null, null)).keywords
        )
        assertEquals(
            listOf(ProposedKeyword("MDN", inText = true), ProposedKeyword("Wikipedia", inText = true)),
            result("About Wikipedia and MDN", TaggingProposal(listOf("MDN", "Android Docs", "Wikipedia"), null, null)).keywords
        )
        val aliased = LibraryVocabulary(listOf("Wikipedia"), mapOf("ウィキペディア" to "wikipedia"))
        assertEquals(
            listOf(ProposedKeyword("Wikipedia", inText = true)),
            result("ウィキペディアの記事", TaggingProposal(listOf("Wikipedia"), null, null), aliased).keywords
        )
        assertEquals(
            listOf(ProposedKeyword("X", inText = true), ProposedKeyword("Twitter", inText = true)),
            result("X（旧Twitter）の投稿", TaggingProposal(listOf("X", "Twitter"), null, null)).keywords
        )
        assertEquals(
            emptyList<ProposedKeyword>(),
            result("XML parser", TaggingProposal(listOf("X"), null, null)).keywords
        )
    }
}
