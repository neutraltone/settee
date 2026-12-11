/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.player

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import app.opentv.data.model.Channel
import app.opentv.data.repo.LineupChannel
import app.opentv.data.repo.MediaKey
import app.opentv.player.PlayerController
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Which Channel the live player is on, and how it moves to another (#451).
 *
 * A zap, or a dialled number, moves to its Channel straight away, so the banner can name it, but asks
 * [play] to wait the controller's switch time: a held channel key passes each Channel on the screen
 * and opens a stream only for the one it stops at. A pick plays at once. Only a Channel that lands,
 * picked or still there once the wait is over, is the last channel, the channel list's "Last
 * channel", and [onTuned].
 */
class LiveTuner(
    private val scope: CoroutineScope,
    /** The Channel row [id] is a Quality of, or null when there's none to play. */
    private val find: suspend (id: Long) -> LineupChannel?,
    private val step: suspend (fromChannelId: Long, delta: Int) -> LineupChannel?,
    private val play: (PlayerController.Request, debounce: Boolean) -> Unit,
    private val onTuned: (Channel) -> Unit = {},
    private val switchWaitMillis: Long = PlayerController.SWITCH_DEBOUNCE_MILLIS,
) {
    /** The Channel on screen: its Qualities are the same as wherever it was picked from. */
    var channel by mutableStateOf<LineupChannel?>(null)
        private set

    /** The row of [channel] playing, or about to once the controller's switch wait is over. */
    var currentId by mutableStateOf<Long?>(null)
        private set

    /** The channel that landed before the one that landed last, for the channel list's "Last channel". */
    var previousId by mutableStateOf<Long?>(null)
        private set

    private var landedId: Long? = null
    private var landing: Job? = null

    // A held key repeats faster than the lineup answers. Each zap launched on its own read currentId
    // before the one ahead had moved it, so presses were lost or landed out of order; and a pick could
    // be overtaken by a zap still looking. One at a time, each moves from where the last got to.
    private val moves = Mutex()

    /** Plays row [id], picked by the viewer: at once. */
    fun pick(id: Long) = queue { found(id)?.let { (channel, quality) -> tune(channel, quality, debounce = false) } }

    /** Plays row [id], dialled by number: it may only be on the way to the one wanted, so it waits like a zap. */
    fun dial(id: Long) = queue { found(id)?.let { (channel, quality) -> tune(channel, quality, debounce = true) } }

    /** Zaps [delta] Channels on from the one on screen; [atEnd] when there's none that way. */
    fun zap(delta: Int, atEnd: () -> Unit) = queue {
        val from = currentId ?: return@queue
        val next = step(from, delta)
        if (next != null) tune(next, next.primary, debounce = true) else atEnd()
    }

    /** A Quality of the Channel on screen, picked by the viewer: at once, and no stepping down from it. */
    fun pickQuality(quality: Channel) {
        tune(channel ?: return, quality, lower = emptyList(), debounce = false)
    }

    /** The controller stepped down to [quality] by itself; the screen and the last channel follow it. */
    fun followStepDown(quality: Channel) {
        currentId = quality.id
        land(quality)
    }

    private fun queue(move: suspend () -> Unit) {
        scope.launch { moves.withLock { move() } }
    }

    private suspend fun found(id: Long): Pair<LineupChannel, Channel>? {
        val channel = find(id) ?: return null
        return channel to channel.qualities.first { it.id == id }
    }

    private fun tune(
        channel: LineupChannel,
        quality: Channel,
        lower: List<Channel> = channel.qualitiesBelow(quality),
        debounce: Boolean,
    ) {
        this.channel = channel
        currentId = quality.id
        landing?.cancel()
        if (debounce) {
            landing = scope.launch {
                delay(switchWaitMillis)
                land(quality)
            }
        } else {
            land(quality)
        }
        val request = PlayerController.Request(
            MediaKey.Live(quality.id),
            label = quality.qualityLabel,
            lower = lower.map { PlayerController.Quality(MediaKey.Live(it.id), it.qualityLabel) },
        )
        play(request, debounce)
    }

    private fun land(quality: Channel) {
        // Quality switches stay on the Channel, so they never count as a channel change here.
        landedId?.let { if (channel?.has(it) != true) previousId = it }
        landedId = quality.id
        onTuned(quality)
    }
}
