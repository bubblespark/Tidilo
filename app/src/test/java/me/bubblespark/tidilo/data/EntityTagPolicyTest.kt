package me.bubblespark.tidilo.data

import org.junit.Assert.*
import org.junit.Test

class EntityTagPolicyTest {

    @Test
    fun togglingDisplayValuePreservesHashIdentityInsteadOfTogglingPlainC() {
        assertEquals(listOf("C"), EntityTagPolicy.toggleDisplayEntity(listOf("#C", "C"), "#C"))
        assertEquals(listOf("C", "#C"), EntityTagPolicy.toggleDisplayEntity(listOf("C"), "#C"))
        assertEquals(listOf("#C"), EntityTagPolicy.toggleDisplayEntity(listOf("#C", "C"), "c"))
    }

    @Test
    fun displayEntityHelpersIgnoreEmptySkeletonRespectCapAndRemoveAllMatchingVariants() {
        val initial = listOf("Kotlin")
        for (empty in listOf("", "   ", "._-", "．＿－")) {
            assertEquals(initial, EntityTagPolicy.addDisplayEntity(initial, empty))
            assertEquals(initial, EntityTagPolicy.toggleDisplayEntity(initial, empty))
        }

        val full = (1..EntityTagPolicy.MAX_ENTITIES).map { "Tag$it" }
        assertEquals(full, EntityTagPolicy.addDisplayEntity(full, "Tag11"))
        assertEquals(full, EntityTagPolicy.toggleDisplayEntity(full, "Tag11"))
        assertEquals((1..9).map { "Tag$it" }, EntityTagPolicy.toggleDisplayEntity(full, "tag10"))

        assertEquals(
            listOf("Kotlin"),
            EntityTagPolicy.toggleDisplayEntity(listOf("Node.js", "Kotlin", "NODE_JS"), "ＮｏｄｅＪＳ")
        )
    }

    @Test
    fun maxEntitiesConstantIsTen() {
        assertEquals(10, EntityTagPolicy.MAX_ENTITIES)
    }

    @Test
    fun cleanTrimsWhitespaceAndStripsSingleLeadingHash() {
        assertEquals("android", EntityTagPolicy.clean("android"))
        assertEquals("android", EntityTagPolicy.clean("  android  "))
        assertEquals("compose", EntityTagPolicy.clean("#compose"))
        assertEquals("kotlin", EntityTagPolicy.clean("  #kotlin  "))
        assertEquals("c#", EntityTagPolicy.clean("c#"))
        assertEquals("#tag", EntityTagPolicy.clean("##tag"))
        assertNull(EntityTagPolicy.clean(""))
        assertNull(EntityTagPolicy.clean("   "))
        assertNull(EntityTagPolicy.clean("#"))
        assertNull(EntityTagPolicy.clean("  #  "))
        assertNull(EntityTagPolicy.clean(null))
    }

    @Test
    fun normalizeReturnsCleanedStringOrEmpty() {
        assertEquals("kotlin", EntityTagPolicy.normalize("  #kotlin  "))
        assertEquals("", EntityTagPolicy.normalize("   "))
        assertEquals("", EntityTagPolicy.normalize("#"))
    }

    @Test
    fun normalizeEntitiesCleansDeduplicatesAndCaps() {
        val raw = listOf(
            "  #Kotlin  ",
            "kotlin",
            "",
            "   ",
            "#",
            "Compose",
            "#compose",
            "Android",
            "ANDROID"
        ) + (1..15).map { "Topic$it" }

        val normalized = EntityTagPolicy.normalizeEntities(raw)

        val expected = listOf("Kotlin", "Compose", "Android") + (1..7).map { "Topic$it" }
        assertEquals(10, normalized.size)
        assertEquals(expected, normalized)
    }

    @Test
    fun separatorOnlyEntitiesAreIgnored() {
        for (value in listOf("._-", " # . _ - ", "．＿－")) {
            assertNull(EntityTagPolicy.clean(value))
            assertEquals("", EntityTagPolicy.normalize(value))
            assertEquals(emptyList<String>(), EntityTagPolicy.normalizeEntities(listOf(value)))
        }
    }

    @Test
    fun skeletonVariantsKeepFirstSpellingAndPosition() {
        assertEquals(
            listOf("Jetpack Compose", "Node.js", "C++", "C#"),
            EntityTagPolicy.normalizeEntities(listOf(" #Jetpack Compose ", "Node.js", "JETPACK_COMPOSE", "NodeJS", "C++", "C#", "Ｊｅｔｐａｃｋ－Ｃｏｍｐｏｓｅ"))
        )
    }

    @Test
    fun duplicatesDoNotConsumeDistinctEntityCapacity() {
        val raw = listOf("Jetpack Compose", "jetpack-compose", "JETPACK_COMPOSE") + (1..10).map { "Tag$it" }
        assertEquals(listOf("Jetpack Compose") + (1..9).map { "Tag$it" }, EntityTagPolicy.normalizeEntities(raw))
    }

    private fun assertAutomatic(dropped: List<String>, kept: List<String>) {
        dropped.forEach { assertEquals("Expected to drop '$it'", emptyList<String>(), EntityTagPolicy.filterAutomatic(listOf(it))) }
        kept.forEach { assertEquals("Expected to keep '$it'", listOf(it), EntityTagPolicy.filterAutomatic(listOf(it))) }
    }

    @Test
    fun automaticEntitiesDropWholeYearsOnly() = assertAutomatic(
        dropped = listOf("2026", "1900", "2099", "#2025"),
        kept = listOf("1899", "2100", "Cyberpunk 2077", "ISO 27001", "AdventCalendar2026")
    )

    @Test
    fun automaticEntitiesDropListedWordsByExactSkeleton() = assertAutomatic(
        dropped = listOf("latest", "最新", "最強", "まとめ", "入門", "おすすめ", "guide", "Guide", "News", "NEWS",
            "Tech", "Apps", "Blog", "ニュース", "ブログ", "Uncategorized", "未分類"),
        kept = listOf("Guidepost", "Hacker News", "TechCrunch", "FinTech", "GitHub Blog", "最新技術")
    )

    @Test
    fun automaticEntitiesDropGenericLabelsButKeepNamesContainingThem() = assertAutomatic(
        dropped = listOf("Technology", "App", "Blogs", "Article", "Articles", "Post", "Posts", "General", "Misc",
            "Other", "記事", "その他"),
        kept = listOf("MIT Technology Review", "Apple", "Blogspot", "Article 9", "Articles of Association",
            "The Washington Post", "Postscript", "General Motors", "Miscanthus", "Otherside", "記事作成", "その他の生物")
    )

    @Test
    fun automaticEntitiesDropPlaceholderValues() = assertAutomatic(
        dropped = listOf("None", "none", "NONE", "null", "Null", "undefined", "nil", "n/a", "N/A", " #None ", "-", "", "   "),
        kept = listOf("Nonetheless", "Null Safety", "Undefined Behavior", "Nil Desperandum", "NA", "Na")
    )

    @Test
    fun automaticEntitiesDropLowercaseAsciiKeyValueTokens() = assertAutomatic(
        dropped = listOf("pagetype:stream", "section:tech-news"),
        kept = listOf("Re:Zero", "PageType:Stream", "作品:名前")
    )

    @Test
    fun automaticEntitiesDropEntriesLongerThanTheCodePointLimit() {
        val atLimit = "😀".repeat(EntityTagPolicy.MAX_AUTOMATIC_ENTITY_LENGTH)
        assertEquals(40, EntityTagPolicy.MAX_AUTOMATIC_ENTITY_LENGTH)
        assertAutomatic(dropped = listOf("${atLimit}a"), kept = listOf(atLimit))
    }

    @Test
    fun automaticNoiseDoesNotConsumeTheEntityCap() {
        val topics = (1..10).map { "Topic$it" }
        assertEquals(topics, EntityTagPolicy.filterAutomatic(listOf("News", "webassembly/spec/issues/", "https://example.com/a") + topics))
    }

    @Test
    fun automaticEntitiesDropUrlsAndPathsButKeepSingleSlashTerms() = assertAutomatic(
        dropped = listOf(
            "webassembly/spec/issues/", "https://example.com/a", "http://example.com",
            "ftp://files.example", "a/b/c", "issues/", "  #webassembly/spec/issues/  ",
            "webassembly／spec／issues／", "https：／／example.com／a"
        ),
        kept = listOf("CI/CD", "CI／CD", "TCP/IP", "C/C++", "X/Twitter")
    )

    @Test
    fun automaticEntitiesDropGenericFieldAndFillerLabelsButKeepLongerNames() = assertAutomatic(
        dropped = listOf(
            "engineering", "Engineering", "software", "development", "Development",
            "software development", "software-development", "programming",
            "pattern", "patterns", "practice", "practices",
            "user", "users", "type", "types", "module", "modules",
            "documentation", "specification", "website"
        ),
        kept = listOf(
            "Design Patterns", "Software Engineering at Google", "Material Design",
            "Web Development", "Functional Programming", "Best Practices",
            "User Interface", "TypeScript", "ES Modules",
            "API Documentation", "OpenAPI Specification", "Static Website"
        )
    )

    @Test
    fun manualNormalizationKeepsAutomaticNoise() {
        assertEquals(
            listOf("News", "2026", "engineering", "patterns", "software development", "webassembly/spec/issues/", "https://example.com/a"),
            EntityTagPolicy.normalizeEntities(
                listOf("News", "2026", "engineering", "patterns", "software development", "webassembly/spec/issues/", "https://example.com/a")
            )
        )
    }
}
