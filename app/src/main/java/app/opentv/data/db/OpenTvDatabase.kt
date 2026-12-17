/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.db

import android.content.Context
import android.util.Log
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.TypeConverter
import androidx.room.TypeConverters
import androidx.room.migration.Migration
import androidx.room.useReaderConnection
import androidx.sqlite.db.SupportSQLiteDatabase
import app.opentv.data.model.Category
import app.opentv.data.model.Channel
import app.opentv.data.model.ChannelEdits
import app.opentv.data.model.ChannelHiddenChange
import app.opentv.data.model.EpgChannelAlias
import app.opentv.data.model.EpgFeed
import app.opentv.data.model.Episode
import app.opentv.data.model.EpisodeTimings
import app.opentv.data.model.Favourite
import app.opentv.data.model.LivePlayback
import app.opentv.data.model.LiveStreamFormat
import app.opentv.data.model.Movie
import app.opentv.data.model.MovieCredit
import app.opentv.data.model.PlaybackPosition
import app.opentv.data.model.Profile
import app.opentv.data.model.ProfileSetting
import app.opentv.data.model.Programme
import app.opentv.data.model.RecentSearch
import app.opentv.data.model.Recording
import app.opentv.data.model.RecordingStatus
import app.opentv.data.model.Reminder
import app.opentv.data.model.Series
import app.opentv.data.model.SeriesCredit
import app.opentv.data.model.SeriesDismissal
import app.opentv.data.model.SeriesRule
import app.opentv.data.model.Source
import app.opentv.data.model.SourceKind
import app.opentv.data.model.StreamKind
import app.opentv.data.model.TimingsSource
import app.opentv.data.parser.SearchForm

class Converters {
    @TypeConverter fun sourceKindToString(value: SourceKind): String = value.name

    @TypeConverter fun stringToSourceKind(value: String): SourceKind =
        runCatching { SourceKind.valueOf(value) }.getOrDefault(SourceKind.M3U)

    @TypeConverter fun liveStreamFormatToString(value: LiveStreamFormat): String = value.name

    @TypeConverter fun stringToLiveStreamFormat(value: String): LiveStreamFormat =
        runCatching { LiveStreamFormat.valueOf(value) }.getOrDefault(LiveStreamFormat.HLS)

    @TypeConverter fun streamKindToString(value: StreamKind): String = value.name

    @TypeConverter fun stringToStreamKind(value: String): StreamKind =
        runCatching { StreamKind.valueOf(value) }.getOrDefault(StreamKind.LIVE)

    @TypeConverter fun recordingStatusToString(value: RecordingStatus): String = value.name

    @TypeConverter fun stringToRecordingStatus(value: String): RecordingStatus =
        runCatching { RecordingStatus.valueOf(value) }.getOrDefault(RecordingStatus.FAILED)

    @TypeConverter fun timingsSourceToString(value: TimingsSource?): String? = value?.name

    @TypeConverter fun stringToTimingsSource(value: String?): TimingsSource? =
        value?.let { runCatching { TimingsSource.valueOf(it) }.getOrNull() }
}

/** The schema's version, which anything kept outside the database can check its row ids against. */
const val DATABASE_VERSION = 26

@Database(
    entities = [
        Source::class,
        Category::class,
        Channel::class,
        ChannelHiddenChange::class,
        ChannelEdits::class,
        EpgFeed::class,
        EpgChannelAlias::class,
        Programme::class,
        Movie::class,
        MovieCredit::class,
        Series::class,
        SeriesCredit::class,
        Episode::class,
        PlaybackPosition::class,
        SeriesDismissal::class,
        Favourite::class,
        LivePlayback::class,
        RecentSearch::class,
        Profile::class,
        ProfileSetting::class,
        Recording::class,
        SeriesRule::class,
        Reminder::class,
        EpisodeTimings::class,
    ],
    version = DATABASE_VERSION,
    exportSchema = true,
)
@TypeConverters(Converters::class)
abstract class OpenTvDatabase : RoomDatabase() {
    abstract fun sources(): SourceDao
    abstract fun categories(): CategoryDao
    abstract fun channels(): ChannelDao
    abstract fun epgFeeds(): EpgFeedDao
    abstract fun epgAliases(): EpgChannelAliasDao
    abstract fun programmes(): ProgrammeDao
    abstract fun guideRefresh(): GuideRefreshDao
    abstract fun movies(): MovieDao
    abstract fun series(): SeriesDao
    abstract fun episodes(): EpisodeDao
    abstract fun positions(): PlaybackPositionDao
    abstract fun retiredTitles(): RetiredTitlesDao
    abstract fun seriesDismissals(): SeriesDismissalDao
    abstract fun favourites(): FavouriteDao
    abstract fun livePlayback(): LivePlaybackDao
    abstract fun recentSearches(): RecentSearchDao
    abstract fun profiles(): ProfileDao
    abstract fun profileSettings(): ProfileSettingDao
    abstract fun recordings(): RecordingDao
    abstract fun seriesRules(): SeriesRuleDao
    abstract fun reminders(): ReminderDao
    abstract fun episodeTimings(): EpisodeTimingsDao

    /**
     * Keeps Room observing every table until it's cancelled, calling [observing] once the triggers are
     * in (#844). Room installs a table's triggers in a write transaction the first time anything
     * observes it, so a screen's first read could wait a minute behind the guide's prune. Tables come
     * from the database, so one added later is covered; those Room doesn't know, such as a migration's
     * leftover, are skipped, since naming one would stop it observing any. Room's flow rather than
     * `addObserver`, which blocks until the triggers are in and in a one-thread test never returns.
     */
    suspend fun observeEveryTable(observing: () -> Unit) {
        val tables = useReaderConnection { connection ->
            connection.usePrepared(EVERY_TABLE) { statement ->
                buildList { while (statement.step()) add(statement.getText(0)) }
            }
        }.filter(::isRoomTable)
        // Room installs the triggers before its first emission.
        invalidationTracker.createFlow(*tables.toTypedArray(), emitInitialState = true).collect { observing() }
    }

    /** Room checks a flow's tables as it's made, before it touches the database. */
    private fun isRoomTable(name: String): Boolean = try {
        invalidationTracker.createFlow(name)
        true
    } catch (unknown: IllegalArgumentException) {
        Log.w(TAG, "Not observing $name, a table Room doesn't know", unknown)
        false
    }

    companion object {
        const val FILE_NAME = "opentv.db"

        /**
         * 9 → 10: adds the credits a person's page looks people up in, a film's writers and studios,
         * and marks every film as not yet looked up, so the background pass asks each once for the cast
         * version 9 threw away, and TMDB for the rest.
         * Nothing is dropped, so it's worth not wiping providers for. The credits start empty, since
         * filing them needs Kotlin to fold the names. Marking the films not looked up is also what
         * credits them again: the lookup files a film's credits when it finds its cast. Other titles
         * already saved get theirs when a refresh changes them, or when their provider is added again.
         */
        private val CREDITS = object : Migration(9, 10) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `movie_credits` (`movieId` INTEGER NOT NULL, " +
                        "`role` TEXT NOT NULL, `nameKey` TEXT NOT NULL, " +
                        "PRIMARY KEY(`movieId`, `role`, `nameKey`), FOREIGN KEY(`movieId`) " +
                        "REFERENCES `movies`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_movie_credits_nameKey` ON `movie_credits` (`nameKey`)")
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series_credits` (`seriesId` INTEGER NOT NULL, " +
                        "`nameKey` TEXT NOT NULL, PRIMARY KEY(`seriesId`, `nameKey`), FOREIGN KEY(`seriesId`) " +
                        "REFERENCES `series`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_credits_nameKey` ON `series_credits` (`nameKey`)")
                db.execSQL("ALTER TABLE `movies` ADD COLUMN `detailsLookedUp` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `movies` ADD COLUMN `tmdbLookedUp` INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE `movies` ADD COLUMN `writer` TEXT")
                db.execSQL("ALTER TABLE `movies` ADD COLUMN `studio` TEXT")
                // A provider's director field is its whole directing crew; only the first is the
                // director (see `providerDirector`). Commas only: no panel has been seen using | or ;.
                db.execSQL(
                    "UPDATE `movies` SET `director` = TRIM(SUBSTR(`director`, 1, INSTR(`director`, ',') - 1)) " +
                        "WHERE INSTR(`director`, ',') > 1",
                )
            }
        }

        /**
         * 10 → 12: when TMDB last answered about each film and series, so the background pass asks
         * again six months on. Not 11: that's upstream OpenTV's last version, which a device that ran a
         * build from before the restart still holds, and it must stay a stranger with no migration
         * from it, so [build] wipes it rather than Room opening it as Settee's own.
         *
         * Films TMDB has already answered about (`tmdbLookedUp`) are dated now, the best guess there
         * is, so they come round in six months rather than all being asked again at once. The date
         * then says everything `tmdbLookedUp` did, so that column goes, and with it series'
         * `latestAirDate`, which nothing has filled since Home lost its Recently Released row.
         *
         * Dropping a column means rebuilding the table: `DROP COLUMN` needs SQLite 3.35 (Android 14),
         * and Settee runs on Android 7. Every row keeps its id, which watch progress is keyed by. The
         * credits are copied aside first, as dropping the old table may delete them with it.
         */
        private val TMDB_ANSWERED_AT = object : Migration(10, 12) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE TEMP TABLE `kept_movie_credits` AS SELECT * FROM `movie_credits`")
                db.execSQL("CREATE TEMP TABLE `kept_series_credits` AS SELECT * FROM `series_credits`")
                rebuildMovies(db)
                rebuildSeries(db)
                db.execSQL("INSERT OR IGNORE INTO `movie_credits` SELECT * FROM `kept_movie_credits`")
                db.execSQL("INSERT OR IGNORE INTO `series_credits` SELECT * FROM `kept_series_credits`")
                db.execSQL("DROP TABLE `kept_movie_credits`")
                db.execSQL("DROP TABLE `kept_series_credits`")
            }

            private fun rebuildMovies(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `movies_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sourceId` INTEGER NOT NULL, `streamId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`categoryId` TEXT, `posterUrl` TEXT, `rating` REAL, `year` INTEGER, `plot` TEXT, " +
                        "`durationSeconds` INTEGER, `containerExtension` TEXT, `streamUrl` TEXT NOT NULL, " +
                        "`addedMillis` INTEGER NOT NULL, `backdropUrl` TEXT, `cast` TEXT, `genre` TEXT, " +
                        "`tmdbId` TEXT, `director` TEXT, `writer` TEXT, `studio` TEXT, `releaseDate` INTEGER, " +
                        "`detailsLookedUp` INTEGER NOT NULL DEFAULT 0, `tmdbAnsweredAt` INTEGER)",
                )
                val kept = "`id`, `sourceId`, `streamId`, `name`, `categoryId`, `posterUrl`, `rating`, `year`, " +
                    "`plot`, `durationSeconds`, `containerExtension`, `streamUrl`, `addedMillis`, `backdropUrl`, " +
                    "`cast`, `genre`, `tmdbId`, `director`, `writer`, `studio`, `releaseDate`, `detailsLookedUp`"
                db.execSQL(
                    "INSERT INTO `movies_new` ($kept, `tmdbAnsweredAt`) SELECT $kept, " +
                        "CASE WHEN `tmdbLookedUp` = 1 THEN CAST(strftime('%s', 'now') AS INTEGER) * 1000 END " +
                        "FROM `movies`",
                )
                db.execSQL("DROP TABLE `movies`")
                db.execSQL("ALTER TABLE `movies_new` RENAME TO `movies`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_movies_sourceId_streamId` " +
                        "ON `movies` (`sourceId`, `streamId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_movies_sourceId_categoryId` " +
                        "ON `movies` (`sourceId`, `categoryId`)",
                )
            }

            private fun rebuildSeries(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `series_new` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                        "`sourceId` INTEGER NOT NULL, `seriesId` TEXT NOT NULL, `name` TEXT NOT NULL, " +
                        "`categoryId` TEXT, `posterUrl` TEXT, `rating` REAL, `year` INTEGER, `plot` TEXT, " +
                        "`addedMillis` INTEGER NOT NULL, `backdropUrl` TEXT, `cast` TEXT, `genre` TEXT, " +
                        "`tmdbId` TEXT, `tmdbAnsweredAt` INTEGER)",
                )
                val kept = "`id`, `sourceId`, `seriesId`, `name`, `categoryId`, `posterUrl`, `rating`, `year`, " +
                    "`plot`, `addedMillis`, `backdropUrl`, `cast`, `genre`, `tmdbId`"
                db.execSQL("INSERT INTO `series_new` ($kept) SELECT $kept FROM `series`")
                db.execSQL("DROP TABLE `series`")
                db.execSQL("ALTER TABLE `series_new` RENAME TO `series`")
                db.execSQL(
                    "CREATE UNIQUE INDEX IF NOT EXISTS `index_series_sourceId_seriesId` " +
                        "ON `series` (`sourceId`, `seriesId`)",
                )
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_series_sourceId_categoryId` " +
                        "ON `series` (`sourceId`, `categoryId`)",
                )
            }
        }

        /**
         * 12 → 13: indexes when the provider added each film and series, so Home's Recently Added
         * walks the index to its limit instead of sorting the library, which it did on every write
         * the background title lookups made. Only indices change, so nothing is worth wiping for.
         */
        private val ADDED_INDEX = object : Migration(12, 13) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_movies_addedMillis` ON `movies` (`addedMillis`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_addedMillis` ON `series` (`addedMillis`)")
            }
        }

        /**
         * 13 → 14: what's on now is looked up in an index on (end, start), which takes over from the
         * one on the end alone. Only indexes change, so nothing is lost.
         */
        private val ON_NOW_INDEX = object : Migration(13, 14) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("DROP INDEX IF EXISTS `index_programmes_endUtcMillis`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_programmes_endUtcMillis_startUtcMillis` " +
                        "ON `programmes` (`endUtcMillis`, `startUtcMillis`)",
                )
            }
        }

        /**
         * 14 → 15: series links and reminders record their channel by its source's name and stream id,
         * and a channel a refresh deletes leaves what the viewer set on it in `channel_edits`, so all
         * three find the channel again when the provider lists it again (#333). Existing links and
         * reminders take both from the channel row they point at; one whose channel has already gone
         * is left blank, as nothing can say what it was.
         */
        private val CHANNEL_IDENTITY = object : Migration(14, 15) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `channel_edits` " +
                        "(`source` TEXT NOT NULL, `streamId` TEXT NOT NULL, `sortIndex` INTEGER NOT NULL, " +
                        " `customName` TEXT, `epgOverrideId` TEXT, `matchedEpgId` TEXT, " +
                        "PRIMARY KEY(`source`, `streamId`))",
                )
                for (table in listOf("series_rules", "reminders")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `source` TEXT NOT NULL DEFAULT ''")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `streamId` TEXT NOT NULL DEFAULT ''")
                    db.execSQL(
                        "UPDATE `$table` SET " +
                            "`source` = COALESCE((SELECT s.name FROM channels c " +
                            "JOIN sources s ON s.id = c.sourceId WHERE c.id = `$table`.channelId), ''), " +
                            "`streamId` = COALESCE((SELECT c.streamId FROM channels c " +
                            "WHERE c.id = `$table`.channelId), '')",
                    )
                }
            }
        }

        /**
         * Films and series get the stamp of the refresh that last listed them (#351). 0 for what's
         * stored: the next complete list stamps every title it has, so only the ones it doesn't are
         * deleted, which they would have been all along.
         */
        private val TITLES_LAST_SEEN = object : Migration(15, 16) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("movies", "series")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `lastSeenMillis` INTEGER NOT NULL DEFAULT 0")
                }
            }
        }

        /**
         * 16 → 17: films TMDB answered about while the background pass threw its poster away (#349)
         * are asked again, so the ones the provider sent without a poster get TMDB's. Only those with
         * no poster: one that has a poster keeps it whatever TMDB says. The provider's answer
         * (`detailsLookedUp`) stands. Only data changes.
         *
         * Dated the epoch rather than cleared: that's long enough ago to be due again, while a null
         * would say TMDB never answered, and a list refresh would then put the provider's guessed
         * director back over TMDB's (`keepingLookUpsOf`), for good if the viewer has no key now.
         */
        private val POSTER_REASK = object : Migration(16, 17) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "UPDATE `movies` SET `tmdbAnsweredAt` = 0 " +
                        "WHERE `posterUrl` IS NULL AND `tmdbAnsweredAt` IS NOT NULL",
                )
            }
        }

        /**
         * 17 → 18: films and series keep the TMDB ids TMDB recommends for them (#206), for More like
         * this. Null for what's stored, so suggestions go by genre until TMDB is next asked.
         */
        private val TMDB_RECOMMENDATIONS = object : Migration(17, 18) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("movies", "series")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `tmdbRecommendations` TEXT")
                }
            }
        }

        /**
         * 18 → 19: the time zone each Xtream panel says it runs in, which catch-up writes its start
         * time in (#346). Null for what's stored, so catch-up goes by the device's zone, as it did,
         * until the provider's next refresh signs in.
         */
        private val SERVER_TIME_ZONE = object : Migration(18, 19) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `sources` ADD COLUMN `serverTimeZone` TEXT")
            }
        }

        /**
         * 19 → 20: where episodes' intros, recaps and credits fall, looked up from TheIntroDB and IntroDB
         * so the Next Episode card comes up as the credits start (#517). A cache that starts empty.
         */
        private val EPISODE_TIMINGS = object : Migration(19, 20) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL(
                    "CREATE TABLE IF NOT EXISTS `episode_timings` (`show` TEXT NOT NULL, `season` INTEGER NOT NULL, " +
                        "`episode` INTEGER NOT NULL, `introStartMillis` INTEGER, `introEndMillis` INTEGER, " +
                        "`recapStartMillis` INTEGER, `recapEndMillis` INTEGER, `creditsStartMillis` INTEGER, " +
                        "`creditsEndMillis` INTEGER, `sceneAfterCredits` INTEGER NOT NULL, " +
                        "`noIntro` INTEGER NOT NULL, `noRecap` INTEGER NOT NULL, `noCredits` INTEGER NOT NULL, " +
                        "`source` TEXT, `fetchedAtMillis` INTEGER NOT NULL, PRIMARY KEY(`show`, `season`, `episode`))",
                )
            }
        }

        /** 20 → 21: why each provider's latest Catalogue Refresh failed, for Settings and Home to show (#464). */
        private val REFRESH_FAILURE = object : Migration(20, 21) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `sources` ADD COLUMN `lastRefreshFailure` TEXT")
            }
        }

        /**
         * 21 → 22: each channel's name key, its group key with the region dropped, stored and indexed,
         * so a Channel's rows in every region are found without reading every channel (#582).
         */
        private val CHANNEL_NAME_KEY = object : Migration(21, 22) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `channels` ADD COLUMN `nameKey` TEXT NOT NULL DEFAULT ''")
                // As ChannelNameNormalizer.nameKeyOf: everything after the first colon, or all of it.
                db.execSQL(
                    "UPDATE `channels` SET `nameKey` = CASE WHEN instr(`groupKey`, ':') > 0 " +
                        "THEN substr(`groupKey`, instr(`groupKey`, ':') + 1) ELSE `groupKey` END",
                )
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_channels_nameKey` ON `channels` (`nameKey`)")
            }
        }

        /**
         * 22 → 23: each channel's, film's and show's name in the form Search matches, folded by
         * [SearchForm], so accents, case and curly quotes stop deciding what's found (#501). Filled
         * here for every row, so nothing on the device is searched unfolded until the next refresh.
         */
        private val SEARCH_FORMS = object : Migration(22, 23) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("ALTER TABLE `channels` ADD COLUMN `searchName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `channels` ADD COLUMN `searchCustomName` TEXT")
                db.execSQL("ALTER TABLE `movies` ADD COLUMN `searchName` TEXT NOT NULL DEFAULT ''")
                db.execSQL("ALTER TABLE `series` ADD COLUMN `searchName` TEXT NOT NULL DEFAULT ''")
                db.fillInPages("SELECT id, name, displayName, customName FROM channels") { row ->
                    "UPDATE channels SET searchName = ?, searchCustomName = ? WHERE id = ?" to arrayOf(
                        SearchForm.ofChannel(row.getString(1), row.getString(2)),
                        if (row.isNull(3)) null else SearchForm.of(row.getString(3)),
                        row.getLong(0),
                    )
                }
                for (table in listOf("movies", "series")) {
                    db.fillInPages("SELECT id, name FROM $table") { row ->
                        "UPDATE $table SET searchName = ? WHERE id = ?" to
                            arrayOf(SearchForm.of(row.getString(1)), row.getLong(0))
                    }
                }
            }
        }

        /**
         * 23 → 24: films and series keep their Title Logos' paths and which one the Hero draws (#659). Those
         * TMDB matched are dated the epoch, so the pass asks again and fetches their logos, as [POSTER_REASK]
         * did: a match is a title with recommendations, empty or not, which a title TMDB didn't match never
         * has. Everything they hold stays.
         */
        private val TITLE_LOGOS = object : Migration(23, 24) {
            override fun migrate(db: SupportSQLiteDatabase) {
                for (table in listOf("movies", "series")) {
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `titleLogos` TEXT")
                    db.execSQL("ALTER TABLE `$table` ADD COLUMN `titleLogo` TEXT")
                    db.execSQL(
                        "UPDATE `$table` SET `tmdbAnsweredAt` = 0 WHERE `tmdbRecommendations` IS NOT NULL",
                    )
                }
            }
        }

        /**
         * 24 → 25: films and shows are looked up by TMDB id through an index, rather than by reading the
         * whole table (#815). Only indexes change, so nothing is lost.
         */
        private val TMDB_ID_INDEX = object : Migration(24, 25) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_movies_tmdbId` ON `movies` (`tmdbId`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_series_tmdbId` ON `series` (`tmdbId`)")
            }
        }

        /**
         * 25 → 26: sources are found by name, and channels by category, through indexes, so Favourites, Live
         * Preview and the Live tab's categories stop reading the whole catalogue (#819). The channel and
         * guide indexes no query reads go, so every catalogue and guide write stops paying for them. Only
         * indexes change, so nothing is lost.
         */
        private val CATALOGUE_INDEXES = object : Migration(25, 26) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_sources_name` ON `sources` (`name`)")
                db.execSQL("DROP INDEX IF EXISTS `index_channels_sourceId_categoryId`")
                db.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_channels_categoryId_sourceId` " +
                        "ON `channels` (`categoryId`, `sourceId`)",
                )
                db.execSQL("DROP INDEX IF EXISTS `index_channels_groupKey`")
                db.execSQL("DROP INDEX IF EXISTS `index_epg_channels_normalizedKey`")
            }
        }

        /**
         * Every migration, in order. Shared with the migration test so neither list can lag. None
         * before 9: those schemas are wiped instead (see [WIPED_SCHEMAS]).
         */
        internal val MIGRATIONS: Array<Migration> =
            arrayOf(
                CREDITS,
                TMDB_ANSWERED_AT,
                ADDED_INDEX,
                ON_NOW_INDEX,
                CHANNEL_IDENTITY,
                TITLES_LAST_SEEN,
                POSTER_REASK,
                TMDB_RECOMMENDATIONS,
                SERVER_TIME_ZONE,
                EPISODE_TIMINGS,
                REFRESH_FAILURE,
                CHANNEL_NAME_KEY,
                SEARCH_FORMS,
                TITLE_LOGOS,
                TMDB_ID_INDEX,
                CATALOGUE_INDEXES,
            )

        /** Room's tables: SQLite's own, Android's and Room's bookkeeping aren't any of its entities'. */
        private const val TAG = "OpenTvDatabase"

        private const val EVERY_TABLE = "SELECT name FROM sqlite_master WHERE type = 'table' " +
            "AND name NOT LIKE 'sqlite_%' AND name NOT IN ('android_metadata', 'room_master_table')"

        /** The schemas opened empty rather than migrated; see [build]. */
        private val WIPED_SCHEMAS = intArrayOf(1, 2, 3, 4, 5, 6, 7, 8, 11)

        /**
         * [onWiped] runs when a stranger's database is rebuilt empty (see [WIPED_SCHEMAS]). Settings that
         * hold a row id (active profile, last channel) would otherwise outlive their rows and
         * later match whatever reuses that id. [statements] records the statement each thread starts, for
         * a slow Back's thread samples (#820).
         */
        fun build(context: Context, onWiped: () -> Unit = {}, statements: StatementRecorder? = null): OpenTvDatabase =
            Room.databaseBuilder(context, OpenTvDatabase::class.java, FILE_NAME)
                .apply { statements?.let { openHelperFactory(it.factory()) } }
                // WAL keeps guide writes from blocking guide reads, so a background EPG
                // refresh cannot make the UI stutter on a slow TV box.
                .setJournalMode(JournalMode.WRITE_AHEAD_LOGGING)
                .addMigrations(*MIGRATIONS)
                /*
                 * Only strangers are wiped (#334): 1 to 8, which v0.2.0 to v0.4.0 shipped before
                 * migrations were kept, and upstream OpenTV's 11, which a device that ran a build from
                 * before the schema restarted still holds. Writing migrations from those isn't worth
                 * it for the developer's own devices, and without this they'd stop the app on every
                 * launch. From 9 on, a missing migration throws: the blanket fallback would turn it
                 * into a silent loss of Favourites, and so would a newer database after a downgrade.
                 */
                .fallbackToDestructiveMigrationFrom(true, *WIPED_SCHEMAS)
                .addCallback(
                    object : Callback() {
                        override fun onDestructiveMigration(db: SupportSQLiteDatabase) = onWiped()
                    },
                )
                .build()
    }
}

/**
 * Runs [update] for each row [select] reads, a page of [MIGRATION_PAGE] by id at a time: read whole, a
 * big catalogue's names would overflow the cursor window a Fire TV Stick has. [select] reads `id`
 * first and has no WHERE or ORDER BY; [update] gives the statement and its arguments for one row.
 */
private fun SupportSQLiteDatabase.fillInPages(
    select: String,
    update: (android.database.Cursor) -> Pair<String, Array<Any?>>,
) {
    var after = Long.MIN_VALUE
    while (true) {
        val writes = query("$select WHERE id > ? ORDER BY id LIMIT $MIGRATION_PAGE", arrayOf<Any?>(after)).use { row ->
            buildList { while (row.moveToNext()) add(row.getLong(0) to update(row)) }
        }
        if (writes.isEmpty()) return
        for ((_, write) in writes) execSQL(write.first, write.second)
        after = writes.last().first
    }
}

private const val MIGRATION_PAGE = 500
