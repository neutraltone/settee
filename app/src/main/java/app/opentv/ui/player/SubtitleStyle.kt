/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.player

import androidx.annotation.OptIn
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView

/** Draws subtitles in the style and size the viewer set in Android, so every kind looks the same. */
@OptIn(UnstableApi::class)
fun SubtitleView.useViewerStyle() {
    setUserDefaultStyle()
    setUserDefaultTextSize()
}
