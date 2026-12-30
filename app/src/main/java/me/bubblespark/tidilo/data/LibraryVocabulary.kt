package me.bubblespark.tidilo.data

import java.text.Normalizer
import me.bubblespark.tidilo.data.db.EntityMergeDao
import me.bubblespark.tidilo.data.db.bookmarkSearchKey
import me.bubblespark.tidilo.parser.PreparedArticle

internal const val VOCABULARY_SIZE = 30

/**
 * The library entities and aliases, matched against the text the model reads (title, site, description, body snippet,
 * URL). [entities] are spellings, most frequent first; [aliases] map a source key to its
 * target key and count only while the target is one of [entities].
 */
internal class LibraryVocabulary(
    entities: List<String>,
    aliases: Map<String, String>,
    private val extractor: EntityCandidateExtractor = EntityCandidateExtractor.default()
) {
    private val spellings = entities.associateBy(::entitySkeletonKey)
    private val aliases = aliases.filterValues { it in spellings }
    private val library = KeySet(spellings.keys + this.aliases.keys)

    /** Up to [VOCABULARY_SIZE] library spellings [article] mentions, directly or by an alias, most frequent first. */
    fun spellingsIn(article: PreparedArticle): List<String> {
        val found = mentioned(article, library)
        return spellings.filterKeys { it in found }.values.take(VOCABULARY_SIZE)
    }

    /** Skeleton keys of the [keywords] that [article] mentions, directly or by an alias of them. */
    fun keysIn(article: PreparedArticle, keywords: List<String>): Set<String> {
        val keys = keywords.mapTo(HashSet(), ::entitySkeletonKey)
        return mentioned(article, KeySet(keys + aliases.filterValues { it in keys }.keys)) intersect keys
    }

    /** The keys of [wanted] found in [article], plus the target of every alias found. */
    private fun mentioned(article: PreparedArticle, wanted: KeySet): Set<String> {
        val fields = listOf(article.title, article.siteName, article.description, article.bodySnippet)
        val found = HashSet<String>()
        (fields + article.url.replace(URL_SEPARATORS, " ")).forEach { extractor.matchVocabulary(it, wanted.tokens, found, limited = false) }
        if (wanted.searched.isNotEmpty()) {
            val texts = (fields + article.url).map(::FoldedText)
            wanted.searched.filterTo(found) { key -> texts.any { it.mentions(key) } }
        }
        return found + found.mapNotNull(aliases::get)
    }
}

/** Entities and aliases that exist only on Private bookmarks are left out while Private content is hidden. */
internal suspend fun EntityMergeDao.libraryVocabulary(showPrivate: Boolean) = LibraryVocabulary(
    entitiesByFrequency(showPrivate),
    allAliases().filter { showPrivate || !it.fromPrivateOnly }.associate { it.fromKey to it.toKey }
)

/** Keys split by how they are matched: whole tokens, or a text search where word segmentation loses the symbols. */
private class KeySet(keys: Set<String>) {
    val searched: List<String>
    val tokens: VocabularyIndex

    init {
        val (search, token) = keys.partition { key -> isSingleAlphanumeric(key) || key.codePoints().anyMatch { !Character.isLetterOrDigit(it) } }
        searched = search
        tokens = VocabularyIndex(token.toSet())
    }
}

/** [text] as a skeleton that still knows each character's neighbours before separators were dropped. */
private class FoldedText(text: String) {
    private val folded = bookmarkSearchKey(Normalizer.normalize(text, Normalizer.Form.NFKC))
    private val positions = folded.indices.filterNot { isSkeletonIgnored(folded[it]) }
    private val skeleton = String(CharArray(positions.size) { folded[positions[it]] })

    /**
     * True when [key] occurs without being part of a longer name: an alphanumeric end must not touch another
     * alphanumeric, and a single letter or digit must not touch `+`, `#`, or `&` either (`C` is not in `C++`).
     */
    fun mentions(key: String): Boolean {
        val single = isSingleAlphanumeric(key)
        return generateSequence(skeleton.indexOf(key)) { skeleton.indexOf(key, it + 1) }.takeWhile { it >= 0 }.any { at ->
            val before = folded.getOrNull(positions[at] - 1)
            val after = folded.getOrNull(positions[at + key.length - 1] + 1)
            if (single) !extendsSingle(before) && !extendsSingle(after)
            else !(isAlphanumeric(key.first()) && isAlphanumeric(before)) && !(isAlphanumeric(key.last()) && isAlphanumeric(after))
        }
    }
}

private fun isSingleAlphanumeric(key: String) = key.length == 1 && isAlphanumeric(key[0])

/** ASCII only: Japanese text has no spaces, so a Japanese neighbour says nothing about word boundaries. */
private fun isAlphanumeric(char: Char?) = char != null && (char in 'a'..'z' || char in '0'..'9')

private fun extendsSingle(char: Char?) = isAlphanumeric(char) || char == '+' || char == '#' || char == '&'
