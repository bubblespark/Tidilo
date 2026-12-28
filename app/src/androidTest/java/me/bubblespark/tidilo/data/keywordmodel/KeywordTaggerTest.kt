package me.bubblespark.tidilo.data.keywordmodel

import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

class KeywordTaggerTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()

    /**
     * The tiny model gives every kind the same score where the id is small beside the largest one, and none elsewhere.
     * So the first two pieces and unknown characters become marks, and the last piece does not.
     */
    @Test
    fun marksPointAtTheOriginalText() {
        val root = File(instrumentation.targetContext.cacheDir, "keyword-tagger-test")
        try {
            val folder = File(root, "1").apply { mkdirs() }
            instrumentation.context.assets.open("tiny-keyword-model.onnx").use { model ->
                File(folder, KeywordModelStore.MODEL_FILE).outputStream().use(model::copyTo)
            }
            val vocabulary = listOf("▁Foo", "▁Café") + List(3_000) { "filler$it" } + "▁bar"
            File(folder, KeywordModelStore.VOCAB_FILE).writeText(vocabulary.joinToString("") { "$it\t-5\n" })
            val store = KeywordModelStore(root, WANTED_KEYWORD_MODEL, null) { error("Not used") }

            val marks = store.openTagger()!!.use {
                // Full-width letters, an accent of its own, and half of an emoji.
                it.marks(title = "\uD83C\uDFAE Ｆｏｏ", description = "Cafe\u0301 \uD83Dbar")
            }

            assertEquals(listOf(0 to 2, 3 to 6, 7 to 12), marks.map { it.start to it.end })
            marks.forEach { assertEquals(10 / 29.0, it.score, 0.001) }
        } finally {
            root.deleteRecursively()
        }
    }
}
