/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.onCompletion
import kotlinx.coroutines.launch

/**
 * This flow's values, collected in [scope] rather than by the caller: a caller that goes, such as Movie
 * Details or Series Details left before the provider or TMDB answers, doesn't cancel the work, which runs
 * to the end and saves what it finds, so the next visit has it (#757). A failure reaches the caller, if
 * it's still there. Each collection starts the work once more.
 */
// Passed through a channel, as a flow can't emit from inside another coroutine. Unlimited, so the work
// never waits on a caller that has gone.
fun <T> Flow<T>.outliving(scope: CoroutineScope): Flow<T> = flow {
    val passed = Channel<T>(Channel.UNLIMITED)
    scope.launch {
        this@outliving
            .onCompletion { passed.close(it) }
            // Reaches the caller through the channel instead.
            .catch { }
            .collect { passed.send(it) }
    }
    for (each in passed) emit(each)
}
