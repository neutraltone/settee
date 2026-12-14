/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import app.opentv.R

// Lists of details and names are joined with the language's own separators (#811), not a literal
// " · " or ", ", which not every language uses. Blank parts are left out, as a missing detail is.

/** [parts] as a line of details: "Channel · 1h 20m · 1.5 GB". */
@Composable
internal fun detailLine(parts: List<String?>): String = parts.joinedWith(stringResource(R.string.common_list_separator))

/** [parts] as a line of details, outside composition. */
internal fun Context.detailLine(parts: List<String?>): String =
    parts.joinedWith(getString(R.string.common_list_separator))

/** [parts] as a list of names: "Drama, Crime". */
@Composable
internal fun nameList(parts: List<String?>): String = parts.joinedWith(stringResource(R.string.common_list_comma))

private fun List<String?>.joinedWith(separator: String): String =
    filterNot { it.isNullOrBlank() }.joinToString(separator)
