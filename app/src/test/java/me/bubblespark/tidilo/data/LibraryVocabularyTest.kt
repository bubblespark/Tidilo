package me.bubblespark.tidilo.data

import kotlinx.coroutines.runBlocking
import me.bubblespark.tidilo.data.db.EntityAliasEntity
import me.bubblespark.tidilo.data.db.EntityMergeDao
import me.bubblespark.tidilo.parser.PreparedArticle
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LibraryVocabularyTest {
    private val segmenter = StandardTextSegmenter()
    private val alias = mapOf("k8s" to "kubernetes")

    private fun vocabulary(vararg entities: String, aliases: Map<String, String> = emptyMap()) =
        LibraryVocabulary(entities.toList(), aliases, EntityCandidateExtractor(segmenter))

    private fun article(
        body: String = "", title: String = "", site: String = "", description: String = "", url: String = "https://fixture.invalid/a"
    ) = PreparedArticle(url, title, site, description, body, null, false)

    @Test
    fun leavesOutPrivateOnlyEntitiesAndAliasesWhileHidden() = runBlocking {
        val dao = object : EntityMergeDao by unusedDaoProxy() {
            override suspend fun entitiesByFrequency(showPrivate: Boolean) = if (showPrivate) listOf("Kotlin", "Secret") else listOf("Kotlin")
            override suspend fun allAliases() = listOf(
                EntityAliasEntity("kt", "KT", fromPrivateOnly = false, "kotlin", "Kotlin", 1L),
                EntityAliasEntity("hush", "Hush", fromPrivateOnly = true, "kotlin", "Kotlin", 1L),
                EntityAliasEntity("sec", "Sec", fromPrivateOnly = false, "secret", "Secret", 1L)
            )
        }
        suspend fun spellings(showPrivate: Boolean) = listOf("kt", "hush", "sec", "Secret").map {
            dao.libraryVocabulary(showPrivate).spellingsIn(article(it)).singleOrNull()
        }
        assertEquals(listOf("Kotlin", null, null, null), spellings(showPrivate = false))
        assertEquals(listOf("Kotlin", "Kotlin", "Secret", "Secret"), spellings(showPrivate = true))
    }

    /** The vocabulary choice and the initial selection must agree on [expected] for [body]. */
    private fun assertMentions(body: String, library: List<String>, vararg expected: String) {
        val vocabulary = vocabulary(*library.toTypedArray())
        assertEquals(body, expected.toList(), vocabulary.spellingsIn(article(body)))
        assertEquals(body, expected.map(::entitySkeletonKey).toSet(), vocabulary().keysIn(article(body), library))
    }

    @Test
    fun passesOnlyMentionedEntitiesMostFrequentFirst() =
        assertMentions("Android apps in Kotlin", listOf("Kotlin", "Docker", "Android"), "Kotlin", "Android")

    @Test
    fun looksAtEveryField() {
        val library = listOf("Aa1", "Bb2", "Cc3", "Dd4", "Ee5")
        val page = article(title = "Aa1", site = "Bb2", description = "Cc3", body = "Dd4", url = "https://fixture.invalid/docs/ee5")
        assertEquals(library, vocabulary(*library.toTypedArray()).spellingsIn(page))
    }

    @Test
    fun javaDoesNotMatchJavaScript() = assertMentions("JavaScript basics", listOf("Java"))

    @Test
    fun findsAnEntityAtTheEndOfALongJapaneseSnippet() {
        val body = "これは日本語の文章です。".repeat(66) + "機械学習"
        assertTrue(body.length <= 800)
        assertTrue(segmenter.segment(body).size > EntityCandidateExtractor.MAX_TOKENS_PER_SECTION)
        assertMentions(body, listOf("機械学習"), "機械学習")
    }

    @Test
    fun nameLongerThanSixWordsMatches() {
        val name = "One Two Three Four Five Six Seven Eight"
        assertMentions("We read $name last week", listOf(name), name)
    }

    @Test
    fun passesAtMostThirty() {
        val library = (1..35).map { "E$it" }
        assertEquals(library.take(30), vocabulary(*library.toTypedArray()).spellingsIn(article(library.joinToString(" "))))
    }

    @Test
    fun aliasSourcePassesItsTarget() {
        val vocabulary = vocabulary("Kubernetes", aliases = alias)
        listOf("Running k8s", "Kubernetes (k8s)").forEach { body ->
            assertEquals(body, listOf("Kubernetes"), vocabulary.spellingsIn(article(body)))
            assertEquals(body, setOf("kubernetes"), vocabulary.keysIn(article(body), listOf("Kubernetes")))
        }
        assertEquals(setOf("k8s"), vocabulary.keysIn(article("Running k8s"), listOf("k8s")))
    }

    @Test
    fun aliasToAnAbsentTargetIsIgnored() {
        val vocabulary = vocabulary(aliases = alias)
        assertEquals(emptyList<String>(), vocabulary.spellingsIn(article("Running k8s")))
        assertEquals(emptySet<String>(), vocabulary.keysIn(article("Running k8s"), listOf("Kubernetes")))
    }

    @Test
    fun aliasWorksInOneDirection() =
        assertEquals(emptySet<String>(), vocabulary("Kubernetes", aliases = alias).keysIn(article("Kubernetes"), listOf("k8s")))

    @Test
    fun symbolKeyMatchesBesideJapaneseText() = assertMentions("はC++を使う", listOf("C++", "C#"), "C++")

    @Test
    fun symbolKeysMatch() {
        val library = listOf("AT&T", "CI/CD", "レオナルド・ダ・ヴィンチ")
        assertMentions("AT&T Inc.", library, "AT&T")
        assertMentions("a CI/CD pipeline", library, "CI/CD")
        assertMentions("画家レオナルド・ダ・ヴィンチの作品", library, "レオナルド・ダ・ヴィンチ")
    }

    @Test
    fun symbolKeyMatchesInTheUrl() =
        assertEquals(listOf("CI/CD"), vocabulary("CI/CD").spellingsIn(article(url = "https://fixture.invalid/ci/cd/")))

    @Test
    fun symbolKeyIgnoresSpellingVariants() {
        val library = listOf("AT&T", "CI/CD", "レオナルド・ダ・ヴィンチ")
        assertMentions("ａｔ＆ｔ", library, "AT&T")
        assertMentions("ci / cd", library, "CI/CD")
        assertMentions("ﾚｵﾅﾙﾄﾞ･ﾀﾞ･ｳﾞｨﾝﾁ", library, "レオナルド・ダ・ヴィンチ")
    }

    @Test
    fun symbolKeyInsideAnotherWordDoesNotMatch() {
        val library = listOf("R&D", "AT&T", "C++")
        listOf("BEAR&DOG", "CAT&TOM", "ObjC++").forEach { assertMentions(it, library) }
    }

    @Test
    fun symbolKeyMatchesAfterARejectedOccurrence() = assertMentions("BEAR&DOG and R&D", listOf("R&D"), "R&D")

    @Test
    fun symbolKeyMatchesBeforeADigit() = assertMentions("C++20 features", listOf("C++"), "C++")

    @Test
    fun singleCharacterKeyIsNotPartOfASymbolName() =
        listOf("C++ を使う", "C# 入門", "R&D").forEach { assertMentions(it, listOf("C", "R")) }

    @Test
    fun singleCharacterKeyMatchesOnItsOwn() = listOf("C言語", "C/C++").forEach { assertMentions(it, listOf("C"), "C") }

    @Test
    fun fullWidthSingleCharacterFollowsTheSameRule() {
        assertMentions("C言語", listOf("Ｃ"), "Ｃ")
        assertMentions("C++ を使う", listOf("Ｃ"))
    }

    @Test
    fun singleJapaneseCharacterMatchesWholeWordsOnly() {
        val library = listOf("本", "車")
        assertMentions("日本語", library)
        assertMentions("電車", library)
        assertMentions("車を買う", library, "車")
    }

    @Test
    fun translationIsNotGrounded() = assertMentions("ベースライン プロファイル", listOf("baseline profile"))

    @Test
    fun emptyLibraryStillGroundsKeywords() {
        assertEquals(emptyList<String>(), vocabulary().spellingsIn(article("Kotlin")))
        assertEquals(setOf("kotlin"), vocabulary().keysIn(article("Kotlin"), listOf("Kotlin")))
    }
}
