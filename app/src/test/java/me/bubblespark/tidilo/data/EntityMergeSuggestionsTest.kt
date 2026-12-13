package me.bubblespark.tidilo.data

import java.io.File
import java.net.URI
import java.time.ZoneId
import me.bubblespark.tidilo.data.db.BookmarkEntity
import me.bubblespark.tidilo.data.debug.VerificationLibraryParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EntityMergeSuggestionsTest {
    // ICU is unavailable on the JVM; the device uses IcuTextSegmenter, so the emulator list is compared in the PR.
    private val extractor = EntityCandidateExtractor(StandardTextSegmenter())

    private val library: List<BookmarkEntity> by lazy {
        val json = listOf(File("src/debug/assets/verification_library.json"), File("app/src/debug/assets/verification_library.json"))
            .first { it.isFile }.readText()
        VerificationLibraryParser.parse(json, 1_795_000_000_000, ZoneId.of("Asia/Tokyo")).bookmarks
    }

    private fun entriesOf(bookmarks: List<BookmarkEntity>) = bookmarks.sortedBy { it.id }.flatMap { b ->
        b.entities.map { VocabularyEntry(b.id, entitySkeletonKey(it), it, URI(b.url).host, b.createdAt, b.isPrivate) }
    }

    private fun evidenceOf(bookmarks: List<BookmarkEntity>, vocabulary: Set<String>) = bookmarks.map { b ->
        EvidenceBookmark(b.id, b.isPrivate, b.entities.mapTo(HashSet(), ::entitySkeletonKey),
            mentionedKeys(extractor, b.title, b.description, b.url, VocabularyIndex(vocabulary)))
    }

    private val libraryPairs by lazy { rulePairs(entriesOf(library).filterNot { it.isPrivate }) }

    private fun assertRule(a: String, b: String, reason: MergeReason) {
        val pair = listOf(entitySkeletonKey(a), entitySkeletonKey(b)).sorted().let { it[0] to it[1] }
        assertEquals("$a / $b", reason, libraryPairs[pair])
    }

    private fun assertNoPair(a: String, b: String) {
        val pair = listOf(entitySkeletonKey(a), entitySkeletonKey(b)).sorted().let { it[0] to it[1] }
        assertFalse("$a / $b", pair in libraryPairs)
    }

    @Test fun subsetPairsComposeWithJetpackCompose() = assertRule("Compose", "Jetpack Compose", MergeReason.SUBSET)

    @Test fun middleDotPairsMaterialDesignAndOpenSource() {
        assertRule("マテリアル・デザイン", "マテリアルデザイン", MergeReason.MIDDLE_DOT)
        assertRule("オープン・ソース", "オープンソース", MergeReason.MIDDLE_DOT)
    }

    @Test fun kanaPairsProgramming() = assertRule("ぷろぐらみんぐ", "プログラミング", MergeReason.KANA)

    @Test fun pluralPairsCoroutinesAndContainers() {
        assertRule("Coroutine", "Coroutines", MergeReason.PLURAL)
        assertRule("Container", "Containers", MergeReason.PLURAL)
    }

    @Test fun corporateSuffixPairsGoogleLLC() = assertRule("Google", "Google LLC", MergeReason.CORPORATE_SUFFIX)

    @Test fun rejectsGoGoogleShorterThanThree() = assertNoPair("Go", "Google")

    @Test fun rejectsJavaJavaScript() = assertNoPair("Java", "JavaScript")

    private fun entry(id: String, value: String, domain: String, createdAt: Long = 1, isPrivate: Boolean = false) =
        VocabularyEntry(id, entitySkeletonKey(value), value, domain, createdAt, isPrivate)

    @Test fun rejectsPairWithoutSharedCoTagOrDomain() {
        assertTrue(rulePairs(listOf(entry("a", "Compose", "a.example"), entry("b", "Jetpack Compose", "b.example"))).isEmpty())
        assertEquals(1, rulePairs(listOf(entry("a", "Compose", "a.example"), entry("a", "Android", "a.example"),
            entry("b", "Jetpack Compose", "b.example"), entry("b", "Android", "b.example"))).size)
    }

    @Test fun rulePrecedencePicksOneReason() {
        // "Kotlin Coroutines" vs "Kotlin Coroutine" is PLURAL, never SUBSET.
        val pairs = rulePairs(listOf(entry("a", "Kotlin Coroutine", "x.example"), entry("b", "Kotlin Coroutines", "x.example")))
        assertEquals(listOf(MergeReason.PLURAL), pairs.values.toList())
    }

    @Test fun subsetNeedsStrictlyFewerTokens() {
        assertTrue(rulePairs(listOf(entry("a", "Jetpack Compose", "x.example"), entry("b", "Compose Jetpack", "x.example"))).isEmpty())
    }

    @Test fun anySpellingOfAKeyCanMatch() {
        // "JetpackCompose" alone is one token; its other spelling "Jetpack Compose" makes the subset match.
        val pairs = rulePairs(listOf(entry("a", "JetpackCompose", "x.example"), entry("b", "jetpack compose", "x.example"),
            entry("c", "Compose", "x.example")))
        assertEquals(mapOf(("compose" to "jetpackcompose") to MergeReason.SUBSET), pairs)
    }

    private fun evidence(id: String, vararg mentioned: String, entities: Set<String> = emptySet(), isPrivate: Boolean = false) =
        EvidenceBookmark(id, isPrivate, entities, mentioned.toSet())

    @Test fun textEvidenceNeedsTwoMentionsOverHalfAndNoCoTag() {
        val tagged = listOf(entry("1", "コトリン", "x"), entry("2", "コトリン", "y"), entry("3", "コトリン", "z"), entry("4", "Kotlin", "w"))
        val twoOfThree = listOf(evidence("1", "kotlin"), evidence("2", "kotlin"), evidence("3"))
        assertEquals(setOf("kotlin" to "コトリン"), textEvidencePairs(tagged, twoOfThree))
        val oneOfTwo = listOf(entry("1", "コトリン", "x"), entry("2", "コトリン", "y"), entry("4", "Kotlin", "w"))
        assertTrue(textEvidencePairs(oneOfTwo, listOf(evidence("1", "kotlin"), evidence("2"))).isEmpty())
        val coTagged = tagged + entry("1", "Kotlin", "x")
        assertTrue(textEvidencePairs(coTagged, twoOfThree).isEmpty())
        val alsoMentionsItself = listOf(evidence("1", "kotlin", "コトリン"), evidence("2", "kotlin", "コトリン"), evidence("3"))
        assertTrue(textEvidencePairs(tagged, alsoMentionsItself).isEmpty())
    }

    @Test fun textEvidenceIgnoresShortKeys() {
        val tagged = listOf(entry("1", "ゴー言語", "x"), entry("2", "ゴー言語", "y"), entry("3", "Go", "z"))
        assertTrue(textEvidencePairs(tagged, listOf(evidence("1", "go"), evidence("2", "go"))).isEmpty())
    }

    @Test fun textEvidenceRejectsSameScriptAndMixedScript() {
        val archEntries = (1..4).map { entry("$it", "Architecture", "x") } + entry("5", "patterns", "y")
        val archEvidence = (1..3).map { evidence("$it", "patterns") } + evidence("4")
        assertTrue(textEvidencePairs(archEntries, archEvidence).isEmpty())

        val jaSameScript = listOf(entry("1", "機械学習", "x"), entry("2", "機械学習", "y"), entry("3", "深層学習", "z"))
        assertTrue(textEvidencePairs(jaSameScript, listOf(evidence("1", "深層学習"), evidence("2", "深層学習"))).isEmpty())

        val mixedEntries = listOf(entry("1", "Android開発", "x"), entry("2", "Android開発", "y"), entry("3", "Android", "z"))
        assertTrue(textEvidencePairs(mixedEntries, listOf(evidence("1", "android"), evidence("2", "android"))).isEmpty())

        val bothMixed = listOf(entry("1", "Androidアプリ", "x"), entry("2", "Androidアプリ", "y"), entry("3", "iOSアプリ", "z"))
        assertTrue(textEvidencePairs(bothMixed, listOf(evidence("1", "iosアプリ"), evidence("2", "iosアプリ"))).isEmpty())

        val digitsOnly = listOf(entry("1", "2026", "x"), entry("2", "2026", "y"), entry("3", "Kotlin", "z"))
        assertTrue(textEvidencePairs(digitsOnly, listOf(evidence("1", "kotlin"), evidence("2", "kotlin"))).isEmpty())
    }

    @Test fun textEvidenceAllowsCrossScriptWithCommonCharacters() {
        val vue = listOf(entry("1", "ヴュー3", "x"), entry("2", "ヴュー3", "y"), entry("3", "Vue 3", "z"))
        assertEquals(setOf("vue3" to "ヴュー3"), textEvidencePairs(vue, listOf(evidence("1", "vue3"), evidence("2", "vue3"))))

        val docker = listOf(entry("1", "ドッカー", "x"), entry("2", "ドッカー", "y"), entry("3", "Docker", "z"))
        assertEquals(setOf("docker" to "ドッカー"), textEvidencePairs(docker, listOf(evidence("1", "docker"), evidence("2", "docker"))))
    }

    @Test fun subsetRejectedWhenOneBookmarkHoldsBoth() {
        val android = listOf(
            entry("1", "Android Developers", "developer.android.com"),
            entry("1", "Android", "developer.android.com"),
            entry("2", "Android", "developer.android.com")
        )
        assertTrue(rulePairs(android).isEmpty())

        val jpeg = listOf(
            entry("1", "JPEG XL", "jpeg.org"),
            entry("1", "JPEG", "jpeg.org"),
            entry("2", "JPEG XL", "jpeg.org")
        )
        assertTrue(rulePairs(jpeg).isEmpty())
    }

    @Test fun coHoldingDoesNotSuppressStrongerRules() {
        val entries = listOf(entry("1", "Google", "google.com"), entry("1", "Google LLC", "google.com"))
        assertEquals(mapOf(("google" to "googlellc") to MergeReason.CORPORATE_SUFFIX), rulePairs(entries))
    }

    @Test fun hiddenPrivateCoHoldingDoesNotHideVisibleSubsetPair() {
        val entries = listOf(
            entry("1", "Compose", "x"),
            entry("2", "Jetpack Compose", "x"),
            entry("p", "Compose", "x", isPrivate = true),
            entry("p", "Jetpack Compose", "x", isPrivate = true)
        )
        assertEquals(1, suggestionsOf(entries, emptyList(), showPrivate = false).size)
        assertTrue(suggestionsOf(entries, emptyList(), showPrivate = true).isEmpty())
    }

    @Test fun mentionCountsCreditLongerSpellingOnly() {
        val evidence = listOf(evidence("1", "compose", "jetpackcompose"), evidence("2", "compose"), evidence("3", "jetpackcompose"))
        assertEquals(1 to 2, mentionCounts("compose", "jetpackcompose", evidence))
    }

    @Test fun mentionCountsIncludeUrlAfterLongDescription() {
        val keys = mentionedKeys(extractor, "A title", "word ".repeat(400), "https://kotlinlang.org/docs", VocabularyIndex(setOf("kotlinlang")))
        assertEquals(setOf("kotlinlang"), keys)
    }

    @Test fun prunedMentionsEqualWindowExtraction() {
        val vocabulary = entriesOf(library).mapTo(HashSet()) { it.key }
        val index = VocabularyIndex(vocabulary)
        for (b in library) {
            val windows = (extractor.extractCandidateKeys(b.title, b.description) +
                extractor.extractCandidateKeys(b.url.replace(Regex("[^\\p{L}\\p{N}]+"), " "), null))
                .filterTo(HashSet()) { it in vocabulary }
            assertEquals(b.id, windows, mentionedKeys(extractor, b.title, b.description, b.url, index))
        }
    }

    @Test fun prunedMentionsMatchMultiTokenKeys() {
        val keys = mentionedKeys(extractor, "Jetpack Compose tips", "", "", VocabularyIndex(setOf("jetpackcompose", "compose", "kotlin")))
        assertEquals(setOf("jetpackcompose", "compose"), keys)
    }

    @Test fun veryLongKeyNeedsNoPrefixStrings() {
        // Materializing every prefix of a 50,000-character key would retain about 1.25 billion characters.
        val long = "x".repeat(50_000)
        val index = VocabularyIndex(setOf(long, "kotlin"))
        assertTrue(index.hasKeyStartingWith("xxx"))
        assertFalse(index.hasKeyStartingWith("xy"))
        assertEquals(setOf("kotlin"), mentionedKeys(extractor, "x".repeat(900) + " kotlin", "", "", index))
    }

    @Test fun mentionsPastCandidateCapStillCount() {
        // 150 distinct words yield more than 500 window keys before the last word, within the section limits.
        val description = (1..150).joinToString(" ") { "w$it" } + " kotlin"
        assertTrue(description.length < EntityCandidateExtractor.MAX_DESCRIPTION_CHARS)
        assertFalse("kotlin" in extractor.extractCandidateKeys("", description))
        assertEquals(setOf("kotlin"), mentionedKeys(extractor, "", description, "", VocabularyIndex(setOf("kotlin"))))
    }

    private fun suggestionsOf(entries: List<VocabularyEntry>, evidence: List<EvidenceBookmark>, showPrivate: Boolean = true,
                              aliasKeys: Set<String> = emptySet(), dismissed: Set<Pair<String, String>> = emptySet()) =
        mergeSuggestions(entries, evidence, aliasKeys, dismissed, showPrivate)

    private val coroutinePair = listOf(entry("1", "Coroutine", "x", createdAt = 5), entry("2", "Coroutine", "x", createdAt = 6),
        entry("3", "Coroutines", "x", createdAt = 1))

    @Test fun directionFollowsEvidenceWhenDecisive() {
        val evidence = listOf(evidence("1", "coroutines"), evidence("2", "coroutines"), evidence("3", "coroutine"))
        val suggestion = suggestionsOf(coroutinePair, evidence).single()
        assertEquals("Coroutines", suggestion.target.value)
    }

    @Test fun tiedEvidenceFallsBackToElection() {
        val byHolders = suggestionsOf(coroutinePair, emptyList()).single()
        assertEquals("Coroutine", byHolders.target.value)
        val bySaved = suggestionsOf(listOf(entry("1", "Coroutine", "x", createdAt = 5), entry("3", "Coroutines", "x", createdAt = 1)),
            emptyList()).single()
        assertEquals("Coroutines", bySaved.target.value)
        val byKey = suggestionsOf(listOf(entry("1", "Coroutine", "x"), entry("3", "Coroutines", "x")), emptyList()).single()
        assertEquals("Coroutine", byKey.target.value)
    }

    @Test fun directionCountsPrivateHolders() {
        val entries = listOf(entry("1", "Coroutine", "x"), entry("2", "Coroutines", "x"),
            entry("p1", "Coroutines", "x", isPrivate = true), entry("p2", "Coroutines", "x", isPrivate = true))
        val shown = suggestionsOf(entries, emptyList(), showPrivate = true).single()
        val hidden = suggestionsOf(entries, emptyList(), showPrivate = false).single()
        assertEquals("Coroutines", shown.target.value)
        assertEquals("Coroutines", hidden.target.value)
        assertEquals(1, hidden.target.holders)
        assertEquals(3, shown.target.holders)
    }

    @Test fun aliasedKeysProduceNoSuggestion() =
        assertTrue(suggestionsOf(coroutinePair, emptyList(), aliasKeys = setOf("coroutines")).isEmpty())

    @Test fun dismissedPairProducesNoSuggestionInEitherOrder() =
        assertTrue(suggestionsOf(coroutinePair, emptyList(), dismissed = setOf("coroutine" to "coroutines")).isEmpty())

    @Test fun privateOnlyKeysAreNotSuggestedWhileHidden() {
        val entries = listOf(entry("1", "Coroutine", "x"), entry("p", "Coroutines", "x", isPrivate = true))
        assertTrue(suggestionsOf(entries, emptyList(), showPrivate = false).isEmpty())
        assertEquals(1, suggestionsOf(entries, emptyList(), showPrivate = true).size)
    }

    @Test fun suggestionsSortedByReasonStrength() {
        val entries = listOf(entry("1", "Compose", "x"), entry("2", "Jetpack Compose", "x"),
            entry("3", "Container", "x"), entry("4", "Containers", "x"))
        assertEquals(listOf(MergeReason.PLURAL, MergeReason.SUBSET), suggestionsOf(entries, emptyList()).map { it.reason })
    }

    @Test fun verificationLibrarySuggestionsCoverEveryVariantPair() {
        val entries = entriesOf(library)
        val evidence = evidenceOf(library, entries.mapTo(HashSet()) { it.key })
        val pairs = suggestionsOf(entries, evidence, showPrivate = false).map { setOf(it.source.value, it.target.value) }
        for (pair in listOf(setOf("Compose", "Jetpack Compose"), setOf("マテリアル・デザイン", "マテリアルデザイン"),
            setOf("オープン・ソース", "オープンソース"), setOf("ぷろぐらみんぐ", "プログラミング"), setOf("Coroutine", "Coroutines"),
            setOf("Container", "Containers"), setOf("Google", "Google LLC"))) {
            assertTrue("$pair in $pairs", pair in pairs)
        }
        assertFalse(setOf("Go", "Google") in pairs)
        assertFalse(setOf("Java", "JavaScript") in pairs)
    }
}
