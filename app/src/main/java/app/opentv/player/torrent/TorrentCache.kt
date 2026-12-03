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
) {
    /** Deletes everything under [dir] and leaves it empty. Called once, at app start. */
    fun clearLeftovers() {
        dir.listFiles()?.forEach { it.deleteRecursively() }
        dir.mkdirs()
    }

    /** The room a torrent has right now, for deciding what can play. */
    fun space() = TorrentSpace(room(), config)

    /** How many bytes of pieces may be held right now: what's free, less what's kept free, up to the cap. */
    fun room(): Long {
        dir.mkdirs()
        val usable = freeBytes(dir) - config.keepFreeBytes
        return usable.coerceIn(0, config.pieceCacheCapBytes)
    }

    /** The folder for one torrent's pieces, named by its info hash. */
    fun folderFor(infoHash: String): File = File(dir, infoHash.lowercase(Locale.ROOT))

    companion object {
        /** The torrent cache inside the app's [cacheDir]. */
        fun dirIn(cacheDir: File): File = File(cacheDir, "torrents")
    }
}

/**
 * What can play in [room] bytes. A film plays if it fits, or if the room covers the window held around
 * the viewer, which is all that's kept of a bigger one (ADR 0014).
 */
data class TorrentSpace(val room: Long, private val config: TorrentEngineConfig) {
    /** Whether the whole film can be kept. */
    fun fits(fileSize: Long): Boolean = fileSize <= room

    fun plays(fileSize: Long, pieceLength: Long = UNKNOWN_PIECE_LENGTH): Boolean =
        fits(fileSize) || room >= config.window.space(pieceLength)

    /** The free space the box must have before a film plays. */
    fun freeNeeded(fileSize: Long, pieceLength: Long = UNKNOWN_PIECE_LENGTH): Long =
        minOf(fileSize, config.window.space(pieceLength)) + config.keepFreeBytes

    /**
     * The free space a film already playing needs: all of it if it's [keptWhole], even where the window alone
     * would need less, since which of the two was settled when it started.
     */
    fun freeNeededToPlay(fileSize: Long, pieceLength: Long, keptWhole: Boolean): Long =
        (if (keptWhole) fileSize else config.window.space(pieceLength)) + config.keepFreeBytes

    /** The free space that lets any film play, when its pieces are of a usual size. */
    val freeNeededForAny: Long get() = freeNeeded(Long.MAX_VALUE)

    private companion object {
        /** An add-on doesn't say; most are well under the size that would raise the space needed. */
        const val UNKNOWN_PIECE_LENGTH = 0L
    }
}
