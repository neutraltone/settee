/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.ui.platform.LocalContext
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import app.opentv.core.BackFromPlayer
import app.opentv.core.ServiceLocator
import app.opentv.ui.WhenDrawn
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/* Where timing Back from the film and episode player to its title page starts, ends and is cancelled (#765). */

/**
 * Back pressed in the movie and episode player shown by [from]: [leaveVodPlayer] for the page
 * [titlePage] looks up, in [scope], timed by [timing] from the press (#765), since the lookup is part
 * of the wait. A press once [from] has gone, as the player animates out, changes nothing. A lookup that
 * fails or is cancelled cancels the journey.
 */
fun NavController.leaveVodPlayer(
    from: NavBackStackEntry,
    timing: BackFromPlayer,
    scope: CoroutineScope,
    titlePage: suspend () -> String?,
) {
    if (currentBackStackEntry != from) return
    timing.pressed()
    scope.launch {
        var landed = false
        try {
            val page = titlePage()
            timing.landed(leaveVodPlayer(from, page), currentBackStackEntry?.id)
            landed = true
        } finally {
            // A lookup that failed, or was cancelled with the player's scope, lands nowhere: otherwise the
            // journey would stay pressed for good, and no later Back from a player would be timed.
            if (!landed) timing.landed(page = null, entryId = null)
        }
    }
}

/** Tells [timing] of every change of screen, so leaving a title page before it draws stops timing Back to it. */
@Composable
fun WatchBackFromPlayer(navController: NavController, timing: BackFromPlayer) {
    DisposableEffect(navController, timing) {
        val listener = NavController.OnDestinationChangedListener { controller, _, _ ->
            timing.moved(controller.currentBackStackEntry?.id)
        }
        navController.addOnDestinationChangedListener(listener)
        onDispose { navController.removeOnDestinationChangedListener(listener) }
    }
}

/**
 * Where Movie Details and Series Details first draw their content: Back from a player to them ends
 * there ([BackFromPlayer.drawn]). Does nothing when they weren't reached that way.
 */
@Composable
fun TitlePageDrawn() {
    val timing = ServiceLocator.get(LocalContext.current).backFromPlayer
    WhenDrawn(drawn = true, onDrawn = timing::drawn)
}
