/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.outlined.StarOutline
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.ui.design.PillButton
import app.opentv.ui.design.PillLabel

/**
 * The hero's Favourite toggle. [favourite] is null until the Profile's Favourites have loaded, and a
 * press does nothing till then, so it never acts on a guess.
 */
@Composable
internal fun FavouriteButton(
    favourite: Boolean?,
    onSetFavourite: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    fit: PillLabel = PillLabel.Whole,
) {
    PillButton(
        label = favouriteLabel(favourite),
        icon = if (favourite == true) Icons.Filled.Star else Icons.Outlined.StarOutline,
        onClick = { favourite?.let { onSetFavourite(!it) } },
        modifier = modifier,
        fit = fit,
    )
}

@Composable
internal fun favouriteLabel(favourite: Boolean?): String =
    stringResource(if (favourite == true) R.string.common_remove_favourite else R.string.common_favourite)
