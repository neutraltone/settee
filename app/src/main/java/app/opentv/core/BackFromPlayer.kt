/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import app.opentv.core.JourneyTimer.Journey

/**
 * Times Back from the film or episode player to the title page it returns to, as the Slow Journey
 * [Journey.BACK_FROM_PLAYER] (#765, ADR 0010): from the press, before the page is looked up, since that
 * lookup is part of the wait, to Movie Details or Series Details first drawing their content. The
 * journey is cancelled if Back finds no page, or the viewer goes anywhere else before it draws.
 *
 * While it waits, [samples] samples what Settee's threads are doing (#799), from 3 s after the press,
 * and a slow return's report carries them. Drawing or leaving stops the ones not yet taken.
 *
 * The press, the landing, every change of screen and the page drawing all come on the main thread.
 * Nothing is allocated but the [Tags] for an end, once per return, and one [ThreadSamples.Run] per
 * press, which arranges nothing while Crash Reports are off.
 */
class BackFromPlayer(
    private val journeys: JourneyTimer,
    private val sinceProcessStart: () -> Long,
    private val busy: () -> List<Busy>,
    private val samples: ThreadSamples? = null,
) {
    /** Whether the page is being looked up for a press, so a second press as the player goes changes nothing. */
    private var leaving = false

    /** The back stack entry Back landed on, and how it got there, until it draws or the viewer leaves it. */
    private var landedOn: String? = null
    private var page: Page? = null
    private var since = SinceStart.of(0)

    /** This return's thread samples, from the press until it draws or is cancelled. */
    private var sampling: ThreadSamples.Run? = null

    /** Back pressed in the VOD player: the journey starts, unless an earlier press's page is still being looked up. */
    fun pressed() {
        if (leaving) return
        leaving = true
        landedOn = null
        page = null
        since = SinceStart.of(sinceProcessStart())
        sampling?.stop()
        sampling = samples?.start()
        journeys.start(Journey.BACK_FROM_PLAYER)
    }

    /**
     * Back has left the player for [page] in the back stack entry [entryId]; null when it found no page, so it
     * went wherever plain Back goes, or was ignored because the viewer had already left the player.
     */
    fun landed(page: Page?, entryId: String?) {
        if (!leaving) return
        leaving = false
        if (page == null || entryId == null) {
            cancel()
        } else {
            this.page = page
            landedOn = entryId
        }
    }

    /**
     * The screen on top is now the back stack entry [entryId]. Anything but the page Back landed on means
     * the viewer left it before it drew: Back again, another screen, or a player. Changes before the
     * landing are Back's own, or the viewer leaving the player another way, which [landed] then hears of.
     */
    fun moved(entryId: String?) {
        if (!leaving && landedOn != null && entryId != landedOn) cancel()
    }

    /** The title page Back landed on has drawn its content: the journey ends, tagged with what [Tags] says. */
    fun drawn() {
        val landing = page ?: return
        if (leaving) return
        page = null
        landedOn = null
        val taken = sampling?.stop().orEmpty()
        sampling = null
        journeys.end(Journey.BACK_FROM_PLAYER, backFromPlayer = Tags(landing, busy(), since, taken))
    }

    private fun cancel() {
        leaving = false
        landedOn = null
        page = null
        sampling?.stop()
        sampling = null
        journeys.cancel(Journey.BACK_FROM_PLAYER)
    }

    /** How Back reached its page: [RETURNED] when it was already under the player, [NEW] when pushed in its place. */
    enum class Page(val tag: String) {
        NEW("new"),
        RETURNED("returned"),
    }

    /** Background work that may be holding the database or the provider when the page draws. */
    enum class Busy(val tag: String) {
        /** A catalogue refresh, or channels, films or shows downloading. */
        REFRESH("refresh"),

        /** A guide pass. */
        GUIDE("guide"),

        /** The film-details pass, which asks the provider and TMDB about every film in the background. */
        DETAILS("details"),
    }

    /**
     * Time since the process started, in seconds, coarse enough that it can't pick out a device: to the
     * nearest 10 s for five minutes, then the nearest minute, up to an hour. Only [of] makes one.
     */
    @JvmInline
    value class SinceStart private constructor(val seconds: Int) {
        companion object {
            private const val FINE_UP_TO = 300
            private const val FINE = 10
            private const val COARSE = 60
            private const val CAPPED_AT = 3_600
            private const val MILLIS = 1_000

            fun of(millis: Long): SinceStart {
                val seconds = (millis.coerceAtLeast(0) / MILLIS).coerceAtMost(CAPPED_AT.toLong()).toInt()
                val step = if (seconds <= FINE_UP_TO) FINE else COARSE
                return SinceStart(((seconds + step / 2) / step * step).coerceAtMost(CAPPED_AT))
            }
        }
    }

    /**
     * A return's three extra tags (ADR 0010): fixed values only, never a title, an id or a name. [busy] in
     * any order; it's sent in [Busy]'s. With them, the thread [samples] taken while it waited (#799).
     */
    class Tags(
        val page: Page,
        busy: List<Busy>,
        val sinceStart: SinceStart,
        val samples: List<ThreadSamples.Sample> = emptyList(),
    ) {
        val busy: String = Busy.entries.filter { it in busy }.joinToString(",") { it.tag }.ifEmpty { NONE }

        private companion object {
            const val NONE = "none"
        }
    }
}
