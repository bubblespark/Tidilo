package me.bubblespark.tidilo.data.db

import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import java.security.MessageDigest

internal fun openMigratedDatabase(context: Context, name: String): AppDatabase =
    Room.databaseBuilder(context, AppDatabase::class.java, name)
        .addMigrations(
            AppDatabase.MIGRATION_1_2,
            AppDatabase.MIGRATION_2_3,
            AppDatabase.MIGRATION_3_4,
            AppDatabase.MIGRATION_4_5,
            AppDatabase.MIGRATION_5_6,
            AppDatabase.MIGRATION_6_7,
            AppDatabase.MIGRATION_7_8,
            AppDatabase.MIGRATION_8_9,
            AppDatabase.MIGRATION_9_10,
            AppDatabase.MIGRATION_10_11,
            AppDatabase.MIGRATION_11_12,
            AppDatabase.MIGRATION_12_13,
            AppDatabase.MIGRATION_13_14,
            AppDatabase.MIGRATION_14_15,
            AppDatabase.MIGRATION_15_16,
            AppDatabase.MIGRATION_16_17,
            AppDatabase.MIGRATION_17_18,
            AppDatabase.MIGRATION_18_19,
            AppDatabase.MIGRATION_19_20,
            AppDatabase.MIGRATION_20_21,
            AppDatabase.MIGRATION_21_22,
            AppDatabase.MIGRATION_22_23,
            AppDatabase.MIGRATION_23_24,
            AppDatabase.MIGRATION_24_25,
            AppDatabase.MIGRATION_25_26,
            AppDatabase.MIGRATION_26_27,
            AppDatabase.MIGRATION_27_28,
            AppDatabase.MIGRATION_28_29,
            AppDatabase.MIGRATION_29_30,
            AppDatabase.MIGRATION_30_31,
            AppDatabase.MIGRATION_31_32,
            AppDatabase.MIGRATION_32_33,
        )
        .addCallback(AppDatabase.DERIVED_DATA_CALLBACK)
        .build()

internal fun columns(db: SupportSQLiteDatabase, table: String): List<String> =
    db.query("PRAGMA table_info($table)").use { cursor ->
        buildList { while (cursor.moveToNext()) add(cursor.getString(1)) }
    }

/** Hashes all original columns with bounded memory, including nulls and column boundaries. */
internal fun fingerprint(db: SupportSQLiteDatabase, table: String, columns: List<String>): String {
    val digest = MessageDigest.getInstance("SHA-256")
    db.query("SELECT ${columns.joinToString { "`$it`" }} FROM $table ORDER BY id").use { cursor ->
        while (cursor.moveToNext()) {
            for (index in columns.indices) {
                val value = if (cursor.isNull(index)) "N;" else {
                    val text = cursor.getString(index)
                    "S${text.length}:$text;"
                }
                digest.update(value.toByteArray(Charsets.UTF_8))
            }
        }
    }
    return digest.digest().joinToString("") { "%02x".format(it) }
}

internal fun removeStandardClassificationColumns(execSql: (String) -> Unit) {
    for (column in listOf("standardCategory", "standardSubcategory", "standardClassificationEvaluated")) {
        execSql("ALTER TABLE import_tasks DROP COLUMN $column")
    }
}

internal fun restoreLegacyAiSkippedColumns(execSql: (String) -> Unit) {
    execSql("ALTER TABLE bookmarks ADD COLUMN isAiSkipped INTEGER NOT NULL DEFAULT 0")
    execSql("CREATE INDEX IF NOT EXISTS index_bookmarks_isAiSkipped ON bookmarks(isAiSkipped)")
    execSql("ALTER TABLE trashed_bookmarks ADD COLUMN isAiSkipped INTEGER NOT NULL DEFAULT 0")
}

/** The current name of a column that a migration renamed. */
internal fun currentColumn(name: String): String = when (name) {
    "isNsfw" -> "isPrivate"
    "rssPublishedAt" -> "publishedAt"
    else -> name
}

/** Undoes v33 on a current-schema database: keeps only the feed's date of an article. */
internal fun undoVersion33(execSql: (String) -> Unit) {
    for (table in listOf("bookmarks", "trashed_bookmarks", "import_tasks")) {
        execSql("ALTER TABLE `$table` RENAME COLUMN `publishedAt` TO `rssPublishedAt`")
        execSql("ALTER TABLE `$table` DROP COLUMN `publishedDateOnly`")
        execSql("ALTER TABLE `$table` DROP COLUMN `publishedSource`")
    }
}

/** Undoes v33 and v32 on a current-schema database: also removes the numbers of a keyword run. */
internal fun undoVersion32(execSql: (String) -> Unit) {
    undoVersion33(execSql)
    execSql("ALTER TABLE `keyword_tagging` DROP COLUMN `emptyAtStart`")
    execSql("DROP TABLE `keyword_run_result`")
}

/** Undoes v32 and v31 on a current-schema database: also removes the count of attempts. */
internal fun undoVersion31(execSql: (String) -> Unit) {
    undoVersion32(execSql)
    execSql("ALTER TABLE `keyword_tagging` DROP COLUMN `attempts`")
}

/** Undoes v31 and v30 on a current-schema database: also removes the keyword model's tables and puts the page tag table of v29 back. */
internal fun undoVersion30(execSql: (String) -> Unit) {
    undoVersion31(execSql)
    execSql("DROP TABLE `keyword_tagging`")
    execSql("DROP TABLE `keyword_run_additions`")
    execSql("CREATE TABLE `old_candidates` (`bookmarkId` TEXT NOT NULL, `position` INTEGER NOT NULL, `value` TEXT NOT NULL, `skeletonKey` TEXT NOT NULL, PRIMARY KEY(`bookmarkId`, `position`), FOREIGN KEY(`bookmarkId`) REFERENCES `bookmarks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
    execSql("INSERT INTO `old_candidates` SELECT `bookmarkId`, `position`, `value`, `skeletonKey` FROM `entity_candidates`")
    execSql("DROP TABLE `entity_candidates`")
    execSql("ALTER TABLE `old_candidates` RENAME TO `entity_candidates`")
    execSql("CREATE INDEX `index_entity_candidates_bookmarkId` ON `entity_candidates` (`bookmarkId`)")
    execSql("CREATE INDEX `index_entity_candidates_skeletonKey` ON `entity_candidates` (`skeletonKey`)")
}

/** Undoes v30 and v29 on a current-schema database: also removes the pin time of collections. */
internal fun undoVersion29(execSql: (String) -> Unit) {
    undoVersion30(execSql)
    execSql("ALTER TABLE `collections` DROP COLUMN `pinnedAt`")
}

/** Undoes v29 and v28 on a current-schema database: also removes the feed XML failure count. */
internal fun undoVersion28(execSql: (String) -> Unit) {
    undoVersion29(execSql)
    execSql("ALTER TABLE `rss_feeds` DROP COLUMN `acquisitionXmlFailures`")
}

/** Undoes v28 and v27 on a current-schema database: also removes the page details queue. */
internal fun undoVersion27(execSql: (String) -> Unit) {
    undoVersion28(execSql)
    execSql("DROP TABLE IF EXISTS `bookmark_enrichment_queue`")
}

/** Undoes v27 and v26 on a current-schema database: also removes entity aliases, merge dismissals, and the Discover stale mark. */
internal fun undoVersion26(execSql: (String) -> Unit) {
    undoVersion27(execSql)
    execSql("DROP TABLE IF EXISTS `entity_aliases`")
    execSql("DROP TABLE IF EXISTS `entity_merge_dismissals`")
    execSql("ALTER TABLE `discover_snapshot_meta` DROP COLUMN `stale`")
}

/** Undoes v26 and v25 on a current-schema database: also removes entity candidates and import task page tags. */
internal fun undoVersion25(execSql: (String) -> Unit) {
    undoVersion26(execSql)
    execSql("DROP TABLE IF EXISTS `entity_candidates`")
    execSql("ALTER TABLE `import_tasks` DROP COLUMN `pageTags`")
}

/** Undoes v25 and v24 on a current-schema database: also removes the Discover tables. */
internal fun dropDiscoverTables(execSql: (String) -> Unit) {
    undoVersion25(execSql)
    for (table in listOf("discover_snapshot", "discover_map", "discover_snapshot_meta", "rediscovery_suppressions", "rediscovery_topic_mutes")) {
        execSql("DROP TABLE IF EXISTS `$table`")
    }
}

/** Undoes v24 and v23 on a current-schema database: restores the engagement counters and removes the event log. */
internal fun restoreEngagementCounters(execSql: (String) -> Unit) {
    dropDiscoverTables(execSql)
    execSql("DROP TABLE IF EXISTS `engagement_events`")
    for (table in listOf("bookmarks", "trashed_bookmarks")) {
        for (column in listOf("browserOpenCount", "detailViewCount", "summaryPeekCount")) {
            execSql("ALTER TABLE `$table` ADD COLUMN `$column` INTEGER NOT NULL DEFAULT 0")
        }
    }
}

/** Rewinds a current-schema database below v22; every such rewind also undoes v23. */
internal fun rewindPrivateColumnsToLegacyNsfw(execSql: (String) -> Unit, includeDomainPolicies: Boolean) {
    restoreEngagementCounters(execSql)
    execSql("DROP INDEX IF EXISTS `index_bookmarks_isPrivate`")
    execSql("ALTER TABLE `bookmarks` RENAME COLUMN `isPrivate` TO `isNsfw`")
    execSql("CREATE INDEX IF NOT EXISTS `index_bookmarks_isNsfw` ON `bookmarks` (`isNsfw`)")
    execSql("ALTER TABLE `trashed_bookmarks` RENAME COLUMN `isPrivate` TO `isNsfw`")
    execSql("ALTER TABLE `import_tasks` RENAME COLUMN `isPrivate` TO `isNsfw`")
    if (includeDomainPolicies) {
        execSql("ALTER TABLE `domain_policies` RENAME COLUMN `isPrivate` TO `isNsfw`")
    } else {
        execSql("DROP TABLE IF EXISTS `domain_policies`")
    }
}
