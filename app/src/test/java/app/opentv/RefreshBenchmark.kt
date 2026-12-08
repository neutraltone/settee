/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.content.Context
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.AppDispatchers
import app.opentv.core.ErrorWording
import app.opentv.data.db.EpgChannelAliasDao
import app.opentv.data.db.OpenTvDatabase
import app.opentv.data.db.ProgrammeDao
import app.opentv.data.model.EpgChannelAlias
import app.opentv.data.model.Movie
import app.opentv.data.model.Programme
import app.opentv.data.model.Series
import app.opentv.data.remote.XtreamApi
import app.opentv.data.repo.CatalogRepository
import app.opentv.data.repo.EpgRepository
import app.opentv.data.repo.save
import app.opentv.data.repo.staged
import com.google.common.truth.Truth.assertThat
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.random.Random
import kotlinx.coroutines.runBlocking
import okio.buffer
import okio.sink
import okio.source
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Times a Catalogue Refresh's slow parts for a big provider (#748), so a fix can say how much it
 * helped before anyone picks up a Fire TV Stick. Each path prints its two timings as `BENCHMARK`
 * lines, which `tools/check/check.py benchmark` reads back; Gradle leaves this class out unless
 * `-Psettee.benchmark` is set, so CI never runs it.
 *
 * The data is generated from a seed in the shape `tools/perf/big_provider.py` serves at its default
 * size: numbers sometimes sent as strings, rich fields on some titles only. It's written to files
 * before the clock starts, so generating it is never timed, and served from them as a panel would.
 *
 * Host SQLite and HotSpot, not a Stick's: the numbers are for comparing a change with what came
 * before it, run on the same machine, never for how long the Stick takes (docs/PERFORMANCE.md).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class RefreshBenchmark {

    @get:Rule
    val files = TemporaryFolder()

    private val context: Context = ApplicationProvider.getApplicationContext()

    // On a file with WAL, as the app's database is: in memory, writes cost nothing like what they do.
    private val db = run {
        context.deleteDatabase(DATABASE)
        Room.databaseBuilder(context, OpenTvDatabase::class.java, DATABASE)
            .setJournalMode(RoomDatabase.JournalMode.WRITE_AHEAD_LOGGING)
            .build()
    }
    private val catalogue = TestCatalog(context, db, AppDispatchers()) { NOW }
    private val panel = catalogue.panel

    @After
    fun close() = catalogue.close()

    @Test
    fun `films and shows, first and unchanged refresh`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        serve("get_vod_streams", GeneratedList(FILMS, ::film))
        serve("get_series", GeneratedList(SHOWS, ::show))
        val api = XtreamApi(panel.http, files.newFolder("downloads"))
        val staging = files.newFolder("staging")

        // How long the saves held SQLite's writer, which other writes queue behind (#750).
        var held = 0L
        suspend fun <R> holding(save: suspend () -> R): R {
            val started = System.nanoTime()
            return save().also { held += System.nanoTime() - started }
        }

        suspend fun refresh(now: Long) {
            held = 0
            val films = api.movies(PANEL_SOURCE).use { it.staged(staging, Movie.serializer()) }
                .use { holding { db.movies().save(PANEL_SOURCE.id, it, now = now) } }
            val shows = api.series(PANEL_SOURCE).use { it.staged(staging, Series.serializer()) }
                .use { holding { db.series().save(PANEL_SOURCE.id, it, now = now) } }
            assertThat(films.count).isEqualTo(FILMS)
            assertThat(shows.count).isEqualTo(SHOWS)
        }

        report("films and shows, first refresh") { refresh(NOW) }
        reportMillis("films and shows, first, writer held", held / 1_000_000)
        report("films and shows, unchanged refresh") { refresh(NOW + HOUR) }
        reportMillis("films and shows, unchanged, writer held", held / 1_000_000)
    }

    @Test
    fun `channels, first and unchanged refresh`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        panel.replies[""] = """{"user_info": {"auth": 1, "status": "Active"}, "server_info": {"timezone": "UTC"}}"""
        panel.replies["get_live_categories"] = categories(LIVE_CATEGORIES, CHANNEL_KINDS)
        serve("get_live_streams", GeneratedList(CHANNELS, ::channel))

        suspend fun refresh(now: Long) {
            val result = catalogue.catalog.fetchLive(PANEL_SOURCE, now)
            assertThat((result as CatalogRepository.SyncResult.Success).channelCount).isEqualTo(CHANNELS)
        }

        report("channels, first refresh") { refresh(NOW) }
        report("channels, unchanged refresh") { refresh(NOW + HOUR) }
    }

    @Test
    fun `guide, parse only and parse and write`() = runBlocking {
        db.sources().insert(PANEL_SOURCE)
        serve("xmltv.php", guide())

        report("guide, parse only") { guideSavingNothing().writeGuides(NOW, force = true) }
        assertThat(db.programmes().channelIdsWithProgrammes()).isEmpty()
        report("guide, parse and write") { catalogue.guide.writeGuides(NOW, force = true) }
        assertThat(db.programmes().channelIdsWithProgrammes()).hasSize(GUIDE_CHANNELS)
    }

    /** Answers [action] from a file [text] is written to now, so making it isn't timed. */
    private fun serve(action: String, text: GeneratedText) {
        val file = files.newFile(action)
        file.sink().buffer().use { it.writeAll(text) }
        panel.streamed[action] = { file.source() }
    }

    /** The catalogue's guide as it reads and parses, but with a save that does nothing. */
    private fun guideSavingNothing(): EpgRepository {
        val programmes = object : ProgrammeDao by db.programmes() {
            override suspend fun insertOrReplace(programmes: List<Programme>) = Unit
        }
        val aliases = object : EpgChannelAliasDao by db.epgAliases() {
            override suspend fun upsertAll(aliases: List<EpgChannelAlias>) = Unit
        }
        return EpgRepository(
            programmeDao = programmes,
            refreshDao = db.guideRefresh(),
            feedDao = db.epgFeeds(),
            aliasDao = aliases,
            channelDao = db.channels(),
            sourceDao = db.sources(),
            api = XtreamApi(panel.http),
            http = panel.http,
            wording = ErrorWording(context, onTelevision = false),
            selfEnabledGuide = EpgRepository.SelfEnabledGuide.InMemory(),
        )
    }

    private suspend fun report(label: String, block: suspend () -> Unit) {
        val started = System.nanoTime()
        block()
        reportMillis(label, (System.nanoTime() - started) / 1_000_000)
    }

    private fun reportMillis(label: String, millis: Long) =
        println("BENCHMARK  ${label.padEnd(LABEL_WIDTH)} ${millis.toString().padStart(MILLIS_WIDTH)} ms")

    // ---- The made-up provider, after tools/perf/big_provider.py ----

    private fun film(index: Int): String {
        val rng = random("film", index)
        val streamId = 200_000 + index
        val year = rng.nextInt(1950, 2027)
        val rating = rng.nextInt(30, 96) / 10.0
        return buildString {
            append("""{"num":${number(rng, index + 1)},"name":"${title(rng)} ($year)","stream_type":"movie",""")
            append(""""stream_id":${number(rng, streamId)},"stream_icon":"${poster(rng, "$streamId")}",""")
            append(
                """"rating":${rating(rng, rating)},"rating_5based":${rating / 2},"added":"${ADDED + index * 60L}",""",
            )
            append(""""category_id":"${rng.nextInt(FILM_CATEGORIES) + 1}",""")
            append(""""container_extension":"${if (rng.nextInt(3) == 1) "mkv" else "mp4"}",""")
            append(""""custom_sid":null,"direct_source":""""")
            // Rich fields are on the list on some panels and not others.
            if (rng.nextInt(10) < 7) {
                append(""","plot":"${plot(rng)}","cast":"${cast(rng)}","director":"${person(rng)}",""")
                append(""""genre":"${genres(rng)}","releaseDate":"${releaseDate(rng, year)}",""")
                append(""""duration_secs":${number(rng, rng.nextInt(80, 171) * 60)}""")
            }
            if (rng.nextInt(10) < 6) append(""","year":${number(rng, year)}""")
            if (rng.nextBoolean()) append(""","tmdb":${number(rng, 900_000 + index)}""")
            if (rng.nextInt(10) <
                3
            ) {
                append(""","backdrop_path":["https://images.example.com/backdrops/$streamId.jpg"]""")
            }
            append("}")
        }
    }

    private fun show(index: Int): String {
        val rng = random("show", index)
        val seriesId = 300_000 + index
        val year = rng.nextInt(1970, 2027)
        val rating = rng.nextInt(30, 96) / 10.0
        val backdrop = "\"https://images.example.com/backdrops/s$seriesId.jpg\""
        return buildString {
            append("""{"num":${number(rng, index + 1)},"name":"${title(rng)}","series_id":${number(rng, seriesId)},""")
            append(""""cover":"${poster(rng, "s$seriesId")}","plot":"${plot(rng)}","genre":"${genres(rng)}",""")
            append(""""releaseDate":"${releaseDate(rng, year)}","last_modified":"${ADDED + index * 60L}",""")
            append(""""rating":${rating(rng, rating)},"rating_5based":${number(rng, rating / 2)},""")
            append(""""backdrop_path":${listOf("[$backdrop]", backdrop, "[]")[rng.nextInt(3)]},""")
            append(""""episode_run_time":${number(rng, listOf(25, 45, 60)[rng.nextInt(3)])},""")
            append(""""category_id":"${rng.nextInt(SHOW_CATEGORIES) + 1}"""")
            if (rng.nextInt(10) < 7) append(""","cast":"${cast(rng)}","director":"${person(rng)}"""")
            if (rng.nextBoolean()) append(""","tmdb":${number(rng, 800_000 + index)}""")
            append("}")
        }
    }

    private fun channel(index: Int): String {
        val rng = random("channel", index)
        val streamId = 100_000 + index
        val icon = if (rng.nextBoolean()) "" else "https://images.example.com/logos/$streamId.png"
        val epgId = if (hasGuide(index)) "\"${guideId(index)}\"" else listOf("null", "\"\"")[rng.nextInt(2)]
        return buildString {
            append("""{"num":${number(rng, index + 1)},"name":"${channelName(index)}","stream_type":"live",""")
            append(""""stream_id":${number(rng, streamId)},"stream_icon":"$icon","added":"${1_700_000_000 + index}",""")
            append(""""category_id":"${rng.nextInt(LIVE_CATEGORIES) + 1}","custom_sid":"","direct_source":"",""")
            append(""""epg_channel_id":$epgId""")
            if (rng.nextInt(10) < 7) {
                val archive = rng.nextInt(5) == 0
                append(""","tv_archive":${number(rng, if (archive) 1 else 0)},""")
                append(""""tv_archive_duration":${number(rng, if (archive) listOf(3, 7)[rng.nextInt(2)] else 0)}""")
            }
            append("}")
        }
    }

    /** [GUIDE_DAYS] days of XMLTV from [NOW] for the [GUIDE_CHANNELS] channels [hasGuide] picks. */
    private fun guide() = GeneratedText(
        sequence {
            val guided = (0 until CHANNELS).filter(::hasGuide)
            yield("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<tv generator-info-name=\"RefreshBenchmark\">\n")
            for (index in guided) {
                yield(
                    "<channel id=\"${guideId(index)}\"><display-name>${channelName(index)}</display-name></channel>\n",
                )
            }
            for (index in guided) yield(programmes(index))
            yield("</tv>\n")
        },
    )

    private fun programmes(index: Int): String {
        val rng = random("guide", index)
        val end = NOW + GUIDE_DAYS * DAY
        var at = NOW
        return buildString {
            while (at < end) {
                val stop = minOf(end, at + SLOT_MINUTES[rng.nextInt(SLOT_MINUTES.size)] * MINUTE)
                append("""<programme start="${xmltvTime(at)}" stop="${xmltvTime(stop)}" channel="${guideId(index)}">""")
                append("<title>${title(rng)}</title>")
                if (rng.nextInt(10) < 8) append("<desc>${plot(rng)}</desc>")
                if (rng.nextInt(10) < 6) append("<category>${GENRES[rng.nextInt(GENRES.size)]}</category>")
                if (rng.nextInt(10) < 3) {
                    append("""<episode-num system="xmltv_ns">${rng.nextInt(10)}.${rng.nextInt(20)}.</episode-num>""")
                }
                if (rng.nextInt(5) == 0) append("""<icon src="https://images.example.com/guide/$index-$at.jpg"/>""")
                append("</programme>\n")
                at = stop
            }
        }
    }

    /** Exactly [GUIDE_CHANNELS] of the channels, spread evenly through the list. */
    private fun hasGuide(index: Int) = index * GUIDE_CHANNELS / CHANNELS != (index + 1) * GUIDE_CHANNELS / CHANNELS

    private fun guideId(index: Int) = "made-up-${index + 1}.example"

    private fun channelName(index: Int): String {
        val rng = random("channel-name", index)
        return "${ADJECTIVES.pick(rng)} ${CHANNEL_KINDS.pick(rng)} ${index + 1}"
    }

    private fun categories(count: Int, names: List<String>) = (0 until count).joinToString(",", "[", "]") { index ->
        """{"category_id":"${index + 1}","category_name":"${names.pick(
            random("category", index),
        )} ${index + 1}","parent_id":0}"""
    }

    private companion object {
        // The made-up provider's default size, docs/PERFORMANCE.md's big provider.
        const val FILMS = 40_000
        const val SHOWS = 10_000
        const val CHANNELS = 16_830
        const val GUIDE_CHANNELS = 3_034
        const val GUIDE_DAYS = 7

        const val LIVE_CATEGORIES = 250
        const val FILM_CATEGORIES = 80
        const val SHOW_CATEGORIES = 50

        // Not BigCatalogueTest's seed, as #748 suggested: that one seeds the database straight with
        // 30,000 films alike bar their number, one plot and cast for all, where this needs the
        // provider's list the made-up provider's default 40,000 films make, varied as its are, and an
        // unchanged refresh needs what's stored to come from that same list. big_provider.py's default.
        const val SEED = 1
        const val DATABASE = "refresh-benchmark.db"
        const val LABEL_WIDTH = 40
        const val MILLIS_WIDTH = 7

        /** 2026-01-05, midnight UTC: when the guide starts, so nothing in it is pruned as past. */
        const val NOW = 1_767_571_200_000L
        const val MINUTE = 60_000L
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
        const val ADDED = 1_600_000_000L
        val SLOT_MINUTES = listOf(15, 30, 30, 60, 60, 60, 90, 120)

        val XMLTV_TIME: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMddHHmmss").withZone(ZoneOffset.UTC)

        val ADJECTIVES = listOf(
            "Amber", "Bright", "Copper", "Distant", "Electric", "Frozen", "Golden", "Hidden", "Iron", "Jade",
            "Kind", "Lonely", "Midnight", "Northern", "Open", "Painted", "Quiet", "Restless", "Silver", "Tidal",
        )
        val NOUNS = listOf(
            "Harbour", "Orchard", "Lantern", "Meadow", "Signal", "Kettle", "Compass", "Garden", "Engine", "River",
            "Station", "Window", "Lighthouse", "Market", "Bridge", "Forest", "Valley", "Island", "Circus", "Library",
        )
        val FIRST_NAMES = listOf("Ada", "Bram", "Cleo", "Dev", "Esme", "Finn", "Greta", "Hugo", "Iris", "Jonah")
        val SURNAMES = listOf("Ashdown", "Brackley", "Corran", "Dunmore", "Elsworth", "Fennick", "Garrow", "Holloway")
        val GENRES = listOf("Drama", "Comedy", "Thriller", "Documentary", "Animation", "Romance", "Crime")
        val CHANNEL_KINDS = listOf("News", "Sport", "Movies", "Kids", "Music", "Nature", "Cooking", "History")
        val PLOT_WORDS = listOf(
            "a", "the", "finds", "loses", "returns", "to", "secret", "old", "friend", "town", "summer", "letter",
            "promise", "storm", "journey", "family", "rival", "map", "song", "winter", "door", "message", "home",
        )

        /** Each item from its own stream, so one item never depends on generating those before it. */
        fun random(kind: String, index: Int) = Random("$SEED:$kind:$index".hashCode())

        fun <T> List<T>.pick(rng: Random) = this[rng.nextInt(size)]

        /** A number as some panels send it, and as a string as others do. */
        fun number(rng: Random, value: Any) = if (rng.nextBoolean()) "$value" else "\"$value\""

        fun rating(rng: Random, value: Double) = listOf("$value", "\"$value\"", "\"\"")[rng.nextInt(3)]

        fun title(rng: Random) = "The ${ADJECTIVES.pick(rng)} ${NOUNS.pick(rng)}"

        fun person(rng: Random) = "${FIRST_NAMES.pick(rng)} ${SURNAMES.pick(rng)}"

        fun cast(rng: Random) = List(rng.nextInt(2, 6)) { person(rng) }.joinToString(", ")

        fun genres(rng: Random) = GENRES.shuffled(rng).take(rng.nextInt(1, 4)).joinToString(", ")

        fun plot(rng: Random) =
            List(rng.nextInt(12, 41)) { PLOT_WORDS.pick(rng) }.joinToString(" ").replaceFirstChar { it.uppercase() } +
                "."

        fun poster(rng: Random, id: String) =
            if (rng.nextInt(10) < 9) "https://images.example.com/posters/$id.jpg" else ""

        fun releaseDate(rng: Random, year: Int) = "%d-%02d-%02d".format(year, rng.nextInt(1, 13), rng.nextInt(1, 29))

        fun xmltvTime(millis: Long) = "${XMLTV_TIME.format(Instant.ofEpochMilli(millis))} +0000"
    }
}
