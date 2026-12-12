/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.data.db.MovieDao
import app.opentv.data.db.SeriesDao

/**
 * Keeps the stored Title Logos in the language in use: when it's no longer the one they were fetched in,
 * whether the app's language changed or the device's did while the app follows it, every title's logos and
 * the Hero's choices are cleared, and TMDB is asked again in the new one. Checked whenever a screen opens,
 * since either change recreates the activity.
 */
class TitleLogoLanguage(
    private val movieDao: MovieDao,
    private val seriesDao: SeriesDao,
    /** The language in use now ([titleLogoLanguage]). */
    private val current: () -> String,
    /** The language the stored logos were fetched in; null before the first check. */
    private val stored: () -> String?,
    private val store: (String) -> Unit,
    /** Lets go of the choices known in memory too ([app.opentv.ui.vod.CoilTitleLogos.forget]). */
    private val forgotten: () -> Unit = {},
) {
    suspend fun check() {
        val now = current()
        val before = stored()
        if (now == before) return
        // Nothing was fetched in another language before the first check: the database it's checked
        // against had no logos until this version made room for them.
        if (before != null) {
            movieDao.forgetTitleLogos()
            seriesDao.forgetTitleLogos()
            forgotten()
        }
        store(now)
    }
}
