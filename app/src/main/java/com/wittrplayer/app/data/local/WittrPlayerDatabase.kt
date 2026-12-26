package com.wittrplayer.app.data.local

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.RoomDatabase.JournalMode
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import com.wittrplayer.app.data.backup.BackupStorage
import com.wittrplayer.app.data.backup.OpenHelperWithBackup
import com.wittrplayer.app.data.backup.UpdateBackup
import com.wittrplayer.app.data.local.converter.Converters
import com.wittrplayer.app.data.local.dao.CategoryDao
import com.wittrplayer.app.data.local.dao.EpisodeDao
import com.wittrplayer.app.data.local.dao.FeedDao
import com.wittrplayer.app.data.local.dao.ImportDao
import com.wittrplayer.app.data.local.dao.ManualPlaylistDao
import com.wittrplayer.app.data.local.dao.QueueSnapshotDao
import com.wittrplayer.app.data.local.dao.SmartPlaylistDao
import com.wittrplayer.app.data.local.entity.CategoryEntity
import com.wittrplayer.app.data.local.entity.EpisodeEntity
import com.wittrplayer.app.data.local.entity.FeedCategoryCrossRef
import com.wittrplayer.app.data.local.entity.FeedEntity
import com.wittrplayer.app.data.local.entity.FormerAddressEntity
import com.wittrplayer.app.data.local.entity.ImportItemEntity
import com.wittrplayer.app.data.local.entity.ManualPlaylistEpisodeCrossRef
import com.wittrplayer.app.data.local.entity.QueueSnapshotEntity
import com.wittrplayer.app.data.local.entity.QueueSnapshotItemEntity
import com.wittrplayer.app.data.local.entity.RemovedBookEntity
import com.wittrplayer.app.data.local.entity.SmartPlaylistEntity
import com.wittrplayer.app.di.settingsStore

@Database(
    entities = [
        FeedEntity::class,
        FeedCategoryCrossRef::class,
        EpisodeEntity::class,
        CategoryEntity::class,
        SmartPlaylistEntity::class,
        ManualPlaylistEpisodeCrossRef::class,
        QueueSnapshotEntity::class,
        QueueSnapshotItemEntity::class,
        ImportItemEntity::class,
        FormerAddressEntity::class,
        RemovedBookEntity::class
    ],
    version = WittrPlayerDatabase.VERSION,
    exportSchema = true
)
@TypeConverters(Converters::class)
abstract class WittrPlayerDatabase : RoomDatabase() {
    abstract fun feedDao(): FeedDao
    abstract fun episodeDao(): EpisodeDao
    abstract fun categoryDao(): CategoryDao
    abstract fun smartPlaylistDao(): SmartPlaylistDao
    abstract fun queueSnapshotDao(): QueueSnapshotDao  // All queue mutations go here
    abstract fun manualPlaylistDao(): ManualPlaylistDao
    abstract fun importDao(): ImportDao

    companion object {
        const val DATABASE_NAME = "wittrplayer.db"
        const val VERSION = 25

        /** The database of the app. Before it migrates, [UpdateBackup] makes a backup of the old one. */
        fun build(context: Context, name: String = DATABASE_NAME, storage: BackupStorage = BackupStorage(context)): WittrPlayerDatabase =
            Room.databaseBuilder(context, WittrPlayerDatabase::class.java, name)
                .addMigrations(*ALL_MIGRATIONS)
                .openHelperFactory { configuration ->
                    val backup = UpdateBackup(context, context.settingsStore, storage, context.getDatabasePath(name), VERSION)
                    OpenHelperWithBackup(FrameworkSQLiteOpenHelperFactory().create(configuration), backup::run)
                }
                // WAL mode: reads never block writes (a feed update writes while the UI reads)
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                // SQLite does NOT enforce foreign keys by default — this enables ON DELETE CASCADE
                // on EpisodeEntity (feedId → feeds) and QueueSnapshotItemEntity.
                .addCallback(object : Callback() {
                    override fun onOpen(db: SupportSQLiteDatabase) {
                        super.onOpen(db)
                        db.execSQL("PRAGMA foreign_keys = ON")
                    }
                })
                .build()

        // ── Migration 1 → 2: add mandatory compound indices (§13) ────────────────
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Compound indices for episodes (feed-scoped queries)
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_feedId_pubDate` ON `episodes` (`feedId`, `pubDate`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_feedId_playState` ON `episodes` (`feedId`, `playState`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_feedId_downloadState` ON `episodes` (`feedId`, `downloadState`)")
                // Compound index for ordered snapshot reads
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_queue_snapshot_items_snapshotId_position` ON `queue_snapshot_items` (`snapshotId`, `position`)")
                // Simple indices on feeds
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feeds_primaryCategoryId` ON `feeds` (`primaryCategoryId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feeds_downloadStrategy` ON `feeds` (`downloadStrategy`)")
            }
        }

        // ── Migration 2 → 3: standalone indices for global episode queries ─────────
        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(db: SupportSQLiteDatabase) {
                // Standalone indices — the compound feedId+X ones exist but global queries
                // (no feedId filter) need these to avoid full table scans.
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_downloadState` ON `episodes` (`downloadState`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_downloadedAt` ON `episodes` (`downloadedAt`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_isStarred` ON `episodes` (`isStarred`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_lastPlayed` ON `episodes` (`lastPlayed`)")
            }
        }

        // ── Migration 3 → 4: add categoryId FK (ON DELETE CASCADE) to junction table ──
        // SQLite cannot alter FK constraints — must drop-and-recreate the table.
        // CASCADE on categoryId only removes the cross-ref row; the feed itself is untouched.
        val MIGRATION_3_4 = object : Migration(3, 4) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `feed_category_cross_ref_new` (
                        `feedId` INTEGER NOT NULL,
                        `categoryId` INTEGER NOT NULL,
                        `isPrimary` INTEGER NOT NULL DEFAULT 1,
                        PRIMARY KEY(`feedId`, `categoryId`),
                        FOREIGN KEY(`feedId`) REFERENCES `feeds`(`id`) ON DELETE CASCADE,
                        FOREIGN KEY(`categoryId`) REFERENCES `categories`(`id`) ON DELETE CASCADE
                    )
                """.trimIndent())
                db.execSQL("INSERT OR IGNORE INTO `feed_category_cross_ref_new` SELECT * FROM `feed_category_cross_ref`")
                db.execSQL("DROP TABLE `feed_category_cross_ref`")
                db.execSQL("ALTER TABLE `feed_category_cross_ref_new` RENAME TO `feed_category_cross_ref`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feed_category_cross_ref_feedId` ON `feed_category_cross_ref` (`feedId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feed_category_cross_ref_categoryId` ON `feed_category_cross_ref` (`categoryId`)")
            }
        }

        // ── Migration 4 → 5: add virtual folder feed columns to feeds table ────────
        // isVirtualFeed and virtualFeedFolderPath exist in FeedEntity from day one, so
        // fresh installs already have both columns (Room created the full schema at v1).
        // Existing installs that went through v1→4 migrations also have them for the same
        // reason. Guard with PRAGMA table_info to avoid "duplicate column name" crashes.
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(db: SupportSQLiteDatabase) {
                val cursor = db.query("PRAGMA table_info(feeds)")
                val existingCols = mutableSetOf<String>()
                while (cursor.moveToNext()) {
                    existingCols.add(cursor.getString(cursor.getColumnIndexOrThrow("name")))
                }
                cursor.close()
                if (!existingCols.contains("isVirtualFeed")) {
                    db.execSQL("ALTER TABLE feeds ADD COLUMN isVirtualFeed INTEGER NOT NULL DEFAULT 0")
                }
                if (!existingCols.contains("virtualFeedFolderPath")) {
                    db.execSQL("ALTER TABLE feeds ADD COLUMN virtualFeedFolderPath TEXT")
                }
            }
        }

        // ── Migration 5 → 6: record which downloads the user started ─────────────
        // Earlier versions did not record who started a download. Only MANUAL feeds are certain, because
        // the app never downloads for them. Every other existing download counts as automatic, which is
        // how cleanup treated it before.
        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `isManualDownload` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    UPDATE `episodes` SET `isManualDownload` = 1
                    WHERE `downloadState` IN ('DOWNLOADED', 'DOWNLOADING')
                    AND `feedId` IN (SELECT `id` FROM `feeds` WHERE `downloadStrategy` = 'MANUAL')
                """.trimIndent())
            }
        }

        // ── Migration 6 → 7: remember when an already played episode is downloaded again ──
        // Existing rows get 0: a manual download that has been played follows the normal cleanup rules.
        val MIGRATION_6_7 = object : Migration(6, 7) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `replayPending` INTEGER NOT NULL DEFAULT 0")
            }
        }

        // ── Migration 7 → 8: only My Episodes is the default playlist ────────────
        // Earlier versions marked all five playlists they created as default, so four ordinary ones could not be
        // edited fully or deleted. The name is the best sign of the real one: the editor never let a default be renamed.
        val MIGRATION_7_8 = object : Migration(7, 8) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    UPDATE `smart_playlists` SET `isDefault` = 0
                    WHERE `isDefault` = 1 AND `id` != (
                        SELECT `id` FROM `smart_playlists` WHERE `isDefault` = 1
                        ORDER BY `name` = 'My Episodes' DESC, `rulesJson` LIKE '%IS_IN_MY_EPISODES%' DESC, `sortOrder`, `id`
                        LIMIT 1
                    )
                """.trimIndent())
            }
        }

        // ── Migration 8 → 9: give My Episodes its own order and automatic additions ──
        // Until now every download was added to My Episodes and nothing ever left it. Unplayed downloads stay, in the
        // order they were added. Finished episodes and those without a file go, as they would have under the new rules.
        val MIGRATION_8_9 = object : Migration(8, 9) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `autoAddToMyEpisodes` INTEGER NOT NULL DEFAULT 1")
                db.execSQL("ALTER TABLE `manual_playlist_episodes` ADD COLUMN `isAutoAdded` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("""
                    UPDATE `episodes` SET `isInMyEpisodes` = 0, `addedToMyEpisodes` = NULL
                    WHERE `isInMyEpisodes` = 1
                    AND (`downloadState` != 'DOWNLOADED' OR (`playState` = 'PLAYED' AND `replayPending` = 0))
                """.trimIndent())
                db.execSQL("DELETE FROM `manual_playlist_episodes`")
                db.query("SELECT `id` FROM `episodes` WHERE `isInMyEpisodes` = 1 ORDER BY `addedToMyEpisodes`, `id`").use { c ->
                    while (c.moveToNext()) db.execSQL(
                        "INSERT INTO `manual_playlist_episodes` (`playlistId`, `episodeId`, `position`, `isAutoAdded`) " +
                            "SELECT `id`, ?, ?, 1 FROM `smart_playlists` WHERE `isDefault` = 1",
                        arrayOf<Any>(c.getLong(0), c.position)
                    )
                }
            }
        }

        // ── Migration 9 → 10: the episode that follows another one, per feed ───────
        val MIGRATION_9_10 = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `newerEpisodeNext` INTEGER")
            }
        }

        /** Version 10→11: why a download failed. Downloads that failed before have no reason. */
        val MIGRATION_10_11 = object : Migration(10, 11) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `downloadError` TEXT")
            }
        }

        /** Version 11→12: five tables that no version of the app ever wrote to. */
        val MIGRATION_11_12 = object : Migration(11, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("download_queue", "sync_state", "episode_history", "change_history", "scheduled_tasks")) {
                    db.execSQL("DROP TABLE IF EXISTS `$table`")
                }
            }
        }

        /** Version 12→13: the web page of an episode, for sharing. The next refresh of a feed fills it in. */
        val MIGRATION_12_13 = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `link` TEXT")
            }
        }

        /** Version 13→14: every feed address and every GUID within a feed only once. Merges what is there twice. */
        val MIGRATION_13_14 = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `urlKey` TEXT NOT NULL DEFAULT ''")
                DuplicateMerger(db).mergeAll()
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_feeds_urlKey` ON `feeds` (`urlKey`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feeds_url` ON `feeds` (`url`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_episodes_feedId_guid` ON `episodes` (`feedId`, `guid`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_feedId_url` ON `episodes` (`feedId`, `url`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_downloadId` ON `episodes` (`downloadId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_episodes_isInMyEpisodes` ON `episodes` (`isInMyEpisodes`)")
            }
        }

        /** Version 14→15: why an episode could not be played. */
        val MIGRATION_14_15 = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `playbackError` TEXT")
            }
        }

        /**
         * Version 15→16: feeds can follow the global setting for these too, where null means that. The old defaults did the
         * same as the global defaults, so they become null. The age limit of a feed was never used. SQLite cannot make a
         * column optional, so the table is built again. Foreign keys are off during a migration, so no episode goes with it.
         */
        val MIGRATION_15_16 = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE `feeds_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `url` TEXT NOT NULL, `urlKey` TEXT NOT NULL
                    DEFAULT '', `title` TEXT NOT NULL, `description` TEXT NOT NULL, `imageUrl` TEXT, `author` TEXT NOT NULL, `website`
                    TEXT NOT NULL, `language` TEXT NOT NULL, `primaryCategoryId` INTEGER, `secondaryCategoryId` INTEGER, `isVirtualFeed`
                    INTEGER NOT NULL, `virtualFeedFolderPath` TEXT, `sortOrder` INTEGER NOT NULL, `priority` INTEGER NOT NULL,
                    `authUsername` TEXT, `hasAuthPassword` INTEGER NOT NULL, `autoUpdate` INTEGER, `updateIntervalMinutes` INTEGER,
                    `updateSchedule` TEXT, `downloadStrategy` TEXT NOT NULL, `downloadCount` INTEGER, `maxEpisodesToKeep` INTEGER,
                    `downloadOnlyOnWifi` INTEGER, `allowCleanupForManual` INTEGER NOT NULL, `autoAddToMyEpisodes` INTEGER,
                    `autoDeletePlayed` INTEGER, `newerEpisodeNext` INTEGER, `playbackSpeed` REAL, `skipIntroSeconds` INTEGER,
                    `skipOutroSeconds` INTEGER, `playbackVolumeBoost` INTEGER NOT NULL, `episodeSortOrder` TEXT, `displayType` INTEGER NOT
                    NULL, `showDescription` INTEGER NOT NULL, `useCustomImage` INTEGER NOT NULL, `customImagePath` TEXT, `lastUpdated`
                    INTEGER NOT NULL, `lastUpdateFailed` INTEGER NOT NULL, `lastUpdateError` TEXT, `useGoogleProxy` INTEGER NOT NULL,
                    `maxTrackAgeDays` INTEGER, `fingerprintType` INTEGER NOT NULL, `audioSettingsSpeedIndex` INTEGER NOT NULL, `createdAt`
                    INTEGER NOT NULL, `isHidden` INTEGER NOT NULL, `gpodderSubscribed` INTEGER NOT NULL)
                """.trimIndent())
                db.execSQL("""
                    INSERT INTO `feeds_new` (`id`, `url`, `urlKey`, `title`, `description`, `imageUrl`, `author`, `website`, `language`, `primaryCategoryId`,
                    `secondaryCategoryId`, `isVirtualFeed`, `virtualFeedFolderPath`, `sortOrder`, `priority`, `authUsername`,
                    `hasAuthPassword`, `autoUpdate`, `updateIntervalMinutes`, `updateSchedule`, `downloadStrategy`, `downloadCount`,
                    `maxEpisodesToKeep`, `downloadOnlyOnWifi`, `allowCleanupForManual`, `autoAddToMyEpisodes`, `newerEpisodeNext`,
                    `playbackSpeed`, `skipIntroSeconds`, `skipOutroSeconds`, `playbackVolumeBoost`, `episodeSortOrder`, `displayType`,
                    `showDescription`, `useCustomImage`, `customImagePath`, `lastUpdated`, `lastUpdateFailed`, `lastUpdateError`,
                    `useGoogleProxy`, `maxTrackAgeDays`, `fingerprintType`, `audioSettingsSpeedIndex`, `createdAt`, `isHidden`,
                    `gpodderSubscribed`)
                    SELECT `id`, `url`, `urlKey`, `title`, `description`, `imageUrl`, `author`, `website`, `language`, `primaryCategoryId`,
                    `secondaryCategoryId`, `isVirtualFeed`, `virtualFeedFolderPath`, `sortOrder`, `priority`, `authUsername`,
                    `hasAuthPassword`, `autoUpdate`, `updateIntervalMinutes`, `updateSchedule`, `downloadStrategy`, `downloadCount`,
                    `maxEpisodesToKeep`, `downloadOnlyOnWifi`, `allowCleanupForManual`, NULLIF(`autoAddToMyEpisodes`, 1),
                    `newerEpisodeNext`, `playbackSpeed`, NULLIF(`skipIntroSeconds`, 0), NULLIF(`skipOutroSeconds`, 0),
                    `playbackVolumeBoost`, `episodeSortOrder`, `displayType`, `showDescription`, `useCustomImage`, `customImagePath`,
                    `lastUpdated`, `lastUpdateFailed`, `lastUpdateError`, `useGoogleProxy`, NULL, `fingerprintType`,
                    `audioSettingsSpeedIndex`, `createdAt`, `isHidden`, `gpodderSubscribed`
                    FROM `feeds`
                """.trimIndent())
                db.execSQL("DROP TABLE `feeds`")
                db.execSQL("ALTER TABLE `feeds_new` RENAME TO `feeds`")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feeds_primaryCategoryId` ON `feeds` (`primaryCategoryId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feeds_downloadStrategy` ON `feeds` (`downloadStrategy`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_feeds_url` ON `feeds` (`url`)")
                db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS `index_feeds_urlKey` ON `feeds` (`urlKey`)")
            }
        }

        /** Version 16→17: what is wrong with a podcast itself, the podcasts of the last import, and the links in show notes. */
        val MIGRATION_16_17 = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `problem` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `failingSince` INTEGER")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `problemCheckedAt` INTEGER")
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `descriptionLinks` TEXT")
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `import_items` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL,
                    `feedId` INTEGER NOT NULL, `outcome` TEXT NOT NULL, `hasMoved` INTEGER NOT NULL)
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_import_items_feedId` ON `import_items` (`feedId`)")
            }
        }

        /** Categories and podcasts keep the place they have now, and new ones go after them. */
        val MIGRATION_17_18 = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) = ListOrder.numberAsShown(db)
        }

        /** The addresses that podcasts have moved away from. Empty at first: moves from before are found out again. */
        val MIGRATION_18_19 = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("""
                    CREATE TABLE IF NOT EXISTS `former_addresses` (`urlKey` TEXT NOT NULL, `feedId` INTEGER NOT NULL, PRIMARY KEY(`urlKey`),
                    FOREIGN KEY(`feedId`) REFERENCES `feeds`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )
                """.trimIndent())
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_former_addresses_feedId` ON `former_addresses` (`feedId`)")
            }
        }

        /** Books in subfolders, and the order of the files in a folder. */
        val MIGRATION_19_20 = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `folderRoot` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `includesSubfolders` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `filePath` TEXT")
                db.execSQL("CREATE TABLE IF NOT EXISTS `removed_books` (`folder` TEXT NOT NULL, `root` TEXT NOT NULL, PRIMARY KEY(`folder`))")
                FolderFileNames.fillIn(db)
            }
        }

        /** Folders with books in them. Nothing is in one yet, and nothing about the books that are there changes. */
        val MIGRATION_20_21 = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `inFolder` INTEGER")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `pathInFolder` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `lastPlayedAt` INTEGER")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `lastPlayedEpisodeId` INTEGER")
            }
        }

        /** Downloads by the app itself instead of Android's DownloadManager. The IDs of that one stay for SystemDownloads. */
        val MIGRATION_21_22 = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `downloadMobileAllowed` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `downloadAttempts` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `downloadRetryAt` INTEGER")
            }
        }

        val MIGRATION_22_23 = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `episodes` ADD COLUMN `downloadRetries` INTEGER NOT NULL DEFAULT 0")
            }
        }

        /** Empty: the first update after this fetches every feed in full, as before. */
        val MIGRATION_23_24 = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `etag` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `lastModified` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `lastFullFetchAt` INTEGER")
            }
        }

        /**
         * The filter of a podcast's list and the publisher's link for support, all empty. The marks of the stored versions are
         * cleared, so the next update fetches every feed in full and finds the links.
         */
        val MIGRATION_24_25 = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `episodeFilter` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `fundingUrl` TEXT")
                db.execSQL("ALTER TABLE `feeds` ADD COLUMN `fundingText` TEXT")
                db.execSQL("UPDATE `feeds` SET `etag` = NULL, `lastModified` = NULL")
            }
        }

        val ALL_MIGRATIONS: Array<Migration> = arrayOf(
            MIGRATION_1_2, MIGRATION_2_3, MIGRATION_3_4, MIGRATION_4_5, MIGRATION_5_6, MIGRATION_6_7, MIGRATION_7_8,
            MIGRATION_8_9, MIGRATION_9_10, MIGRATION_10_11, MIGRATION_11_12, MIGRATION_12_13,
            MIGRATION_13_14, MIGRATION_14_15, MIGRATION_15_16, MIGRATION_16_17, MIGRATION_17_18,
            MIGRATION_18_19, MIGRATION_19_20, MIGRATION_20_21, MIGRATION_21_22, MIGRATION_22_23, MIGRATION_23_24, MIGRATION_24_25
        )
    }
}
