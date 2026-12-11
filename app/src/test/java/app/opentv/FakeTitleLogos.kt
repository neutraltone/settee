/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import app.opentv.data.repo.TitleLogoSubject
import app.opentv.ui.vod.TitleLogos

/**
 * Title Logos for a Hero test: those of the titles in [ready] are in memory to draw at once, and with
 * [readyOnceLookedAt] a title's logo is ready from the moment a Hero first asks to get it ready.
 */
class FakeTitleLogos(vararg ready: Long, private val readyOnceLookedAt: Boolean = false) : TitleLogos {
    val ready: MutableSet<Long> = ready.toMutableSet()

    /** Every title a Hero asked to get ready, in order. */
    val prepared = mutableListOf<TitleLogoSubject>()

    override fun ready(subject: TitleLogoSubject): ImageBitmap? = if (subject.id in ready) TEST_TITLE_LOGO else null

    override suspend fun prepare(subject: TitleLogoSubject) {
        prepared += subject
        if (readyOnceLookedAt) ready += subject.id
    }
}

/** A light 6:1 wordmark, drawn as TMDB's would be: white lettering on clear space. */
val TEST_TITLE_LOGO: ImageBitmap by lazy {
    val bitmap = Bitmap.createBitmap(LOGO_WIDTH, LOGO_HEIGHT, Bitmap.Config.ARGB_8888)
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = LOGO_HEIGHT * 0.8f
        isFakeBoldText = true
    }
    Canvas(bitmap).drawText("TITLE LOGO", 0f, LOGO_HEIGHT * 0.8f, paint)
    bitmap.asImageBitmap()
}

private const val LOGO_WIDTH = 960
private const val LOGO_HEIGHT = 160
