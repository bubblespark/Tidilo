package me.bubblespark.tidilo.data.keywordmodel

internal class KeywordModelFile(val bytes: Long, val sha256: String)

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
    val kinds: List<String>
) {
    /** Both files together, which is what a download needs. */
    val bytes: Long get() = model.bytes + vocab.bytes
}

/** The only model the app downloads. */
internal val WANTED_KEYWORD_MODEL = KeywordModel(
    number = 1,
    model = KeywordModelFile(48_453_404, "ab760b50390d3a282a1eea68119aa7a867f08289d655ecd1fcd67cbd93233013"),
    vocab = KeywordModelFile(884_971, "b44de362c2cd180f8a5acc37019a0af0b5ed8f966eeaa2d425894a3477ddcd8b"),
    a = 0.07392151913873173,
    b = 0.7259132549546268,
    maxPieces = 256,
    kinds = listOf("product", "organization", "work", "technology", "event")
)

/** Stays in use where it is on the phone, until the user updates. */
internal val PREVIOUS_KEYWORD_MODEL: KeywordModel? = null
