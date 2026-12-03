/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import android.net.Uri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import app.opentv.core.JourneyTimer
import app.opentv.core.JourneyTimer.Journey
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * Waiting for a torrent is `playback-start`'s wait, not Settee's own time (#694, ADR 0010): opening it
 * until it's ready, and each read. Timed on a clock only the test moves.
 */
@UnstableApi
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class TorrentWaitJourneyTest {

    private val clock = AtomicLong(1_000_000)
    private val slow = mutableListOf<JourneyTimer.SlowJourney>()
    private val finished = mutableListOf<JourneyTimer.FinishedJourney>()
    private val timer = JourneyTimer(now = clock::get, finished = { finished += it }, slow = { slow += it })
    private val engine = FakeTorrentEngine(ByteArray(100), pieceLength = 16)
    private val sources = TorrentDataSource.Factory(engine, timer)
    private val source = sources.createDataSource()
    private val background = Executors.newCachedThreadPool()

    @Before
    fun startTorrent() = engine.start(REQUEST)

    @After
    fun close() {
        background.shutdownNow()
    }

    @Test
    fun `waiting for a torrent to be ready, and for a read, is waiting and not Settee's own time`() {
        timer.start(Journey.PLAYBACK_START)
        pass(5_000)
        val opened = opening()
        pass(20_000)
        engine.becomeReady()
        opened.get()
        val read = reading()
        pass(30_000)
        engine.arrive(0)
        read.get()
        pass(1_000)
        timer.end(Journey.PLAYBACK_START)

        val journey = slow.single()
        assertThat(journey.ownMillis).isEqualTo(6_000)
        assertThat(journey.networkMillis).isEqualTo(50_000)
    }

    @Test
    fun `a start that only waited long for its torrent reports nothing`() {
        timer.start(Journey.PLAYBACK_START)
        openAfter(60_000)
        readAfter(30_000)
        pass(3_000)
        timer.end(Journey.PLAYBACK_START)

        assertThat(slow).isEmpty()
    }

    @Test
    fun `overlapping reads count once`() {
        timer.start(Journey.PLAYBACK_START)
        pass(5_000)
        openAfter(0)
        val other = sources.createDataSource().apply { open(SPEC) }
        val first = reading()
        pass(2_000)
        val second = reading(other)
        pass(3_000)
        engine.arriveAll()
        first.get()
        second.get()
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 5_000)
    }

    @Test
    fun `a read overlapping an HTTP call counts once`() {
        timer.start(Journey.PLAYBACK_START)
        pass(5_000)
        openAfter(0)
        val read = reading()
        pass(2_000)
        val call = timer.network.create(CALL).apply { callStart(CALL) }
        pass(3_000)
        engine.arriveAll()
        read.get()
        pass(4_000)
        call.callEnd(CALL)
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 9_000)
    }

    @Test
    fun `an open the player cancels ends its wait`() {
        timer.start(Journey.PLAYBACK_START)
        val opened = opening()
        pass(2_000)
        cancel(opened) { engine.opening }
        pass(5_000)
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 2_000)
    }

    @Test
    fun `an open that fails ends its wait`() {
        timer.start(Journey.PLAYBACK_START)
        val opened = opening()
        pass(2_000)
        engine.fail(TorrentFailure.NOBODY_SHARING)
        assertThat(runCatching { opened.get() }.isFailure).isTrue()
        pass(5_000)
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 2_000)
    }

    @Test
    fun `a read the player cancels ends its wait`() {
        timer.start(Journey.PLAYBACK_START)
        openAfter(0)
        val read = reading()
        pass(2_000)
        cancel(read) { engine.blockedReads > 0 }
        pass(5_000)
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 2_000)
    }

    @Test
    fun `a read that fails ends its wait`() {
        timer.start(Journey.PLAYBACK_START)
        openAfter(0)
        val read = reading()
        pass(2_000)
        engine.fail(TorrentFailure.NOT_ENOUGH_SPACE)
        assertThat(runCatching { read.get() }.isFailure).isTrue()
        pass(5_000)
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 2_000)
    }

    @Test
    fun `a read left over from an earlier start isn't the next one's wait, and doesn't end it`() {
        timer.start(Journey.PLAYBACK_START)
        openAfter(0)
        val leftOver = reading()
        timer.start(Journey.PLAYBACK_START)
        pass(5_000)
        val next = sources.createDataSource().apply { open(SPEC.subrange(16)) }
        val read = reading(next)
        pass(2_000)
        engine.arrive(0)
        leftOver.get()
        pass(3_000)
        engine.arrive(1)
        read.get()
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 5_000)
    }

    @Test
    fun `the last torrent still being read while the next film is resolved isn't waiting for the next`() {
        timer.start(Journey.PLAYBACK_START)
        openAfter(0)
        timer.end(Journey.PLAYBACK_START)
        timer.start(Journey.PLAYBACK_START)
        readAfter(5_000)
        timer.end(Journey.PLAYBACK_START)

        assertTimes(own = 5_000, waiting = 0)
    }

    @Test
    fun `a torrent's wait is never another journey's`() {
        val others = Journey.entries - Journey.PLAYBACK_START
        others.forEach { timer.start(it) }
        openAfter(200_000)
        readAfter(200_000)
        others.forEach { timer.end(it) }

        assertThat(slow.map { it.journey }).isEqualTo(others)
        assertThat(slow.map { it.networkMillis }.distinct()).containsExactly(0L)
    }

    @Test
    fun `every start that plays tells how long it took, and how much of that was waiting for the torrent`() {
        timer.start(Journey.PLAYBACK_START)
        pass(1_000)
        openAfter(400)
        readAfter(300)
        pass(200)
        timer.end(Journey.PLAYBACK_START)

        assertThat(slow).isEmpty()
        assertThat(finished.single().totalMillis).isEqualTo(1_900)
        assertThat(finished.single().torrentMillis).isEqualTo(700)
    }

    @Test
    fun `an HTTP call isn't waiting for the torrent`() {
        timer.start(Journey.PLAYBACK_START)
        val call = timer.network.create(CALL).apply { callStart(CALL) }
        pass(2_000)
        call.callEnd(CALL)
        openAfter(400)
        timer.end(Journey.PLAYBACK_START)

        assertThat(finished.single().torrentMillis).isEqualTo(400)
    }

    @Test
    fun `a start of something else has no torrent wait, and one that fails isn't told of`() {
        timer.start(Journey.PLAYBACK_START)
        timer.end(Journey.PLAYBACK_START)
        timer.start(Journey.PLAYBACK_START)
        openAfter(400)
        timer.cancel(Journey.PLAYBACK_START)
        timer.end(Journey.PLAYBACK_START)

        assertThat(finished.single().torrentMillis).isNull()
    }

    /** The torrent opened, ready after [millis]. */
    private fun openAfter(millis: Long) {
        val opened = opening()
        pass(millis)
        engine.becomeReady()
        opened.get()
    }

    /** The torrent read, its piece arriving after [millis]. */
    private fun readAfter(millis: Long) {
        val read = reading()
        pass(millis)
        engine.arriveAll()
        read.get()
    }

    /** Interrupts [loading], as the player does a load it cancels, and waits until it has stopped. */
    private fun cancel(loading: Future<*>, blocked: () -> Boolean) {
        check(blocked())
        loading.cancel(true)
        background.shutdown()
        check(background.awaitTermination(5, TimeUnit.SECONDS))
    }

    private fun assertTimes(own: Long, waiting: Long) {
        val journey = slow.single()
        assertThat(journey.ownMillis).isEqualTo(own)
        assertThat(journey.networkMillis).isEqualTo(waiting)
    }

    private fun pass(millis: Long) {
        clock.addAndGet(millis)
    }

    /** [from] opening, blocked until the torrent is ready. */
    private fun opening(from: DataSource = source): Future<Long> =
        background.submit<Long> { from.open(SPEC) }.also { engine.awaitOpening() }

    /** [from] reading its next bytes, blocked until their piece arrives. */
    private fun reading(from: DataSource = source): Future<Int> {
        val before = engine.blockedReads
        return background.submit<Int> { from.read(ByteArray(16), 0, 16) }
            .also { engine.awaitBlockedRead(reads = before + 1) }
    }

    private companion object {
        val REQUEST = TorrentRequest("0123456789abcdef0123456789abcdef01234567", fileIndex = 0)
        val SPEC = DataSpec(Uri.parse(REQUEST.uri))
        val CALL: Call = OkHttpClient().newCall(Request.Builder().url("https://example.com/").build())
    }
}
