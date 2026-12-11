/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavOptionsBuilder

/*
 * Where forward moves go from (#499), the counterpart of BackNavigation's Back. Kept out of that file
 * because it's a rule of its own: every move to a new screen is made from the screen that asked.
 */

/**
 * The moves the screen shown by [screen] can make, made only while it's still the screen on top. The
 * screen being left is still drawn, and can keep the highlight, while the screen change animates, so a
 * second OK on the same cover or Play would otherwise open the page or player twice, two streams would
 * start, and Back would land on the copy. `launchSingleTop` wouldn't do: it only catches a player
 * opened over a player, which this already can't be, and it would fold a reminder's live player into
 * the one under it.
 */
class FromScreen internal constructor(private val nav: NavController, private val screen: NavBackStackEntry) {
    /**
     * Opens [route]. [before] runs only when it does, so a move that's ignored leaves nothing behind
     * (a handed-over title, a remembered Settings row).
     */
    fun open(route: String, before: () -> Unit = {}, builder: NavOptionsBuilder.() -> Unit = {}) =
        nav.ifStillOn(screen) {
            before()
            navigate(route, builder)
        }
}

/**
 * Forward moves from the screen shown by [screen]: the entry its `composable` was given, or for the
 * main screen [Routes.MAIN]'s, which KeptShell hands its shell.
 */
fun NavController.from(screen: NavBackStackEntry) = FromScreen(this, screen)
