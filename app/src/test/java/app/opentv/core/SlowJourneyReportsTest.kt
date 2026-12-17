/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import android.app.ActivityManager
import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.JourneyTimer.Journey
import com.google.common.truth.Truth.assertThat
import io.sentry.Sentry
import io.sentry.exception.ExceptionMechanismException
import io.sentry.hints.AbnormalExit
import io.sentry.protocol.Mechanism
import io.sentry.util.HintUtils
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.After
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * Slow Journeys (#634, ADR 0010): a journey whose own time, less its network wait, passes its threshold
 * reaches Sentry once, with its times, the screen, free memory and the Source's kind, and nothing else
 * ever does. Timed on a fake clock, caught by a fake outbox as [CrashReportsTest] catches crashes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SlowJourneyReportsTest {

    private val app: Application = ApplicationProvider.getApplicationContext()
    private val settings = AppSettings.separate(app, "slow-journey-reports-test")
    private val sent = mutableListOf<String>()
    private var clock = 1_000_000L
    private val reports = CrashReports(
        settings,
        CrashReports.Destination(
            "https://k@sentry.example.org/1",
            CrashReports.Outbox { envelope -> synchronized(sent) { sent += envelope } },
        ),
        release = "1.4.0",
        environment = "test",
        CrashReports.Freezes(elapsed = { clock }),
    ).also { it.start(app) }
    private val timer = JourneyTimer(now = { clock }, slow = reportingTo(reports))

    private fun sentEvents() = synchronized(sent) { sent.toList() }

    private fun freeMemory(bytes: Long) {
        shadowOf(app.getSystemService(ActivityManager::class.java))
            .setMemoryInfo(ActivityManager.MemoryInfo().apply { availMem = bytes })
    }

    /** [journey] taking [millis] of Settee's own time, of which [network] waiting on a call. */
    private fun run(journey: Journey, millis: Long, network: Long = 0, source: ReportedSource? = null) {
        timer.start(journey)
        if (network > 0) {
            val call = timer.network.create(CALL)
            call.callStart(CALL)
            clock += network
            call.callEnd(CALL)
        }
        clock += millis
        timer.end(journey, source)
    }

    @After
    fun tearDown() {
        reports.setOn(false)
        reports.close()
    }

    @Test
    fun `a journey whose own part passes its threshold is reported with its times, screen, memory and source`() {
        reports.setOn(true)
        reports.screenOpened("main")
        freeMemory(123_000_000)

        // 6 s threshold: 7.34 s of Settee's own, plus 2.06 s waiting on the network.
        run(Journey.COLD_START, millis = 7_340, network = 2_060, source = ReportedSource.XTREAM)

        val event = sentEvents().single()
        assertThat(event).contains("SLOW_JOURNEY: cold-start")
        assertThat(event).contains("\"journey\":\"cold-start\"")
        assertThat(event).contains("\"own-ms\":\"7300\"")
        assertThat(event).contains("\"network-ms\":\"2100\"")
        assertThat(event).contains("\"source-kind\":\"xtream\"")
        assertThat(event).contains("\"screen\":\"main\"")
        assertThat(event).contains("\"free_memory\":123000000")
    }

    @Test
    fun `a slow catalogue refresh says how big it was, rounded`() {
        reports.setOn(true)

        timer.start(Journey.CATALOGUE_REFRESH)
        clock += 120_000
        // The owner's Stick after 1.12.1 (#848): 17,374 channels, a guide of 7.5 minutes.
        timer.end(Journey.CATALOGUE_REFRESH, refreshSize = RefreshSize(17_374, 512_345, 734L * 1024 * 1024, 448_000))

        val event = sentEvents().single()
        assertThat(event).contains("\"channels\":\"17000\"")
        assertThat(event).contains("\"guide-entries\":\"510000\"")
        assertThat(event).contains("\"downloaded-mb\":\"730\"")
        assertThat(event).contains("\"guide-s\":\"450\"")
    }

    @Test
    fun `a journey within its threshold sends nothing`() {
        reports.setOn(true)

        run(Journey.OPEN_MOVIES, millis = 1_900)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `movies and shows are reported past three times the stick's median for opening them`() {
        reports.setOn(true)

        // Stick medians from selecting the tab to its first row (#716): Movies 0.65 s, Shows 0.58 s.
        run(Journey.OPEN_MOVIES, millis = 2_100)
        run(Journey.OPEN_SHOWS, millis = 1_900)

        val (movies, shows) = sentEvents()
        assertThat(movies).contains("SLOW_JOURNEY: open-movies")
        assertThat(shows).contains("SLOW_JOURNEY: open-shows")
    }

    @Test
    fun `a journey slow only because it waited on the network sends nothing`() {
        reports.setOn(true)

        run(Journey.CATALOGUE_REFRESH, millis = 2_000, network = 300_000)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `a big provider's refresh as slow as the stick's slowest measured sends nothing`() {
        reports.setOn(true)

        // The made-up big provider's slowest of 3 refreshes on the stick (#716): 37.5 s own, the guide's parse
        // counted in its 513 s of waiting.
        run(Journey.CATALOGUE_REFRESH, millis = 37_500, network = 513_000)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `a refresh past three times the stick's median is reported`() {
        reports.setOn(true)

        // 3x the made-up big provider's median of 36.5 s (#716), which a refresh sharing the stick with
        // playback can pass: #661's two such took 234 s and 255 s against a median of 92 s.
        run(Journey.CATALOGUE_REFRESH, millis = 111_000, network = 400_000)

        assertThat(sentEvents().single()).contains("SLOW_JOURNEY: catalogue-refresh")
    }

    @Test
    fun `the HTTP client marks its calls as network wait`() {
        reports.setOn(true)
        // A Provider taking 9 s to answer, on a client marked as the app's is.
        val http = OkHttpClient.Builder()
            .eventListenerFactory(timer.network)
            .addInterceptor { chain ->
                clock += 9_000
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("{}".toResponseBody()).build()
            }
            .build()

        timer.start(Journey.PLAYBACK_START)
        http.newCall(Request.Builder().url("https://example.com/live/u/p/1.ts").build()).execute().use {
            it.body.string()
        }
        clock += 1_000
        timer.end(Journey.PLAYBACK_START)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `a stream playing throughout doesn't hide a slow journey`() {
        reports.setOn(true)
        // The Live Preview's stream, open before Movies is picked and still open after.
        val stream = timer.streaming.create(CALL).apply { callStart(CALL) }

        run(Journey.OPEN_MOVIES, millis = 9_000)
        stream.callEnd(CALL)

        assertThat(sentEvents().single()).contains("\"journey\":\"open-movies\"")
    }

    @Test
    fun `a call that started before the journey isn't its wait`() {
        reports.setOn(true)
        // A guide download already going when Shows is picked, and still going once its row is drawn.
        val download = timer.network.create(CALL).apply { callStart(CALL) }

        run(Journey.OPEN_SHOWS, millis = 9_000)
        download.callEnd(CALL)

        assertThat(sentEvents().single()).contains("\"own-ms\":\"9000\"")
    }

    @Test
    fun `the stream a start of playback waits for is its network wait`() {
        reports.setOn(true)

        timer.start(Journey.PLAYBACK_START)
        val stream = timer.streaming.create(CALL).apply { callStart(CALL) }
        clock += 9_000
        stream.callEnd(CALL)
        clock += 1_000
        timer.end(Journey.PLAYBACK_START)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `a second slow run of the same journey in one process sends nothing more`() {
        reports.setOn(true)

        run(Journey.OPEN_SHOWS, millis = 9_000)
        run(Journey.OPEN_SHOWS, millis = 12_000)
        run(Journey.PLAYBACK_START, millis = 5_000)

        assertThat(sentEvents()).hasSize(2)
        assertThat(sentEvents().count { it.contains("\"journey\":\"open-shows\"") }).isEqualTo(1)
    }

    @Test
    fun `a slow return from a player says whether its page was new, what was busy and how long Settee had run`() {
        reports.setOn(true)

        // 3 s threshold, provisional: 3.6 s of Settee's own back to a page pushed on leaving, 2 min 34 s
        // after the process started, with the guide and the film-details pass running.
        timer.start(Journey.BACK_FROM_PLAYER)
        clock += 3_600
        timer.end(
            Journey.BACK_FROM_PLAYER,
            backFromPlayer = BackFromPlayer.Tags(
                BackFromPlayer.Page.NEW,
                listOf(BackFromPlayer.Busy.DETAILS, BackFromPlayer.Busy.GUIDE),
                BackFromPlayer.SinceStart.of(millis = 154_000),
            ),
        )

        val event = sentEvents().single()
        assertThat(event).contains("SLOW_JOURNEY: back-from-player")
        assertThat(event).contains("\"page\":\"new\"")
        assertThat(event).contains("\"busy\":\"guide,details\"")
        assertThat(event).contains("\"since-start-s\":\"150\"")
    }

    @Test
    fun `a slow return carries each thread sample's summary and the kept threads' trimmed stacks`() {
        reports.setOn(true)
        val writerWait = arrayOf(
            StackTraceElement("java.util.concurrent.locks.LockSupport", "park", null, 1),
            StackTraceElement("android.database.sqlite.SQLiteConnectionPool", "waitForConnection", null, 2),
            StackTraceElement("android.database.sqlite.SQLiteSession", "beginTransaction", null, 3),
            StackTraceElement("app.opentv.data.repo.EpgRepository", "writeBatch", null, 4),
            StackTraceElement("kotlinx.coroutines.DispatchedTask", "run", null, 5),
            StackTraceElement("java.lang.Thread", "run", null, 6),
        )
        val idle = arrayOf(StackTraceElement("android.os.MessageQueue", "nativePollOnce", null, 1))
        val stacks = listOf(
            ThreadSamples.Stack("arch_disk_io_0", Thread.State.WAITING, writerWait),
            ThreadSamples.Stack("arch_disk_io_1", Thread.State.WAITING, writerWait),
            ThreadSamples.Stack("main", Thread.State.RUNNABLE, idle),
        )

        timer.start(Journey.BACK_FROM_PLAYER)
        clock += 12_000
        timer.end(
            Journey.BACK_FROM_PLAYER,
            backFromPlayer = BackFromPlayer.Tags(
                BackFromPlayer.Page.NEW,
                listOf(BackFromPlayer.Busy.GUIDE),
                BackFromPlayer.SinceStart.of(millis = 60_000),
            ),
            samples = listOf(ThreadSamples.sample(3, stacks), ThreadSamples.sample(10, stacks.drop(1))),
        )

        val event = sentEvents().single()
        assertThat(event).contains("\"db-3s\":\"writer:2\"")
        assertThat(event).contains("\"db-10s\":\"writer:1\"")
        assertThat(event).contains("\"name\":\"db-3s arch_disk_io_0 writer\"")
        assertThat(event).contains("\"name\":\"db-10s main idle\"")
        assertThat(event).contains("\"state\":\"WAITING\"")
        assertThat(event).contains("\"module\":\"app.opentv.data.repo.EpgRepository\"")
        assertThat(event).contains("\"function\":\"waitForConnection\"")
        assertThat(event).contains("\"module\":\"kotlinx.coroutines.DispatchedTask\"")
        assertThat(event).doesNotContain("LockSupport")
        assertThat(event).doesNotContain("java.lang.Thread")
    }

    @Test
    fun `a slow return names the statement each pool thread running SQL had started, and no other's`() {
        reports.setOn(true)
        val inSql = arrayOf(
            StackTraceElement("android.database.sqlite.SQLiteConnection", "nativeExecuteForCursorWindow", null, 1),
            StackTraceElement("app.opentv.data.db.ChannelDao_Impl", "hiddenChange", null, 2),
        )
        val idle = arrayOf(StackTraceElement("java.util.concurrent.ThreadPoolExecutor", "getTask", null, 1))
        val stacks = listOf(
            ThreadSamples.Stack("arch_disk_io_0", Thread.State.RUNNABLE, inSql),
            ThreadSamples.Stack("arch_disk_io_1", Thread.State.WAITING, idle),
        )
        val statements = mapOf(
            "arch_disk_io_0" to "SELECT * FROM channel_hidden_changes WHERE source = ? AND streamId = ?",
            "arch_disk_io_1" to "UPDATE channels SET hidden = ? WHERE id = ?",
        )

        timer.start(Journey.BACK_FROM_PLAYER)
        clock += 12_000
        timer.end(
            Journey.BACK_FROM_PLAYER,
            backFromPlayer = BackFromPlayer.Tags(
                BackFromPlayer.Page.NEW,
                emptyList(),
                BackFromPlayer.SinceStart.of(millis = 60_000),
            ),
            samples = listOf(ThreadSamples.sample(3, stacks, statements::get)),
        )

        val event = sentEvents().single()
        assertThat(event).contains(
            "\"sql\":{\"db-3s arch_disk_io_0 sql\":" +
                "\"SELECT * FROM channel_hidden_changes WHERE source = ? AND streamId = ?\"}",
        )
        assertThat(event).doesNotContain("UPDATE channels")
    }

    @Test
    fun `a slow cold start carries its samples' summaries, threads and statements as a slow return does`() {
        reports.setOn(true)
        val inSql = arrayOf(
            StackTraceElement("android.database.sqlite.SQLiteConnection", "nativeExecuteForCursorWindow", null, 1),
            StackTraceElement("app.opentv.data.db.ChannelDao_Impl", "homeRows", null, 2),
        )
        val idle = arrayOf(StackTraceElement("android.os.MessageQueue", "nativePollOnce", null, 1))
        val stacks = listOf(
            ThreadSamples.Stack("arch_disk_io_0", Thread.State.RUNNABLE, inSql),
            ThreadSamples.Stack("main", Thread.State.RUNNABLE, idle),
        )
        val statements = mapOf("arch_disk_io_0" to "SELECT * FROM channels WHERE source = ?")

        timer.start(Journey.COLD_START)
        clock += 25_000
        timer.end(
            Journey.COLD_START,
            samples = listOf(ThreadSamples.sample(6, stacks, statements::get), ThreadSamples.sample(20, stacks)),
        )

        val event = sentEvents().single()
        assertThat(event).contains("SLOW_JOURNEY: cold-start")
        assertThat(event).contains("\"db-6s\":\"sql:1\"")
        assertThat(event).contains("\"db-20s\":\"sql:1\"")
        assertThat(event).contains("\"name\":\"db-6s arch_disk_io_0 sql\"")
        assertThat(event).contains("\"name\":\"db-20s main idle\"")
        assertThat(event).contains("\"module\":\"app.opentv.data.db.ChannelDao_Impl\"")
        assertThat(event).contains(
            "\"db-6s arch_disk_io_0 sql\":\"SELECT * FROM channels WHERE source = ?\"",
        )
        assertThat(event).doesNotContain("\"page\"")
    }

    @Test
    fun `a slow return that took no samples carries no sample tags or threads`() {
        reports.setOn(true)

        timer.start(Journey.BACK_FROM_PLAYER)
        clock += 4_000
        val tags = BackFromPlayer.Tags(BackFromPlayer.Page.RETURNED, emptyList(), BackFromPlayer.SinceStart.of(1_000))
        timer.end(Journey.BACK_FROM_PLAYER, backFromPlayer = tags)

        val event = sentEvents().single()
        assertThat(event).doesNotContain("db-3s")
        assertThat(event).doesNotContain("\"threads\"")
    }

    @Test
    fun `a slow return with nothing busy says none`() {
        reports.setOn(true)

        timer.start(Journey.BACK_FROM_PLAYER)
        clock += 4_000
        val tags = BackFromPlayer.Tags(BackFromPlayer.Page.RETURNED, emptyList(), BackFromPlayer.SinceStart.of(1_000))
        timer.end(Journey.BACK_FROM_PLAYER, backFromPlayer = tags)

        val event = sentEvents().single()
        assertThat(event).contains("\"page\":\"returned\"")
        assertThat(event).contains("\"busy\":\"none\"")
        assertThat(event).contains("\"since-start-s\":\"0\"")
    }

    @Test
    fun `a return slow only because it waited on the network sends nothing`() {
        reports.setOn(true)

        val tags = BackFromPlayer.Tags(BackFromPlayer.Page.NEW, emptyList(), BackFromPlayer.SinceStart.of(1_000))
        timer.start(Journey.BACK_FROM_PLAYER)
        val call = timer.network.create(CALL)
        call.callStart(CALL)
        clock += 40_000
        call.callEnd(CALL)
        clock += 1_000
        timer.end(Journey.BACK_FROM_PLAYER, backFromPlayer = tags)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `time since start is to the nearest 10 s for five minutes, then the nearest minute, up to an hour`() {
        fun bucket(seconds: Long) = BackFromPlayer.SinceStart.of(seconds * 1_000).seconds

        assertThat(bucket(4)).isEqualTo(0)
        assertThat(bucket(5)).isEqualTo(10)
        assertThat(bucket(297)).isEqualTo(300)
        assertThat(bucket(329)).isEqualTo(300)
        assertThat(bucket(331)).isEqualTo(360)
        assertThat(bucket(3_500)).isEqualTo(3_480)
        assertThat(bucket(50_000)).isEqualTo(3_600)
    }

    @Test
    fun `other journeys' reports carry none of a return's tags`() {
        reports.setOn(true)

        run(Journey.OPEN_SHOWS, millis = 9_000)

        val event = sentEvents().single()
        assertThat(event).doesNotContain("\"page\"")
        assertThat(event).doesNotContain("\"busy\"")
        assertThat(event).doesNotContain("since-start-s")
    }

    @Test
    fun `nothing is sent while crash reports are off`() {
        run(Journey.COLD_START, millis = 30_000)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `a journey left before its end sends nothing`() {
        reports.setOn(true)

        timer.start(Journey.OPEN_MOVIES)
        clock += 20_000
        timer.cancel(Journey.OPEN_MOVIES)
        timer.end(Journey.OPEN_MOVIES)

        assertThat(sentEvents()).isEmpty()
    }

    @Test
    fun `a slow journey that froze is reported once, as the freeze`() {
        reports.setOn(true)

        timer.start(Journey.COLD_START)
        clock += 5_000
        // What Sentry's freeze watch sends, while the app is still stuck: its own exception type is private.
        val main = Thread.currentThread()
        Sentry.captureException(
            ExceptionMechanismException(Mechanism().apply { type = "ANR" }, IllegalStateException("Frozen"), main),
        )
        clock += 5_000
        timer.end(Journey.COLD_START)

        val event = sentEvents().single()
        assertThat(event).contains("\"type\":\"ANR\"")
        assertThat(event).doesNotContain("SLOW_JOURNEY")
    }

    @Test
    fun `a freeze from the last launch, reported on this one, doesn't swallow this launch's slow start`() {
        reports.setOn(true)

        timer.start(Journey.COLD_START)
        clock += 5_000
        // Android 11 and later: Sentry finds the freeze that ended the last launch in the exit history.
        val main = Thread.currentThread()
        Sentry.captureException(
            ExceptionMechanismException(Mechanism().apply { type = "ANR" }, IllegalStateException("Frozen"), main),
            HintUtils.createWithTypeCheckHint(EndedLastLaunch(System.currentTimeMillis())),
        )
        clock += 5_000
        timer.end(Journey.COLD_START)

        val events = sentEvents()
        assertThat(events).hasSize(2)
        assertThat(events.last()).contains("SLOW_JOURNEY: cold-start")
    }

    /** What Sentry's exit-history reader marks a freeze it found with: its own hint is private. */
    private class EndedLastLaunch(private val at: Long) : AbnormalExit {
        override fun mechanism() = "anr_foreground"

        override fun ignoreCurrentThread() = false

        override fun timestamp() = at
    }

    @Test
    fun `a build without a DSN sends none`() {
        val blank = CrashReports(settings, CrashReports.Destination(""), "1.4.0", "test")
        blank.setOn(true)

        JourneyTimer(now = { clock }, slow = reportingTo(blank)).run {
            start(Journey.COLD_START)
            clock += 30_000
            end(Journey.COLD_START)
        }

        assertThat(sentEvents()).isEmpty()
    }

    /** As the app hands [to] a slow journey. */
    private fun reportingTo(to: CrashReports): (JourneyTimer.SlowJourney) -> Unit = { to.report(it) }

    private companion object {
        val CALL: okhttp3.Call = OkHttpClient().newCall(Request.Builder().url("https://example.com/").build())
    }
}
