package me.bubblespark.tidilo.data

import org.json.JSONArray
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
        kept = listOf("1899", "2100", "Cyberpunk 2077", "ISO 27001")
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

    /** The words of each group, on their own. A name that only contains one stays. */
    private val neverKeywords = mapOf(
        "page furniture" to listOf(
            "TL;DR", "株式会社", "合同会社", "有限会社", "公式サイト", "公式ストア", "ストアページ", "プレスリリース", "インタビュー", "レビュー", "Review",
            "Settings", "Account", "Inbox", "Mailbox"
        ),
        "events" to listOf(
            "Advent Calendar", "アドベントカレンダー", "Conference", "Summit", "Meetup", "Workshop", "Webinar", "Hackathon",
            "Award", "Awards", "カンファレンス", "勉強会", "ミートアップ", "ハッカソン", "ウェビナー"
        ),
        "release states" to listOf(
            "GA", "General Availability", "Preview", "Public Preview", "Private Preview", "Early Access", "EA版",
            "Beta", "Alpha", "Canary", "Nightly", "LTS", "EOL", "RC", "Release Candidate", "WIP", "Changelog",
            "Release Notes", "Patch Notes", "Hotfix", "Patch", "Update", "Demo", "アップデート", "アプデ", "体験版", "製品版",
            "無料版", "早期アクセス"
        ),
        "sales" to listOf(
            "MSRP", "Deal", "Deals", "Sale", "Wishlist", "ウィッシュリスト", "キャンペーン", "プレゼントキャンペーン", "クーポン", "ポイント還元", "福袋",
            "初売り", "新春初売り", "年末年始セール", "クリスマスセール", "クリスマスSale", "Christmas Sale", "期間限定セール", "ホリデーセール", "中古品",
            "未使用品"
        ),
        "project parts" to listOf(
            "Issue", "Issues", "Pull Request", "Pull Requests", "Commit", "Branch", "Repository", "Repo", "Fork",
            "Release", "Package", "Library", "Framework", "Plugin", "Extension", "Component", "Cluster", "Pod",
            "Server", "Client", "Platform", "Dashboard", "Workspace", "Organization", "Project", "Team", "Tenant",
            "Business", "Order", "Orders", "Session", "Bundle", "Artwork", "Task", "Tasks", "Trailer", "トレイラー"
        ),
        "short forms" to listOf(
            "PR", "IR", "PM", "PO", "EM", "HR", "IP", "DB", "EC", "CD", "ESG"
        )
    )

    @Test
    fun automaticEntitiesDropEveryWordThatIsNeverAKeyword() {
        assertEquals(128, neverKeywords.values.flatten().distinct().size)
        neverKeywords.forEach { (group, words) ->
            assertEquals(group, emptyList<String>(), words.filter { EntityTagPolicy.filterAutomatic(listOf(it)).isNotEmpty() })
        }
        assertAutomatic(
            dropped = listOf("ＢＥＴＡ", "pull-request"),
            kept = listOf("Service", "Experience", "OSS", "SRE", "CLI", "GUI", "AI", "PC", "オープンソース",
                "GitHub Actions", "Pull Request Template", "Team Liquid")
        )
    }

    @Test
    fun automaticEntitiesIgnoreAYearBesideAListedWord() = assertAutomatic(
        dropped = listOf("Advent Calendar 2026", "AdventCalendar2026", "2026 Summit", "Summit '2026", "2026年福袋", "2026年 福袋", "News 2026"),
        kept = listOf("Acme Advent Calendar 2026", "Release 3000", "Release 2.0.26", "2026年")
    )

    private fun forms(vararg names: String) = EntityTagPolicy.dropWeakerForms(names.toList())

    /** `kept` holds the names from 50% after two forms of one name are resolved; 95% is a sure name. */
    @Test
    fun formsMatchTheReferenceDataOfTheKeywordModel() {
        for (file in listOf("names.json", "marks.json")) {
            val cases = JSONArray(javaClass.getResource("/keyword-model/$file")!!.readText())
            assertTrue(cases.length() > 0)
            for (i in 0 until cases.length()) {
                val case = cases.getJSONObject(i)
                val names = case.getJSONArray("names").let { all -> (0 until all.length()).map(all::getJSONArray) }
                    .associate { it.getString(0) to it.getDouble(2) }.filterValues { it >= 0.5 }
                val kept = case.getJSONArray("kept").let { all -> (0 until all.length()).map(all::getString) }
                assertEquals("$file $i", kept, EntityTagPolicy.dropWeakerForms(names.keys.toList()) { names.getValue(it) >= 0.95 })
            }
        }
    }

    @Test
    fun theEndOfALongerNameGivesWayInAnyOrder() {
        for ((long, short) in listOf("Nintendo Switch 2" to "Switch 2", "Nintendo Switch 2" to "SWITCH 2", "NTTドコモ" to "ドコモ",
            "ＮＴＴドコモ" to "ﾄﾞｺﾓ", "3Dプリンター" to "プリンター", "Zelda: Tears of the Kingdom" to "Tears of the Kingdom", "作品：副題" to "副題")) {
            assertEquals(listOf(long), forms(long, short))
            assertEquals(listOf(long), forms(short, long))
        }
    }

    @Test
    fun aBracketAtTheEndGivesWayToTheNameWithoutIt() {
        for (bracket in listOf("Acme 1（AB-1）", "Acme 1 (AB-1)", "ACME 1(AB-1)")) {
            assertEquals(listOf("Acme 1"), forms(bracket, "Acme 1"))
            assertEquals(listOf("Acme 1"), forms("Acme 1", bracket))
        }
        assertEquals(listOf("(株) Acme"), forms("(株) Acme", "Acme"))
    }

    @Test
    fun aBlankNameIsNoFormOfAnother() {
        for (blank in listOf("", " ", "　")) for (name in listOf("NTT", "(AB-1)", "Acme (AB-1)")) {
            assertFalse(EntityTagPolicy.givesWayTo(blank, name))
            assertFalse(EntityTagPolicy.givesWayTo(name, blank))
            assertEquals(listOf(blank, name), forms(blank, name))
        }
    }

    @Test
    fun namesThatAreNotFormsOfEachOtherBothStay() {
        val pairs = listOf("Switch 2" to "Switch", "Subnautica" to "Nautica", "スーパーマリオ" to "マリオ", "進撃の巨人" to "巨人",
            "任天堂スイッチ" to "スイッチ", "みどりのVPS" to "VPS", "iPhoneケース" to "ケース", "Tears of the Kingdom" to "Kingdom",
            "Foo (Bar) 2" to "Foo 2", "iOS・Android" to "Android", "Foo・Bar" to "Bar", "ドコモ・NTT" to "NTT") +
            listOf("for", "with", "and", "of", "Kit").map { "Acme $it PCIe 5.0" to "PCIe 5.0" }
        for ((a, b) in pairs) assertEquals(listOf(a, b), forms(a, b))
        assertEquals("a whole word only", listOf("Android Radeon"), forms("Android Radeon", "Radeon"))
    }

    @Test
    fun aSureNameOnlyGivesWayToASureOne() {
        fun kept(vararg sure: String) = EntityTagPolicy.dropWeakerForms(listOf("Radeon", "AMD Radeon")) { it in sure }
        assertEquals(listOf("Radeon", "AMD Radeon"), kept("Radeon"))
        assertEquals(listOf("AMD Radeon"), kept("Radeon", "AMD Radeon"))
        assertEquals(listOf("AMD Radeon"), kept("AMD Radeon"))
        assertEquals(listOf("AMD Radeon"), kept())
    }

    @Test
    fun aWeakerFormDoesNotConsumeTheEntityCap() {
        val topics = (1..9).map { "Topic$it" }
        assertEquals(topics + "Nintendo Switch 2", EntityTagPolicy.filterAutomatic(listOf("Switch 2") + topics + "Nintendo Switch 2"))
    }

    /** A page may declare thousands of tags, so comparing must stop at the limit. */
    @Test
    fun formsAreComparedOnlyUntilTheLimitIsReached() {
        val names = (1..5000).map { "Topic$it" }
        var comparisons = 0
        assertEquals(names.take(5), EntityTagPolicy.dropWeakerForms(names, limit = 5) { comparisons++; true })
        assertTrue("$comparisons", comparisons <= 2 * 5 * names.size)
    }

    /** Tags that give way do not count towards the limit, so the number of names read needs a bound of its own. */
    @Test
    fun aPageWhereMostTagsGiveWayIsNotReadToTheEnd() {
        var read = 0
        val tags = (1..20_000).asSequence().flatMap { sequenceOf("Topic$it (x)", "Topic$it") }.onEach { read++ }.asIterable()
        assertEquals((1..5).map { "Topic$it" }, EntityTagPolicy.filterAutomatic(tags, limit = 5))
        assertTrue("$read", read <= 501)
    }

    @Test
    fun manualNormalizationKeepsAutomaticNoise() {
        assertEquals(
            listOf("News", "2026", "engineering", "patterns", "software development", "webassembly/spec/issues/", "https://example.com/a", "Release", "Switch 2", "Nintendo Switch 2"),
            EntityTagPolicy.normalizeEntities(
                listOf("News", "2026", "engineering", "patterns", "software development", "webassembly/spec/issues/", "https://example.com/a", "Release", "Switch 2", "Nintendo Switch 2")
            )
        )
    }
}
