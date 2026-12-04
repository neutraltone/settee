/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.player

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.vector.ImageVector

/**
 * One of the less-used actions that come up under the player's row as pills. [kind] names the action,
 * which stays put while its label can change under the Highlight, as Record's does to Stop.
 */
@Immutable
internal class PlayerPill(val kind: Kind, val label: String, val icon: ImageVector, val onClick: () -> Unit) {
    /** Which action a pill is, in the film and episode player or the live one. */
    enum class Kind { Record, Quality, AspectRatio, MarkWatched, SleepTimer, PopOut, Options }
}
