package me.bubblespark.tidilo.data.keywordmodel

import kotlin.math.exp
import kotlin.math.ln

internal class KeywordModelFile(val bytes: Long, val sha256: String)

/** A fixed text that a downloaded model reads before it is used. Each of [words] stands in [title] once and has to be marked. */
internal class KeywordModelCheck(val title: String, val description: String, val words: List<String>)

/** Everything that belongs to one published model. Its address and file names follow from [number]. */
internal class KeywordModel(
    val number: Int,
    val model: KeywordModelFile,
    val vocab: KeywordModelFile,
    /** The curve that turns a raw score into a percentage, with [b]. */
    val a: Double,
    val b: Double,
    /** Longest input in pieces. */
    val maxPieces: Int,
    /** The kinds that become keywords, in the order of the model's output. */
    val kinds: List<String>,
    val check: KeywordModelCheck
) {
    /** Both files together, which is what a download needs. */
    val bytes: Long get() = model.bytes + vocab.bytes

    /** The percentage, from 0 to 1, for the raw [score] of a mark. Never round it before comparing it with a limit. */
    fun percentage(score: Double): Double {
        val s = score.coerceIn(0.001, 0.9995)
        return 1 / (1 + exp(-(a + b * ln(s / (1 - s)))))
    }

    /**
     * How sure the model is about the text of [check], for its [marks] there: the lowest percentage among the words. A
     * word has that of the mark that covers all of it, or 0.
     */
    fun confidence(marks: List<KeywordMark>): Double = check.words.minOf { word ->
        val start = check.title.indexOf(word)
        marks.filter { it.start <= start && it.end >= start + word.length }.maxOfOrNull { percentage(it.score) } ?: 0.0
    }
}

/** The only model the app downloads. */
internal val WANTED_KEYWORD_MODEL = KeywordModel(
    number = 1,
    model = KeywordModelFile(48_453_404, "ab760b50390d3a282a1eea68119aa7a867f08289d655ecd1fcd67cbd93233013"),
    vocab = KeywordModelFile(884_971, "b44de362c2cd180f8a5acc37019a0af0b5ed8f966eeaa2d425894a3477ddcd8b"),
    a = 0.07392151913873173,
    b = 0.7259132549546268,
    maxPieces = 256,
    kinds = listOf("product", "organization", "work", "technology", "event"),
    check = KeywordModelCheck("Docker and Kubernetes on a small Ubuntu server", "Notes from one weekend.", listOf("Docker", "Kubernetes", "Ubuntu"))
)

/** Stays in use where it is on the phone, until the user updates. */
internal val PREVIOUS_KEYWORD_MODEL: KeywordModel? = null
