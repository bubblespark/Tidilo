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

    private val YEAR = Regex("(19|20)\\d{2}")
    private val KEY_VALUE = Regex("[a-z0-9_-]+:[a-z0-9_.-]+")
    private val AUTOMATIC_NOISE_KEYS = listOf(
        "latest", "最新", "最強", "まとめ", "入門", "おすすめ", "guide",
        "news", "tech", "technology", "app", "apps", "blog", "blogs", "article", "articles", "post", "posts",
        "general", "misc", "other", "uncategorized", "ニュース", "ブログ", "記事", "その他", "未分類",
        "engineering", "software", "development", "software development", "programming",
        "pattern", "patterns", "practice", "practices", "user", "users", "type", "types",
        "module", "modules", "documentation", "specification", "website",
        "none", "null", "undefined", "nil", "n/a"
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

    /**
     * Adds an entity tag to the current list if non-blank, not already present by skeleton identity,
     * and the list size is strictly below [MAX_ENTITIES].
     * Preserves insertion order and the original casing of the first added occurrence.
     */
    fun addEntity(current: List<String>, newEntity: String): List<String> {
        val clean = clean(newEntity) ?: return current
        if (current.size >= MAX_ENTITIES) return current
        val key = entitySkeletonKey(clean)
        if (current.any { entitySkeletonKey(it) == key }) return current
        return current + clean
    }

    /**
     * Toggles an entity tag in the current list: removes if present by skeleton identity,
     * or adds if absent and list size is below [MAX_ENTITIES].
     */
    fun toggleEntity(current: List<String>, entity: String): List<String> {
        val clean = clean(entity) ?: return current
        return toggleDisplayEntity(current, clean)
    }

    /** Adds a stored/display value like [addEntity], without reinterpreting a leading hash as raw input. */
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
     * (1900–2099), generic labels and placeholders (`None`, `null`, `N/A`) matched exactly by skeleton key, lowercase ASCII `key:value` tokens,
     * URLs or paths (`://`, trailing `/`, or two or more `/`), and entries longer than
     * [MAX_AUTOMATIC_ENTITY_LENGTH] code points.
     */
    fun filterAutomatic(rawEntities: Iterable<String>, limit: Int = MAX_ENTITIES): List<String> =
        normalizeEntities(rawEntities.filterNot(::isAutomaticNoise), limit)

    internal fun isAutomaticNoise(raw: String): Boolean {
        val clean = clean(raw) ?: return false
        val key = entitySkeletonKey(clean)
        val nfkc = Normalizer.normalize(clean, Normalizer.Form.NFKC)
        return YEAR.matches(key) || key in AUTOMATIC_NOISE_KEYS || KEY_VALUE.matches(clean) ||
            "://" in nfkc || nfkc.endsWith('/') || nfkc.count { it == '/' } >= 2 ||
            clean.codePointCount(0, clean.length) > MAX_AUTOMATIC_ENTITY_LENGTH
    }
}
