/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import java.io.File
import java.util.Locale

/**
 * Where a torrent's pieces live on the box: one folder in the app's cache dir, a sub-folder per
 * torrent. Nothing is kept between plays (#665), so anything found here at app start is a
 * leftover from a crash or a kill and is deleted.
 */
class TorrentCache(
    val dir: File,
    private val config: TorrentEngineConfig,
    /** Bytes free on [dir]'s volume; a parameter so tests needn't fill a disk. */
    private val freeBytes: (File) -> Long = { it.usableSpace },
    /** PROTOTYPE (#701): anacrolix holds one window, not two copies of it. */
    private val anacrolixWindow: Boolean = false,
) {
    /** Deletes everything under [dir] and leaves it empty. Called once, at app start. */
    fun clearLeftovers() {
        dir.listFiles()?.forEach { it.deleteRecursively() }
        dir.mkdirs()
    }

    /**
     * Whether a file of [fileSize] bytes can be played. Pieces are never evicted while a torrent
     * plays (libtorrent has no call to drop a verified piece), so the whole file has to fit, under
     * the cache cap and without eating into the space kept free for the system.
     */
    fun roomFor(fileSize: Long): Boolean = fileSize <= room()

    /** The biggest file [roomFor] would take right now, in bytes. */
    fun room(): Long {
        dir.mkdirs()
        val usable = freeBytes(dir) - config.keepFreeBytes
        return usable.coerceIn(0, config.pieceCacheCapBytes)
    }

    /** PROTOTYPE (#686): whether a file too big for [room] can play through a window instead. */
    fun roomForWindow(): Boolean = room() >= if (anacrolixWindow) {
        config.windowAheadBytes + config.windowBackBytes + config.windowSlackBytes
    } else {
        config.windowNeedBytes
    }

    /** PROTOTYPE (#686): the biggest torrent the picker should offer; any size once windows fit. */
    fun pickerRoom(): Long = if (roomForWindow()) Long.MAX_VALUE else room()

    /** The folder for one torrent's pieces, named by its info hash. */
    fun folderFor(infoHash: String): File = File(dir, infoHash.lowercase(Locale.ROOT))

    companion object {
        /** The torrent cache inside the app's [cacheDir]. */
        fun dirIn(cacheDir: File): File = File(cacheDir, "torrents")
    }
}
