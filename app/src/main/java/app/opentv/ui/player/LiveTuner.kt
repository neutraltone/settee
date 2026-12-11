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
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Which Channel the live player is on, and how it moves to another (#451).
 *
 * A zap moves to the next Channel straight away, so the banner can name it, but asks [play] to wait
 * the controller's switch time: a held channel key passes each Channel on the screen and opens a
 * stream only for the one it stops at. A pick plays at once.
 */
class LiveTuner(
    private val scope: CoroutineScope,
    private val step: suspend (fromChannelId: Long, delta: Int) -> LineupChannel?,
    private val play: (PlayerController.Request, debounce: Boolean) -> Unit,
    private val onShown: (Channel) -> Unit = {},
) {
    /** The Channel on screen: its Qualities are the same as wherever it was picked from. */
    var channel by mutableStateOf<LineupChannel?>(null)
        private set

    /** The row of [channel] playing, or about to once the controller's switch wait is over. */
    var currentId by mutableStateOf<Long?>(null)
        private set

    /** The channel on before this one, for the channel list's "Last channel". */
    var previousId by mutableStateOf<Long?>(null)
        private set

    // A held key repeats faster than the lineup answers. Each zap launched on its own read currentId
    // before the one ahead had moved it, so presses were lost or landed out of order: one at a time,
    // each steps from where the last got to.
    private val zapping = Mutex()

    /**
     * Plays [quality] of [channel]; [lower] are what it may step down to. [wait] is for a channel the
     * viewer may be passing on the way to another, as a dialled number is, so it waits like a zap.
     */
    fun tune(
        channel: LineupChannel,
        quality: Channel = channel.primary,
        lower: List<Channel> = channel.qualitiesBelow(quality),
        wait: Boolean = false,
    ) {
        // Quality switches stay on the Channel, so they never count as a channel change here.
        currentId?.let { if (!channel.has(it)) previousId = it }
        this.channel = channel
        show(quality)
        val request = PlayerController.Request(
            MediaKey.Live(quality.id),
            label = quality.qualityLabel,
            lower = lower.map { PlayerController.Quality(MediaKey.Live(it.id), it.qualityLabel) },
        )
        play(request, wait)
    }

    /** A Quality the viewer picked from the list: no stepping down from what they chose. */
    fun tuneQuality(quality: Channel) {
        tune(channel ?: return, quality, lower = emptyList())
    }

    /** The controller stepped down to [quality] by itself; the screen and the last channel follow it. */
    fun show(quality: Channel) {
        currentId = quality.id
        onShown(quality)
    }

    /** Zaps [delta] Channels on from the one on screen; [atEnd] when there's none that way. */
    fun zap(delta: Int, atEnd: () -> Unit) {
        scope.launch {
            zapping.withLock {
                val from = currentId ?: return@withLock
                val next = step(from, delta)
                if (next != null) tune(next, wait = true) else atEnd()
            }
        }
    }
}
