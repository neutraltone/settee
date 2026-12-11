/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavController
import androidx.navigation.NavOptionsBuilder

/**
 * Opens [route] from the screen shown by [from] (the main screen's is [Routes.MAIN]'s entry), and only
 * while that's still the screen on top (#499). Every forward move from a screen comes through here.
 * The screen being left is still drawn, and can keep the highlight, while the screen change animates,
 * so a second OK on the same cover or Play would otherwise open the page or player twice, two streams
 * would start, and Back would land on the copy. `launchSingleTop` wouldn't do: it only catches a player
 * opened over a player, which this already can't be.
 */
fun NavController.openFrom(from: NavBackStackEntry, route: String, builder: NavOptionsBuilder.() -> Unit = {}) =
    ifStillOn(from) { navigate(route, builder) }
