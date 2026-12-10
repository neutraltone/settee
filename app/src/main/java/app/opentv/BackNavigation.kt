/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import app.opentv.core.BackFromPlayer
import app.opentv.data.repo.MediaKey
import app.opentv.ui.Tab

/*
 * Where Back goes (#67). The main screen's tab lives on its own back stack entry rather than in
 * remember: the main screen is let go while a player covers it (KeptShell), and Android can restore
 * the app with nothing built, and either used to throw the tab away and rebuild the shell on Home.
 */

private const val SHELL_TAB = "shellTab"

/** The tab the main screen is showing. Survives every screen opened on top of it. */
@Composable
fun NavBackStackEntry.shellTab(): State<Tab> {
    val flow = remember(this) { savedStateHandle.getStateFlow(SHELL_TAB, Tab.HOME) }
    return flow.collectAsState()
}

/**
 * Switches the main screen to [tab], whether it's on screen or under something else. Does nothing
 * before there is one (first-run setup).
 */
fun NavController.selectShellTab(tab: Tab) {
    val main = runCatching { getBackStackEntry(Routes.MAIN) }.getOrNull() ?: return
    main.savedStateHandle[SHELL_TAB] = tab
}

/**
 * Leaves Setup for the main screen on [tab], with nothing behind it: the provider page and Setup
 * are done with, so Back from there leaves the app as it does from Home.
 */
fun NavController.leaveSetup(tab: Tab) {
    navigate(Routes.MAIN) {
        popUpTo(graph.id) { inclusive = true }
    }
    selectShellTab(tab)
}

/**
 * Opens the live player with the Live guide under it, for a channel that didn't start from the
 * guide (resume last channel on launch, a reminder), so Back lands somewhere you can pick the next.
 * A reminder can arrive on any screen; whatever was over the guide is closed.
 */
fun NavController.openLivePlayerOverGuide(channelId: Long) {
    selectShellTab(Tab.LIVE)
    navigate(Routes.player(channelId)) {
        popUpTo(Routes.MAIN)
    }
}

/**
 * Moves the live view onto a recording that has just started ([recordingRoute], a VOD player route)
 * and drops the live player off the back stack, so Back from the recording never reopens a live
 * stream: on a single-connection line that second stream would cut the recording and risk the
 * provider banning the account.
 */
fun NavController.switchToRecording(recordingRoute: String) {
    navigate(recordingRoute) {
        launchSingleTop = true
        popUpTo(Routes.PLAYER) { inclusive = true }
    }
}

/**
 * The detail page Back from the movie and episode player opens for [mediaKey]: the movie's page, or
 * an episode's series' page ([seriesOfEpisode] maps an episode's row id to its series' row id).
 * Null for what has no page — recordings, catch-up — and an episode whose series has gone.
 */
suspend fun titlePageFor(mediaKey: MediaKey, seriesOfEpisode: suspend (episodeId: Long) -> Long?): String? =
    when (mediaKey) {
        is MediaKey.Movie -> Routes.movieDetail(mediaKey.movieId)
        is MediaKey.AddonStream -> titlePageFor(mediaKey.title, seriesOfEpisode)
        is MediaKey.Episode -> seriesOfEpisode(mediaKey.episodeId)?.let(Routes::seriesDetail)
        is MediaKey.Live, is MediaKey.Catchup, is MediaKey.Recording -> null
    }

/**
 * Leaves the live player shown by [from]. Ignored once [from] is no longer on top: the on-screen
 * Back button stays tappable while the player animates out, and a second tap would otherwise pop
 * the screen under it too, leaving nothing on screen.
 */
fun NavController.leaveLivePlayer(from: NavBackStackEntry) = ifStillOn(from) { popBackStack() }

/**
 * Runs [action] only while [from] is still the screen on top. For what can arrive after the viewer
 * has left it: a second tap on a player's Back as it animates out, or a provider's save, which
 * carries on in the background. Acting on the back stack then would close or cover whatever they
 * went to instead.
 */
fun NavController.ifStillOn(from: NavBackStackEntry, action: NavController.() -> Unit) {
    if (currentBackStackEntry == from) action()
}

/**
 * Leaves the movie and episode player shown by [from] for [titlePage] (see [titlePageFor]). When
 * that page is already under the player it goes back to it; otherwise the page takes the player's
 * place, so Back from the page goes to wherever the viewer started instead of into the player
 * again. Without a page it just goes back. Ignored once [from] is no longer on top, as for
 * [leaveLivePlayer]. Returns how it reached the page, for [BackFromPlayer]; null without one, or ignored.
 */
fun NavController.leaveVodPlayer(from: NavBackStackEntry, titlePage: String?): BackFromPlayer.Page? {
    if (currentBackStackEntry != from) return null
    return when {
        titlePage == null -> {
            popBackStack()
            null
        }
        previousBackStackEntry?.filledRoute() == titlePage -> {
            popBackStack()
            BackFromPlayer.Page.RETURNED
        }
        else -> {
            navigate(titlePage) {
                popUpTo(from.destination.id) { inclusive = true }
            }
            BackFromPlayer.Page.NEW
        }
    }
}

/** The entry's route with its arguments filled in, e.g. `movie/9` for `movie/{movieId}`. */
private fun NavBackStackEntry.filledRoute(): String? {
    val args = arguments
    return destination.route?.replace(Regex("\\{(\\w+)\\}")) { match ->
        args?.getString(match.groupValues[1]).orEmpty()
    }
}
