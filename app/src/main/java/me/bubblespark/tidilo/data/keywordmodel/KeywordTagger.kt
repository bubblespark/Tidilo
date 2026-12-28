package me.bubblespark.tidilo.data.keywordmodel

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtSession
import java.io.File
import java.nio.LongBuffer

/** A loaded keyword model. Close it after use, and do not use it on two threads at the same time. */
internal interface KeywordTagger : AutoCloseable {
    /** Its curve belongs to the scores of [marks]. */
    val model: KeywordModel

    /** The names in one bookmark, by position. Marks do not overlap. */
    fun marks(title: String, description: String): List<KeywordMark>
}

/** Null when the phone has no model that the app can use. Call it while holding [KeywordModelStore.lock], and keep that until the tagger is closed. */
internal fun KeywordModelStore.openTagger(): KeywordTagger? = loadCurrent(::OnnxKeywordTagger)

/** Loads the downloaded model in [file] and reads the text of its check, see [KeywordModel.confidence]. */
internal fun checkKeywordModel(model: KeywordModel, file: File): Double = OnnxKeywordTagger(model, file).use {
    model.confidence(it.marks(model.check.title, model.check.description))
}

private class OnnxKeywordTagger(override val model: KeywordModel, file: File) : KeywordTagger {
    private val vocabulary = KeywordVocabulary(File(file.parentFile, KeywordModelStore.VOCAB_FILE))
    private val runtime = openKeywordModelRuntime()
    private val options = OrtSession.SessionOptions()
    private val session = try {
        options.setIntraOpNumThreads(2)
        options.setCPUArenaAllocator(false) // Needs less memory.
        runtime.createSession(file.path, options)
    } catch (error: Throwable) {
        options.close()
        throw error
    }

    override fun marks(title: String, description: String): List<KeywordMark> {
        val pieces = vocabulary.encode(normalizeForKeywords(title), normalizeForKeywords(description), title.length + 1, model.maxPieces)
        return readMarks(logits(pieces.ids), pieces, title + "\n" + description, model.kinds)
    }

    // One text per run and no padding: the model scales its numbers by the whole input, so other texts would change the scores.
    private fun logits(ids: LongArray): Array<FloatArray> {
        val shape = longArrayOf(1, ids.size.toLong())
        OnnxTensor.createTensor(runtime, LongBuffer.wrap(ids), shape).use { idsTensor ->
            OnnxTensor.createTensor(runtime, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape).use { mask ->
                session.run(mapOf("ids" to idsTensor, "mask" to mask)).use { result ->
                    val output = result[0] as OnnxTensor
                    val values = output.floatBuffer
                    return Array(ids.size) { FloatArray(output.info.shape[2].toInt()).also(values::get) }
                }
            }
        }
    }

    override fun close() {
        try {
            session.close()
        } finally {
            options.close()
        }
    }
}
