/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.HighQuality
import androidx.compose.material.icons.filled.People
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import app.opentv.R
import app.opentv.ui.design.ButtonRow
import app.opentv.ui.design.PillButton

/**
 * The keys and labels of a show's buttons after Favourite: Quality, when it [showsPill], and Cast,
 * when it [hasCast].
 */
@Composable
internal fun moreButtonLabels(showsPill: Boolean, hasCast: Boolean): List<Pair<String, String>> = listOfNotNull(
    stringResource(R.string.vod_quality).takeIf { showsPill }?.let { "quality" to it },
    stringResource(R.string.vod_cast).takeIf { hasCast }?.let { "cast" to it },
)

/** The buttons of [more] ([moreButtonLabels]), as [row] fits them. */
@Composable
internal fun ShowMoreButtons(
    row: ButtonRow,
    more: List<Pair<String, String>>,
    spot: ReturnSpot,
    onQuality: () -> Unit,
    onCast: () -> Unit,
) {
    more.forEach { (key, label) ->
        when (key) {
            "quality" -> PillButton(
                label = label,
                icon = Icons.Filled.HighQuality,
                onClick = onQuality,
                modifier = Modifier.returnSpot(spot, null).then(row.tracking(key)),
                fit = row.fit(key),
            )
            // Back from a person picked in the panel comes back here, with the panel closed.
            else -> PillButton(
                label = label,
                icon = Icons.Filled.People,
                onClick = onCast,
                modifier = Modifier.returnSpot(spot, PageSpot.Cast).then(row.tracking(key)),
                fit = row.fit(key),
            )
        }
    }
}
