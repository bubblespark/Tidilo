package me.bubblespark.tidilo.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

/**
 * Main Room database for Tidilo.
 */
@Database(
    entities = [
        BookmarkEntity::class,
        CollectionEntity::class,
        BookmarkCollectionCrossRef::class,
        BookmarkEntityOccurrence::class,
        EntityCandidateEntity::class,
        TrashedBookmarkEntity::class,
        RssFeedEntity::class,
        RssSeenItemEntity::class,
        RssImageCleanupEntity::class,
        ImportTaskEntity::class,
        ImportNotificationEntity::class,
        RssNotificationRunEntity::class,
        RssNotificationItemEntity::class,
        DomainPolicyEntity::class,
        EngagementEventEntity::class,
        DiscoverSnapshotEntity::class,
        DiscoverMapEntity::class,
        DiscoverSnapshotMetaEntity::class,
        RediscoverySuppressionEntity::class,
        RediscoveryTopicMuteEntity::class,
        EntityAliasEntity::class,
        EntityMergeDismissalEntity::class,
        BookmarkEnrichmentEntity::class,
        KeywordTaggingEntity::class,
        KeywordRunAddition::class,
        KeywordRunResult::class
    ],
    version = 33,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class AppDatabase : RoomDatabase() {
    abstract fun collectionDao(): CollectionDao

    abstract fun rssDao(): RssDao

    abstract fun bookmarkDao(): BookmarkDao
    abstract fun entityCandidateDao(): EntityCandidateDao
    abstract fun keywordTaggingDao(): KeywordTaggingDao
    abstract fun trashDao(): TrashDao
    abstract fun importTaskDao(): ImportTaskDao
    abstract fun importNotificationDao(): ImportNotificationDao
    abstract fun rssNotificationDao(): RssNotificationDao
    abstract fun domainPolicyDao(): DomainPolicyDao
    abstract fun engagementDao(): EngagementDao
    abstract fun discoverDao(): DiscoverDao
    abstract fun entityMergeDao(): EntityMergeDao
    abstract fun backupDao(): BackupDao
    abstract fun bookmarkEnrichmentDao(): BookmarkEnrichmentDao
    abstract fun relatedBookmarkDao(): RelatedBookmarkDao
    abstract fun bookmarkSelectionDao(): BookmarkSelectionDao

    companion object {
        /** Turns the feed's date into the publication date of every page, and adds whether it is only a day and where it came from. */
        val MIGRATION_32_33 = object : Migration(32, 33) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("bookmarks", "trashed_bookmarks", "import_tasks")) {
                    db.execSQL("ALTER TABLE `$table` RENAME COLUMN `rssPublishedAt` TO `publishedAt`")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `publishedDateOnly` INTEGER")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `publishedSource` TEXT")
                    db.execSQL("UPDATE `$table` SET publishedDateOnly = 0, publishedSource = 'FEED' WHERE publishedAt IS NOT NULL")
                }
            }
        }

        /** Adds which bookmarks of a keyword run had no keyword at its start, and the result of the last run. Additive only. */
        val MIGRATION_31_32 = object : Migration(31, 32) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `keyword_tagging` ADD COLUMN `emptyAtStart` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("CREATE TABLE IF NOT EXISTS `keyword_run_result` (`id` INTEGER NOT NULL, `added` INTEGER NOT NULL, `emptyBefore` INTEGER NOT NULL, `emptyAfter` INTEGER NOT NULL, PRIMARY KEY(`id`))")
            }
        }

        /** Adds how often the keyword model began to read a bookmark without a result. Additive only. */
        val MIGRATION_30_31 = object : Migration(30, 31) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `keyword_tagging` ADD COLUMN `attempts` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /**
         * Adds the keyword model's tagging state and run record, and the source and percentage of a candidate. The source
         * joins the primary key, so `entity_candidates` is built anew; every existing candidate is a page tag.
         */
        val MIGRATION_29_30 = object : Migration(29, 30) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `keyword_tagging` (`bookmarkId` TEXT NOT NULL, `state` TEXT NOT NULL, `inRun` INTEGER NOT NULL, PRIMARY KEY(`bookmarkId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `keyword_run_additions` (`bookmarkId` TEXT NOT NULL, `skeletonKey` TEXT NOT NULL, PRIMARY KEY(`bookmarkId`, `skeletonKey`))")
                db.execSQL("CREATE TABLE `entity_candidates_new` (`bookmarkId` TEXT NOT NULL, `position` INTEGER NOT NULL, `value` TEXT NOT NULL, `skeletonKey` TEXT NOT NULL, `source` TEXT NOT NULL, `percentage` REAL, PRIMARY KEY(`bookmarkId`, `source`, `position`), FOREIGN KEY(`bookmarkId`) REFERENCES `bookmarks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("INSERT INTO `entity_candidates_new` (`bookmarkId`, `position`, `value`, `skeletonKey`, `source`) SELECT `bookmarkId`, `position`, `value`, `skeletonKey`, 'PAGE' FROM `entity_candidates`")
                db.execSQL("DROP TABLE `entity_candidates`")
                db.execSQL("ALTER TABLE `entity_candidates_new` RENAME TO `entity_candidates`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_candidates_bookmarkId` ON `entity_candidates` (`bookmarkId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_candidates_skeletonKey` ON `entity_candidates` (`skeletonKey`)")
            }
        }

        /** Adds the time a collection was pinned; every existing collection stays unpinned. Additive only. */
        val MIGRATION_28_29 = object : Migration(28, 29) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `collections` ADD COLUMN `pinnedAt` INTEGER")
            }
        }

        /** Adds the transient XML failure count of a feed's current acquisition. Additive only. */
        val MIGRATION_27_28 = object : Migration(27, 28) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `rss_feeds` ADD COLUMN `acquisitionXmlFailures` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds the queue of bookmarks whose page details are still to be fetched. Additive only. */
        val MIGRATION_26_27 = object : Migration(26, 27) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `bookmark_enrichment_queue` (`bookmarkId` TEXT NOT NULL, `attempts` INTEGER NOT NULL, `retryAt` INTEGER NOT NULL, `state` TEXT NOT NULL, PRIMARY KEY(`bookmarkId`), FOREIGN KEY(`bookmarkId`) REFERENCES `bookmarks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
            }
        }

        /** Adds entity aliases, merge dismissals, and the Discover snapshot stale mark. Additive only. */
        val MIGRATION_25_26 = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `entity_aliases` (`fromKey` TEXT NOT NULL, `fromValue` TEXT NOT NULL, `fromPrivateOnly` INTEGER NOT NULL, `toKey` TEXT NOT NULL, `toValue` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`fromKey`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_aliases_toKey` ON `entity_aliases` (`toKey`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `entity_merge_dismissals` (`firstKey` TEXT NOT NULL, `secondKey` TEXT NOT NULL, `reason` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, PRIMARY KEY(`firstKey`, `secondKey`))")
                db.execSQL("ALTER TABLE `discover_snapshot_meta` ADD COLUMN `stale` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Adds page tag entity candidates and the page tags a prepared import task carries. Additive only. */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `entity_candidates` (`bookmarkId` TEXT NOT NULL, `position` INTEGER NOT NULL, `value` TEXT NOT NULL, `skeletonKey` TEXT NOT NULL, PRIMARY KEY(`bookmarkId`, `position`), FOREIGN KEY(`bookmarkId`) REFERENCES `bookmarks`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_candidates_bookmarkId` ON `entity_candidates` (`bookmarkId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_entity_candidates_skeletonKey` ON `entity_candidates` (`skeletonKey`)")
                db.execSQL("ALTER TABLE `import_tasks` ADD COLUMN `pageTags` TEXT NOT NULL DEFAULT '[]'")
            }
        }

        /** Adds the Discover tables (snapshot, weekly map, snapshot meta, suppressions, topic mutes). Additive only. */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `discover_snapshot` (`day` INTEGER NOT NULL, `shelf` INTEGER NOT NULL, `position` INTEGER NOT NULL, `bookmarkId` TEXT NOT NULL, `reasonCode` INTEGER, `reasonArg` TEXT, `topicKey` TEXT, PRIMARY KEY(`day`, `shelf`, `position`))")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_discover_snapshot_bookmarkId` ON `discover_snapshot` (`bookmarkId`)")
                db.execSQL("CREATE TABLE IF NOT EXISTS `discover_map` (`week` INTEGER NOT NULL, `position` INTEGER NOT NULL, `skeletonKey` TEXT NOT NULL, `value` TEXT NOT NULL, `weight` REAL NOT NULL, PRIMARY KEY(`week`, `position`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `discover_snapshot_meta` (`scope` INTEGER NOT NULL, `day` INTEGER NOT NULL, `dealCount` INTEGER NOT NULL, `privateVisible` INTEGER NOT NULL, `computedAt` INTEGER NOT NULL, PRIMARY KEY(`scope`, `day`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `rediscovery_suppressions` (`bookmarkId` TEXT NOT NULL, `until` INTEGER, `permanent` INTEGER NOT NULL, PRIMARY KEY(`bookmarkId`))")
                db.execSQL("CREATE TABLE IF NOT EXISTS `rediscovery_topic_mutes` (`axis` INTEGER NOT NULL, `key` TEXT NOT NULL, PRIMARY KEY(`axis`, `key`))")
            }
        }

        /**
         * Replaces the cumulative engagement counters with `engagement_events`.
         * Each counter becomes at most five events per type (surface MIGRATED) at the last interaction,
         * falling back to creation time; likes become one LIKE event. The counter columns are then dropped.
         */
        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS `engagement_events` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `bookmarkId` TEXT NOT NULL, `type` INTEGER NOT NULL, `surface` INTEGER NOT NULL, `at` INTEGER NOT NULL)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_events_bookmarkId` ON `engagement_events` (`bookmarkId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_engagement_events_at` ON `engagement_events` (`at`)")
                val counters = listOf("summaryPeekCount" to 1, "detailViewCount" to 2, "browserOpenCount" to 3)
                for (table in listOf("bookmarks", "trashed_bookmarks")) {
                    for ((column, type) in counters) {
                        db.execSQL(
                            "WITH RECURSIVE n(i) AS (SELECT 1 UNION ALL SELECT i + 1 FROM n WHERE i < $MIGRATED_EVENTS_PER_TYPE) " +
                                "INSERT INTO engagement_events (bookmarkId, type, surface, at) " +
                                "SELECT b.id, $type, $MIGRATED_SURFACE, COALESCE(b.lastInteractedAt, b.createdAt) FROM $table b JOIN n ON n.i <= b.$column"
                        )
                    }
                    db.execSQL(
                        "INSERT INTO engagement_events (bookmarkId, type, surface, at) " +
                            "SELECT id, $LIKE_TYPE, $MIGRATED_SURFACE, COALESCE(lastInteractedAt, createdAt) FROM $table WHERE isLiked = 1"
                    )
                    for ((column, _) in counters) db.execSQL("ALTER TABLE $table DROP COLUMN $column")
                }
            }
        }
        private const val MIGRATED_EVENTS_PER_TYPE = 5
        private const val MIGRATED_SURFACE = 4 // EngagementSurface.MIGRATED
        private const val LIKE_TYPE = 6 // EngagementType.LIKE


        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_bookmarks_isNsfw`")
                db.execSQL("ALTER TABLE `bookmarks` RENAME COLUMN `isNsfw` TO `isPrivate`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_bookmarks_isPrivate` ON `bookmarks` (`isPrivate`)")
                db.execSQL("ALTER TABLE `trashed_bookmarks` RENAME COLUMN `isNsfw` TO `isPrivate`")
                db.execSQL("ALTER TABLE `import_tasks` RENAME COLUMN `isNsfw` TO `isPrivate`")
                db.execSQL("ALTER TABLE `domain_policies` RENAME COLUMN `isNsfw` TO `isPrivate`")
            }
        }

        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS domain_policies (domain TEXT NOT NULL, isNsfw INTEGER NOT NULL, displayName TEXT NOT NULL, PRIMARY KEY(domain))")
            }
        }

        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE rss_image_cleanup_new (imageUrl TEXT NOT NULL, articleUrl TEXT NOT NULL, PRIMARY KEY(imageUrl, articleUrl))")
                db.execSQL("INSERT INTO rss_image_cleanup_new SELECT imageUrl, articleUrl FROM rss_image_cleanup")
                db.execSQL("DROP TABLE rss_image_cleanup")
                db.execSQL("ALTER TABLE rss_image_cleanup_new RENAME TO rss_image_cleanup")
            }
        }

        val MIGRATION_15_16 = collectionMigration15To16
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_bookmarks_isAiSkipped`")
                db.execSQL("ALTER TABLE `bookmarks` DROP COLUMN `isAiSkipped`")
                db.execSQL("ALTER TABLE `trashed_bookmarks` DROP COLUMN `isAiSkipped`")
            }
        }

        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""UPDATE import_tasks SET status = 'QUEUED', statusText = '', errorMessage = NULL
                    WHERE status IN ('READY', 'WAITING_AI', 'PROCESSING_AI')
                       OR (status = 'ERROR' AND statusText = 'Waiting for article acquisition'
                           AND articlePrepared = 0 AND acquisitionAttempts = 0 AND errorMessage IS NULL)""")
                db.execSQL("UPDATE import_tasks SET intendedMode = 'DIRECT' WHERE intendedMode <> 'DIRECT'")
                db.execSQL("UPDATE rss_feeds SET mode = 'DIRECT' WHERE mode <> 'DIRECT'")
            }
        }

        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN standardCategory TEXT")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN standardSubcategory TEXT")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN standardClassificationEvaluated INTEGER NOT NULL DEFAULT 0")
            }
        }
        val MIGRATION_13_14 = entityTagMigration13To14

        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val occurrenceColumns = db.query("PRAGMA table_info(bookmark_entities)").use { cursor ->
                    buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
                }
                if ("skeletonKey" !in occurrenceColumns) entityTagMigration13To14.migrate(db)
                for (table in listOf("bookmarks", "trashed_bookmarks")) {
                    val columns = db.query("PRAGMA table_info($table)").use { cursor ->
                        buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
                    }
                    for (column in listOf("isLiked", "browserOpenCount", "detailViewCount", "summaryPeekCount")) {
                        if (column !in columns) db.execSQL("ALTER TABLE $table ADD COLUMN $column INTEGER NOT NULL DEFAULT 0")
                    }
                    if ("lastInteractedAt" !in columns) db.execSQL("ALTER TABLE $table ADD COLUMN lastInteractedAt INTEGER")
                }
            }
        }
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TABLE IF NOT EXISTS rss_notification_runs (id TEXT NOT NULL PRIMARY KEY, workId TEXT NOT NULL, requestedAt INTEGER NOT NULL, showSummary INTEGER NOT NULL, completed INTEGER NOT NULL, published INTEGER NOT NULL, pendingAi INTEGER NOT NULL)")
                db.execSQL("CREATE TABLE IF NOT EXISTS rss_notification_items (runId TEXT NOT NULL, itemId TEXT NOT NULL, outcome TEXT NOT NULL, detail TEXT NOT NULL, PRIMARY KEY(runId, itemId))")
            }
        }
        /** Repairs an already-installed prerelease v7 once, before Room publishes any queries. */
        internal val DERIVED_DATA_CALLBACK = object : Callback() {
            override fun onOpen(db: SupportSQLiteDatabase) {
                val current = db.query("PRAGMA application_id").use { it.moveToFirst(); it.getInt(0) }
                if (current == BOOKMARK_DERIVED_FORMAT) return
                db.beginTransaction()
                try {
                    rebuildBookmarkDerivedData(db)
                    db.setTransactionSuccessful()
                } finally {
                    db.endTransaction()
                }
            }
        }

        /** Preserves v1 rows while allowing nullable tags and adding the AI-skipped flag. */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS `bookmarks_v2` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `description` TEXT NOT NULL, `category` TEXT, `subcategory` TEXT, `entities` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `note` TEXT NOT NULL, `isNsfw` INTEGER NOT NULL, `isAiSkipped` INTEGER NOT NULL, PRIMARY KEY(`id`))""")
                db.execSQL("INSERT INTO bookmarks_v2 (id,title,url,description,category,subcategory,entities,createdAt,updatedAt,note,isNsfw,isAiSkipped) SELECT id,title,url,description,category,subcategory,entities,createdAt,updatedAt,note,isNsfw,0 FROM bookmarks")
                db.execSQL("DROP TABLE bookmarks")
                db.execSQL("ALTER TABLE bookmarks_v2 RENAME TO bookmarks")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_bookmarks_url` ON `bookmarks` (`url`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_bookmarks_createdAt` ON `bookmarks` (`createdAt`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_bookmarks_category` ON `bookmarks` (`category`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_bookmarks_subcategory` ON `bookmarks` (`subcategory`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_bookmarks_isNsfw` ON `bookmarks` (`isNsfw`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_bookmarks_isAiSkipped` ON `bookmarks` (`isAiSkipped`)""")
                db.execSQL("""CREATE TABLE IF NOT EXISTS `trashed_bookmarks_v2` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `url` TEXT NOT NULL, `description` TEXT NOT NULL, `category` TEXT, `subcategory` TEXT, `entities` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `updatedAt` INTEGER NOT NULL, `note` TEXT NOT NULL, `isNsfw` INTEGER NOT NULL, `isAiSkipped` INTEGER NOT NULL, `trashedAt` INTEGER NOT NULL, PRIMARY KEY(`id`))""")
                db.execSQL("INSERT INTO trashed_bookmarks_v2 (id,title,url,description,category,subcategory,entities,createdAt,updatedAt,note,isNsfw,isAiSkipped,trashedAt) SELECT id,title,url,description,category,subcategory,entities,createdAt,updatedAt,note,isNsfw,0,trashedAt FROM trashed_bookmarks")
                db.execSQL("DROP TABLE trashed_bookmarks")
                db.execSQL("ALTER TABLE trashed_bookmarks_v2 RENAME TO trashed_bookmarks")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_trashed_bookmarks_trashedAt` ON `trashed_bookmarks` (`trashedAt`)""")
            }
        }

        /** Adds the import queue without replacing bookmarks or trash. */
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""CREATE TABLE IF NOT EXISTS `import_tasks` (`id` TEXT NOT NULL, `url` TEXT NOT NULL, `title` TEXT NOT NULL, `status` TEXT NOT NULL, `statusText` TEXT NOT NULL, `errorMessage` TEXT, `assignedTags` TEXT NOT NULL, `createdAt` INTEGER NOT NULL, `isNsfw` INTEGER NOT NULL, `siteName` TEXT NOT NULL, `description` TEXT NOT NULL, `bodySnippet` TEXT NOT NULL, PRIMARY KEY(`id`))""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_import_tasks_url` ON `import_tasks` (`url`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_import_tasks_status` ON `import_tasks` (`status`)""")
                db.execSQL("""CREATE INDEX IF NOT EXISTS `index_import_tasks_createdAt` ON `import_tasks` (`createdAt`)""")
            }
        }

        val MIGRATION_7_8 = rssMigration7To8
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `import_notifications` (" +
                        "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`type` TEXT NOT NULL, " +
                        "`domain` TEXT NOT NULL, " +
                        "`url` TEXT NOT NULL, " +
                        "`message` TEXT NOT NULL, " +
                        "`existingBookmarkId` TEXT, " +
                        "`isRead` INTEGER NOT NULL, " +
                        "`createdAt` INTEGER NOT NULL)"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_import_notifications_createdAt` ON `import_notifications` (`createdAt`)")
            }
        }
        /** Preserves both the notification v11 schema and the earlier RSS-only v11 build. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                MIGRATION_10_11.migrate(db)
                val columns = db.query("PRAGMA table_info(rss_feeds)").use { cursor ->
                    buildSet { while (cursor.moveToNext()) add(cursor.getString(1)) }
                }
                if ("iconUrl" !in columns) db.execSQL("ALTER TABLE rss_feeds ADD COLUMN iconUrl TEXT")
                if ("siteUrl" !in columns) db.execSQL("ALTER TABLE rss_feeds ADD COLUMN siteUrl TEXT")
            }
        }
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rss_feeds ADD COLUMN acquisitionId TEXT")
                db.execSQL("ALTER TABLE rss_feeds ADD COLUMN acquisitionMobileOverride INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE rss_feeds ADD COLUMN acquisitionXmlDone INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE rss_feeds ADD COLUMN acquisitionRequestedAt INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN articlePrepared INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN intendedMode TEXT NOT NULL DEFAULT 'AI'")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN rssItemKey TEXT")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN acquisitionAttempts INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE import_tasks ADD COLUMN acquisitionRetryAt INTEGER NOT NULL DEFAULT 0")
                // Every legacy RSS snippet came from XML, even when nonblank.
                db.execSQL("UPDATE import_tasks SET articlePrepared = 1 WHERE rssFeedId IS NULL AND bodySnippet <> ''")
                db.execSQL("UPDATE import_tasks SET acquisitionRetryAt = 9223372036854775807 WHERE rssFeedId IS NOT NULL AND status = 'ERROR'")
            }
        }
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE rss_feeds ADD COLUMN enabled INTEGER NOT NULL DEFAULT 1")
            }
        }

        val MIGRATION_6_7 = bookmarkMigration6To7

        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `import_tasks` ADD COLUMN `ogImageUrl` TEXT")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `og_images` (" +
                        "`domain` TEXT NOT NULL, `filename` TEXT NOT NULL, `imageBlob` BLOB NOT NULL, " +
                        "`mimeType` TEXT NOT NULL, `width` INTEGER NOT NULL, `height` INTEGER NOT NULL, " +
                        "`sizeBytes` INTEGER NOT NULL, `createdAt` INTEGER NOT NULL, " +
                        "PRIMARY KEY(`domain`, `filename`))"
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_og_images_domain` ON `og_images` (`domain`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_og_images_createdAt` ON `og_images` (`createdAt`)")
            }
        }

        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `bookmarks` ADD COLUMN `ogImageUrl` TEXT")
                db.execSQL("ALTER TABLE `trashed_bookmarks` ADD COLUMN `ogImageUrl` TEXT")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP TABLE IF EXISTS `og_images`")
            }
        }

        private const val DATABASE_NAME = "tidilo_database.db"

        @Volatile
        private var INSTANCE: AppDatabase? = null

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    DATABASE_NAME
                )
                    .addMigrations(MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8, MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13, MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18, MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25, MIGRATION_25_26, MIGRATION_26_27, MIGRATION_27_28, MIGRATION_28_29, MIGRATION_29_30, MIGRATION_30_31, MIGRATION_31_32, MIGRATION_32_33)
                    .addCallback(DERIVED_DATA_CALLBACK)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
