package me.bubblespark.tidilo.data

import java.text.Normalizer

/**
 * Shared non-UI policy for normalizing, deduplicating, and bounding entity tags.
 *
 * Entity tags adhere to the following rules:
 * - Leading and trailing whitespace is trimmed.
 * - A single leading '#' prefix is removed, followed by trimming again.
 * - Entries with empty skeleton keys are ignored.
 * - Deduplication uses skeleton identity, preserving insertion order and the original spelling
 *   of the first encountered occurrence.
 * - The list size is capped at [MAX_ENTITIES].
 *
 * Automatic sources (AI proposals, page tags, RSS categories) also pass [filterAutomatic]; manual input never does.
 */
object EntityTagPolicy {
    const val MAX_ENTITIES = 10
    const val MAX_AUTOMATIC_ENTITY_LENGTH = 40

    /** Most names of one page that are compared. Far above any real page; comparing costs names squared when most give way. */
    private const val MAX_COMPARED_NAMES = 500

    private val YEAR = Regex("(19|20)\\d{2}")
    private val YEAR_BESIDE_NAME = Regex("^(?:19|20)\\d{2}年?|['’]?(?:19|20)\\d{2}年?$")
    private val BRACKET = Regex("\\([^)]*\\)")
    /** Spelled out because `\b` treats Japanese letters differently on Android and on the JVM. */
    private val LINK_WORD = Regex("(?<![A-Za-z0-9_])(?:for|with|and|of|kit)(?![A-Za-z0-9_])", RegexOption.IGNORE_CASE)
    private val KEY_VALUE = Regex("[a-z0-9_-]+:[a-z0-9_.-]+")
    private val AUTOMATIC_NOISE_KEYS = listOf(
        "latest", "最新", "最強", "まとめ", "入門", "おすすめ", "guide",
        "news", "tech", "technology", "app", "apps", "blog", "blogs", "article", "articles", "post", "posts",
        "general", "misc", "other", "uncategorized", "ニュース", "ブログ", "記事", "その他", "未分類",
        "engineering", "software", "development", "software development", "programming",
        "pattern", "patterns", "practice", "practices", "user", "users", "type", "types",
        "module", "modules", "documentation", "specification", "website",
        "none", "null", "undefined", "nil", "n/a",
        // Page furniture and company forms
        "TL;DR", "株式会社", "合同会社", "有限会社", "公式サイト", "公式ストア", "ストアページ", "プレスリリース", "インタビュー", "レビュー", "Review", "Settings",
        "Account", "Inbox", "Mailbox",
        // Events without their host
        "Advent Calendar", "アドベントカレンダー", "Conference", "Summit", "Meetup", "Workshop", "Webinar", "Hackathon", "Award",
        "Awards", "カンファレンス", "勉強会", "ミートアップ", "ハッカソン", "ウェビナー",
        // States of a release
        "GA", "General Availability", "Preview", "Public Preview", "Private Preview", "Early Access", "EA版", "Beta",
        "Alpha", "Canary", "Nightly", "LTS", "EOL", "RC", "Release Candidate", "WIP", "Changelog", "Release Notes",
        "Patch Notes", "Hotfix", "Patch", "Update", "Demo", "アップデート", "アプデ", "体験版", "製品版", "無料版", "早期アクセス",
        // Sales
        "MSRP", "Deal", "Deals", "Sale", "Wishlist", "ウィッシュリスト", "キャンペーン", "プレゼントキャンペーン", "クーポン", "ポイント還元", "福袋",
        "初売り", "新春初売り", "年末年始セール", "クリスマスセール", "クリスマスSale", "Christmas Sale", "期間限定セール", "ホリデーセール", "中古品", "未使用品",
        // Parts of a project or product without its name
        "Issue", "Issues", "Pull Request", "Pull Requests", "Commit", "Branch", "Repository", "Repo", "Fork",
        "Release", "Package", "Library", "Framework", "Plugin", "Extension", "Component", "Cluster", "Pod", "Server",
        "Client", "Platform", "Dashboard", "Workspace", "Organization", "Project", "Team", "Tenant", "Business",
        "Order", "Orders", "Session", "Bundle", "Artwork", "Task", "Tasks", "Trailer", "トレイラー",
        // Short forms with several meanings
        "PR", "IR", "PM", "PO", "EM", "HR", "IP", "DB", "EC", "CD", "ESG"
    ).map(::entitySkeletonKey).toSet()

    /**
     * Cleans an entity tag by trimming whitespace and removing one leading '#' prefix.
     * Returns null if the skeleton key is empty or if the input is null.
     */
    fun clean(entity: String?): String? {
        if (entity == null) return null
        val normalized = entity.trim().removePrefix("#").trim()
        return normalized.takeIf { entitySkeletonKey(it).isNotEmpty() }
    }

    /**
     * Normalizes a raw entity tag, or returns an empty string if blank.
     */
    fun normalize(entity: String): String =
        clean(entity).orEmpty()

    /** Adds a stored/display value if non-blank, not already present by skeleton identity, and below [MAX_ENTITIES], without reinterpreting a leading hash as raw input. */
    fun addDisplayEntity(current: List<String>, entity: String): List<String> {
        val key = entitySkeletonKey(entity)
        if (key.isEmpty() || current.size >= MAX_ENTITIES || current.any { entitySkeletonKey(it) == key }) return current
        return current + entity
    }

    /** Toggles a stored/display value by key without reinterpreting a leading hash as raw input. */
    fun toggleDisplayEntity(current: List<String>, entity: String): List<String> {
        val key = entitySkeletonKey(entity)
        if (key.isEmpty()) return current
        return if (current.any { entitySkeletonKey(it) == key }) {
            current.filterNot { entitySkeletonKey(it) == key }
        } else if (current.size < MAX_ENTITIES) {
            current + entity
        } else {
            current
        }
    }

    /**
     * Normalizes an iterable of raw entity strings:
     * trims whitespace, strips leading '#', filters out blanks, deduplicates by skeleton identity
     * keeping the first encountered casing and order, capped at [limit] (default [MAX_ENTITIES]).
     */
    fun normalizeEntities(rawEntities: Iterable<String>, limit: Int = MAX_ENTITIES): List<String> {
        val result = mutableListOf<String>()
        val keys = mutableSetOf<String>()
        for (raw in rawEntities) {
            val clean = clean(raw) ?: continue
            if (result.size >= limit) break
            if (keys.add(entitySkeletonKey(clean))) {
                result.add(clean)
            }
        }
        return result
    }

    /**
     * Normalizes entities from automatic sources like [normalizeEntities], first dropping whole years
     * (1900–2099), generic labels and placeholders (`None`, `null`, `N/A`) matched exactly by skeleton key
     * without a year beside them, lowercase ASCII `key:value` tokens,
     * URLs or paths (`://`, trailing `/`, or two or more `/`), and entries longer than
     * [MAX_AUTOMATIC_ENTITY_LENGTH] code points. Of two forms of one name one stays ([dropWeakerForms]).
     * Only the first [MAX_COMPARED_NAMES] names take part.
     */
    fun filterAutomatic(rawEntities: Iterable<String>, limit: Int = MAX_ENTITIES): List<String> =
        dropWeakerForms(
            normalizeEntities(rawEntities.asSequence().filterNot(::isAutomaticNoise).asIterable(), MAX_COMPARED_NAMES), limit
        )

    /**
     * The first [limit] of [names] that give way to no other name of the page. A sure name gives way only to a sure one:
     * a source with percentages passes its names from 50% and calls those from 95% sure; other sources always follow the rule.
     */
    fun dropWeakerForms(names: List<String>, limit: Int = Int.MAX_VALUE, isSure: (String) -> Boolean = { true }): List<String> =
        // Lazy, so that a page with thousands of tags is compared only until the limit is reached.
        names.asSequence()
            .filter { name -> names.none { other -> (isSure(other) || !isSure(name)) && givesWayTo(name, other) } }
            .take(limit).toList()

    /**
     * Whether [name] is the weaker of two forms of one name beside [other]: [other] with a bracket behind it
     * ("Acme 1（AB-1）" beside "Acme 1"), or the end of [other] ("Switch 2" beside "Nintendo Switch 2").
     */
    fun givesWayTo(name: String, other: String): Boolean {
        val a = Normalizer.normalize(name, Normalizer.Form.NFKC)
        val b = Normalizer.normalize(other, Normalizer.Form.NFKC)
        if (a.isBlank() || b.isBlank()) return false
        return (a.startsWith(b, ignoreCase = true) && BRACKET.matches(a.substring(b.length).trimStart())) || isEndOf(a, b)
    }

    /** After a space or colon without a [LINK_WORD] ahead, or where the text changes between Japanese and another script. */
    private fun isEndOf(short: String, long: String): Boolean {
        if (long.length <= short.length || !long.endsWith(short, ignoreCase = true)) return false
        val head = long.dropLast(short.length)
        val before = head.last()
        if (before.isWhitespace() || before == ':') return !LINK_WORD.containsMatchIn(head)
        return (before in 'A'..'Z' || isKatakanaOrKanji(before)) && short.first().isLetter() &&
            isJapanese(before) != isJapanese(short.first())
    }

    /** Without the signs `゠` and `・` of the katakana block: a middle dot separates two names. */
    private fun isKatakanaOrKanji(char: Char) = (char in '\u30A1'..'\u30FF' && char != '・') || char in '\u4E00'..'\u9FFF'
    private fun isJapanese(char: Char) = char in '\u3040'..'\u309F' || isKatakanaOrKanji(char)

    internal fun isAutomaticNoise(raw: String): Boolean {
        val clean = clean(raw) ?: return false
        val key = entitySkeletonKey(clean)
        val nfkc = Normalizer.normalize(clean, Normalizer.Form.NFKC)
        return YEAR.matches(key) || entitySkeletonKey(nfkc.replace(YEAR_BESIDE_NAME, "")) in AUTOMATIC_NOISE_KEYS ||
            KEY_VALUE.matches(clean) ||
            "://" in nfkc || nfkc.endsWith('/') || nfkc.count { it == '/' } >= 2 ||
            clean.codePointCount(0, clean.length) > MAX_AUTOMATIC_ENTITY_LENGTH
    }
}
