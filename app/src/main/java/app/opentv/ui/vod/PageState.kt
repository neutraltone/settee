/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.ui.vod

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.stateIn

/* What MoviePageViewModel and SeriesPageViewModel share in keeping a Details page's state (#758). */

/** A page's state, read while its screen watches it and for [KEEP_MILLIS] after, starting from [first]. */
internal fun <T> Flow<T>.keptPage(scope: CoroutineScope, first: T): StateFlow<T> =
    stateIn(scope, SharingStarted.WhileSubscribed(KEEP_MILLIS), first)

/**
 * A page's stored reads, read again whenever the page is watched once more ([reads]), starting from what they
 * last gave, so a page back after more than [KEEP_MILLIS] under a player starts from it rather than empty.
 * Null until first read.
 */
internal class LastRead<T : Any>(stored: Flow<T>) {
    private var last: T? = null

    val reads: Flow<T?> = flow {
        emit(last)
        emitAll(stored.onEach { last = it })
    }
}

/**
 * The first showing's gate: passed once the page can show, and never closed again, by a re-subscription
 * included, so the page then only updates in place.
 */
internal class FirstShowing {
    private var shown = false

    /** Whether the gate has passed, now that the page [canShow] or not. */
    fun passed(canShow: Boolean): Boolean {
        shown = shown || canShow
        return shown
    }
}

private const val KEEP_MILLIS = 5_000L
