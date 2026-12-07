/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.data.repo

import app.opentv.core.AppDispatchers
import app.opentv.data.db.StagedBatches
import app.opentv.data.remote.XtreamApi
import java.io.File
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.channels.produce
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.KSerializer

// How a film or show list is staged on disk before VodLists saves it, and read back while it's saved.

/**
 * [list] decoded whole into a staging file in [dir] (null is the JVM's temp folder), for a save to read
 * once no download or decode is left; [progress] hears how far through the list it is, 0 to 1. A list
 * that fails or is cut off throws here, leaving no staging file behind.
 */
internal suspend fun <T : Any> XtreamApi.CatalogueList<T>.staged(
    dir: File?,
    serializer: KSerializer<T>,
    dispatchers: AppDispatchers = AppDispatchers(),
    progress: (Float) -> Unit = {},
): StagedBatches<T> = StagedBatches.stage(dir, serializer, dispatchers) { stage ->
    forEachBatch(progress) { stage(it) }
}

/**
 * [save] given this list's batches as they're read back, each decoded on [dispatchers]' IO while the
 * one before it is written. Read in turn inside the transaction, decoding the staged list again held
 * the writer about as long as decoding the download had (#750); read ahead, it runs beside the writes.
 * One batch ahead at most, so memory stays a batch or two.
 */
internal suspend fun <T> StagedBatches<T>.readAhead(
    dispatchers: AppDispatchers,
    save: suspend (ReceiveChannel<List<T>>) -> Unit,
) = coroutineScope {
    val batches = produce(dispatchers.io, capacity = 1) { forEachBatch { send(it) } }
    save(batches)
}
