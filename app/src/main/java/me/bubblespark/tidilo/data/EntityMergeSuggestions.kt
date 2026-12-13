package me.bubblespark.tidilo.data

import java.text.Normalizer

/** One entity occurrence on an active bookmark, in `bookmarkId, position` order. */
data class VocabularyEntry(
    val bookmarkId: String,
    val key: String,
    val value: String,
    val domain: String?,
    val createdAt: Long,
    val isPrivate: Boolean
)

/** An active bookmark's entity keys and the vocabulary keys its title, description, or URL mention. */
data class EvidenceBookmark(
    val bookmarkId: String,
    val isPrivate: Boolean,
    val entityKeys: Set<String>,
    val mentionedKeys: Set<String>
)

/** Why a pair was suggested; declaration order is precedence when several rules match. */
enum class MergeReason { MIDDLE_DOT, KANA, PLURAL, CORPORATE_SUFFIX, SUBSET, TEXT }

/** [holders] is the visible count shown on screen; [firstSaved] and [mentions] count every active bookmark. */
data class MergeSide(val key: String, val value: String, val holders: Int, val firstSaved: Long, val mentions: Int)

/** A suggested merge of [source] into [target]. */
data class MergeSuggestion(val source: MergeSide, val target: MergeSide, val reason: MergeReason)

internal const val MIN_SHORTER_KEY = 3
internal const val MIN_EVIDENCE = 2
internal val CORPORATE_SUFFIXES = setOf("inc", "llc", "ltd", "corp", "corporation", "co", "gmbh", "plc")
internal val JA_CORPORATE_AFFIXES = setOf("株式会社", "合同会社", "有限会社")

private val TOKEN_SEPARATORS = Regex("[\\s・\\-_,/]+")

/** Per-token skeleton keys of a display spelling. */
fun entityTokens(value: String): List<String> =
    Normalizer.normalize(value, Normalizer.Form.NFKC).split(TOKEN_SEPARATORS)
        .map(::entitySkeletonKey).filter { it.isNotEmpty() }

private fun katakanaFold(key: String): String = buildString(key.length) {
    for (c in key) append(if (c in 'ぁ'..'ゖ') c + 0x60 else c)
}

private fun pairOf(a: String, b: String): Pair<String, String> = if (a < b) a to b else b to a

/**
 * Rule pairs over visible [entries]: each rule maps a spelling to a bucket, so cost follows the vocabulary size.
 * A pair needs a shorter key of at least [MIN_SHORTER_KEY] code points and a shared co-tag or domain.
 * [MergeReason.SUBSET] pairs are dropped when any visible bookmark holds both keys.
 */
fun rulePairs(entries: List<VocabularyEntry>): Map<Pair<String, String>, MergeReason> {
    val spellings = entries.groupBy({ it.key }, { it.value }).mapValues { (_, values) -> values.distinct() }
    val byTokens = HashMap<List<String>, MutableSet<String>>()
    for ((key, values) in spellings) for (value in values) byTokens.getOrPut(entityTokens(value)) { mutableSetOf() } += key
    val found = HashMap<Pair<String, String>, MergeReason>()
    fun add(a: String, b: String, reason: MergeReason) {
        if (a == b) return
        val pair = pairOf(a, b)
        val current = found[pair]
        if (current == null || reason < current) found[pair] = reason
    }
    fun bucket(reason: MergeReason, keyOf: (String) -> String) {
        spellings.keys.groupBy(keyOf).values.forEach { keys ->
            for (i in keys.indices) for (j in i + 1 until keys.size) add(keys[i], keys[j], reason)
        }
    }
    bucket(MergeReason.MIDDLE_DOT) { it.replace("・", "") }
    bucket(MergeReason.KANA, ::katakanaFold)
    for ((key, values) in spellings) for (value in values) {
        val tokens = entityTokens(value)
        if (tokens.isEmpty()) continue
        val last = tokens.last()
        if (last.length > 1 && last.endsWith('s')) {
            byTokens[tokens.dropLast(1) + last.dropLast(1)]?.forEach { add(key, it, MergeReason.PLURAL) }
        }
        if (tokens.size >= 2) {
            val withoutSuffix = when {
                last in CORPORATE_SUFFIXES || last in JA_CORPORATE_AFFIXES -> tokens.dropLast(1)
                tokens.first() in JA_CORPORATE_AFFIXES -> tokens.drop(1)
                else -> null
            }
            withoutSuffix?.let { byTokens[it] }?.forEach { add(key, it, MergeReason.CORPORATE_SUFFIX) }
            for (length in 1 until tokens.size) for (start in 0..tokens.size - length) {
                byTokens[tokens.subList(start, start + length)]?.forEach { add(key, it, MergeReason.SUBSET) }
            }
        }
    }
    val holders = entries.groupBy({ it.key }, { it.bookmarkId }).mapValues { it.value.toSet() }
    val keysByBookmark = entries.groupBy({ it.bookmarkId }, { it.key }).mapValues { it.value.toSet() }
    val domains = entries.groupBy({ it.key }, { it.domain }).mapValues { (_, d) -> d.filterNotNull().toSet() }
    val coTags = HashMap<String, Set<String>>()
    fun coTagsOf(key: String) = coTags.getOrPut(key) {
        holders[key].orEmpty().flatMapTo(HashSet()) { keysByBookmark[it].orEmpty() } - key
    }
    return found.filter { (pair, reason) ->
        val (a, b) = pair
        minOf(a.codePointCount(0, a.length), b.codePointCount(0, b.length)) >= MIN_SHORTER_KEY &&
            (reason != MergeReason.SUBSET || holders[a].orEmpty().none { it in holders[b].orEmpty() }) &&
            (domains[a].orEmpty().any { it in domains[b].orEmpty() } || coTagsOf(b).let { coB -> coTagsOf(a).any { it != b && it in coB } })
    }
}

private enum class EvidenceScript { LATIN, JAPANESE }

/** Pure Latin vs. pure kana/kanji (ignoring COMMON characters like digits or `ー`); null for mixed or neither. */
private fun evidenceScriptOf(key: String): EvidenceScript? {
    var hasLatin = false
    var hasJapanese = false
    var i = 0
    while (i < key.length) {
        val cp = key.codePointAt(i)
        when (Character.UnicodeScript.of(cp)) {
            Character.UnicodeScript.LATIN -> hasLatin = true
            Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA, Character.UnicodeScript.HAN -> hasJapanese = true
            else -> Unit
        }
        if (hasLatin && hasJapanese) return null
        i += Character.charCount(cp)
    }
    return when {
        hasLatin -> EvidenceScript.LATIN
        hasJapanese -> EvidenceScript.JAPANESE
        else -> null
    }
}

/**
 * Cross-script pairs (X, Y) — one Latin, the other kana or kanji — where at least [MIN_EVIDENCE] bookmarks tagged X
 * mention Y but not X, those are more than half of X's bookmarks, Y's key has at least [MIN_SHORTER_KEY] code points,
 * and X and Y never tag the same bookmark.
 */
fun textEvidencePairs(entries: List<VocabularyEntry>, evidence: List<EvidenceBookmark>): Set<Pair<String, String>> {
    val holders = entries.groupBy({ it.key }, { it.bookmarkId }).mapValues { it.value.toSet() }
    val scripts = holders.keys.associateWith(::evidenceScriptOf)
    val byId = evidence.associateBy { it.bookmarkId }
    val result = HashSet<Pair<String, String>>()
    for ((x, ids) in holders) {
        val scriptX = scripts[x] ?: continue
        val counts = HashMap<String, Int>()
        for (id in ids) {
            val bookmark = byId[id] ?: continue
            if (x in bookmark.mentionedKeys) continue
            for (y in bookmark.mentionedKeys) {
                val scriptY = scripts[y]
                if (scriptY != null && scriptY != scriptX) counts[y] = (counts[y] ?: 0) + 1
            }
        }
        for ((y, count) in counts) {
            if (count < MIN_EVIDENCE || count * 2 <= ids.size || y.codePointCount(0, y.length) < MIN_SHORTER_KEY) continue
            if (ids.any { it in holders.getValue(y) }) continue
            result += pairOf(x, y)
        }
    }
    return result
}

/** Bookmarks mentioning [a] and [b]; when one key contains the other, a bookmark mentioning both credits the longer. */
fun mentionCounts(a: String, b: String, evidence: List<EvidenceBookmark>): Pair<Int, Int> {
    var countA = 0
    var countB = 0
    for (bookmark in evidence) {
        val hasA = a in bookmark.mentionedKeys
        val hasB = b in bookmark.mentionedKeys
        if (hasA && hasB && a != b && (b.contains(a) || a.contains(b))) {
            if (a.length > b.length) countA++ else countB++
        } else {
            if (hasA) countA++
            if (hasB) countB++
        }
    }
    return countA to countB
}

internal val URL_SEPARATORS = Regex("[^\\p{L}\\p{N}]+")

/** Vocabulary keys for [mentionedKeys], sorted once per suggestion run so prefix checks need no extra strings. */
class VocabularyIndex(val keys: Set<String>) {
    private val sorted: Array<String> = keys.toTypedArray().also { it.sort() }

    /** True when some key starts with [prefix]: then the smallest key not below [prefix] does. */
    fun hasKeyStartingWith(prefix: String): Boolean {
        val found = sorted.binarySearch(prefix)
        val index = if (found >= 0) found else -found - 1
        return index < sorted.size && sorted[index].startsWith(prefix)
    }
}

/**
 * Vocabulary keys a bookmark mentions. The URL is its own section so a long description never truncates it, and
 * it is split on symbols first because word segmenters keep `kotlinlang.org` as one word.
 */
fun mentionedKeys(extractor: EntityCandidateExtractor, title: String, description: String, url: String, index: VocabularyIndex): Set<String> =
    HashSet<String>().also { keys ->
        extractor.matchVocabulary(title, index, keys)
        extractor.matchVocabulary(description, index, keys)
        extractor.matchVocabulary(url.replace(URL_SEPARATORS, " "), index, keys)
    }

/**
 * Suggestions over [entries] and [evidence] (every active bookmark). Pairs and the counts shown use rows visible
 * under [showPrivate]; the direction uses every row, so it does not change with Private visibility. Pairs touching
 * an alias source in [aliasKeys], or recorded in [dismissed] (sorted key pairs), are dropped.
 */
fun mergeSuggestions(
    entries: List<VocabularyEntry>,
    evidence: List<EvidenceBookmark>,
    aliasKeys: Set<String>,
    dismissed: Set<Pair<String, String>>,
    showPrivate: Boolean
): List<MergeSuggestion> {
    val visible = entries.filter { showPrivate || !it.isPrivate }
    val visibleEvidence = evidence.filter { showPrivate || !it.isPrivate }
    val pairs = HashMap(rulePairs(visible))
    for (pair in textEvidencePairs(visible, visibleEvidence)) pairs.putIfAbsent(pair, MergeReason.TEXT)
    val spelling = visible.groupBy { it.key }.mapValues { it.value.first().value }
    val visibleHolders = visible.groupBy({ it.key }, { it.bookmarkId }).mapValues { it.value.toSet().size }
    val allHolders = entries.groupBy({ it.key }, { it.bookmarkId }).mapValues { it.value.toSet().size }
    val firstSaved = entries.groupBy({ it.key }, { it.createdAt }).mapValues { it.value.min() }
    return pairs.mapNotNull { (pair, reason) ->
        val (a, b) = pair
        if (a in aliasKeys || b in aliasKeys || pair in dismissed) return@mapNotNull null
        val (mentionsA, mentionsB) = mentionCounts(a, b, evidence)
        fun side(key: String, mentions: Int) =
            MergeSide(key, spelling.getValue(key), visibleHolders.getValue(key), firstSaved.getValue(key), mentions)
        val sideA = side(a, mentionsA)
        val sideB = side(b, mentionsB)
        val decisive = maxOf(mentionsA, mentionsB) >= MIN_EVIDENCE && mentionsA != mentionsB
        val aIsTarget = if (decisive) mentionsA > mentionsB else electsFirst(a, b, allHolders, firstSaved)
        MergeSuggestion(
            source = if (aIsTarget) sideB else sideA,
            target = if (aIsTarget) sideA else sideB,
            reason = reason
        )
    }.sortedWith(compareBy({ it.reason }, { it.source.value }))
}

/** Migration 13→14's rule over two keys: more active holders, then the earlier first save, then binary key order. */
private fun electsFirst(a: String, b: String, holders: Map<String, Int>, firstSaved: Map<String, Long>): Boolean {
    val byHolders = holders.getValue(a).compareTo(holders.getValue(b))
    if (byHolders != 0) return byHolders > 0
    val bySaved = firstSaved.getValue(a).compareTo(firstSaved.getValue(b))
    if (bySaved != 0) return bySaved < 0
    return a < b
}
