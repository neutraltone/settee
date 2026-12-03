/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

/**
 * The torrent engine's limits, sized for a 1 GB Fire TV Stick.
 *
 * PROVISIONAL: every default below is a first guess, to be set by Stick measurements (#669) and
 * recorded with them in docs/PERFORMANCE.md ("Torrent engine"). Don't tune them on a fast phone.
 */
data class TorrentEngineConfig(
    /**
     * Roughly what libtorrent may hold in memory beyond its fixed cost: blocks waiting to be written
     * to disk and blocks queued to send. To be set by Stick measurements (#669).
     */
    val memoryCapBytes: Int = DEFAULT_MEMORY_CAP,
    /**
     * The biggest film that's kept whole; a bigger one is played through the window below. In the old
     * engine, which can't delete a piece, also the biggest that can play. To be set by Stick measurements (#669).
     */
    val pieceCacheCapBytes: Long = DEFAULT_PIECE_CACHE_CAP,
    /** Free space left alone for Fire OS and other apps. To be set by Stick measurements (#669). */
    val keepFreeBytes: Long = DEFAULT_KEEP_FREE,
    /**
     * Upload while playing, in bytes a second. Never 0: libtorrent reads 0 as no limit. To be set
     * by Stick measurements (#669).
     */
    val uploadRateCapBytesPerSecond: Int = DEFAULT_UPLOAD_CAP,
    /** Peer connections at once; each costs buffers and a socket. To be set by Stick measurements (#669). */
    val connectionsLimit: Int = 40,
    /** How long a torrent has to find people and its file list before it fails. */
    val startTimeoutMillis: Long = 60_000,
    /** Pieces after the read position given deadlines, so playback runs ahead of the reads. */
    val readAheadPieces: Int = 8,
    /** The first read-ahead piece's deadline; each later one gets this much more. */
    val deadlineStepMillis: Int = 500,
    /** How much of a film too big to keep whole is held (ADR 0014). */
    val window: TorrentWindow = TorrentWindow(),
) {
    init {
        require(memoryCapBytes > 0) { "The memory cap must be positive" }
        require(pieceCacheCapBytes > 0) { "The piece cache cap must be positive" }
        require(keepFreeBytes >= 0) { "The space kept free can't be negative" }
        // libtorrent's 0 is "unlimited", which is never what Settee wants.
        require(uploadRateCapBytesPerSecond > 0) { "Upload must be capped" }
        require(connectionsLimit > 0) { "At least one connection" }
        require(readAheadPieces > 0) { "At least one piece of read-ahead" }
    }

    companion object {
        const val KIB = 1024
        const val MIB = 1024 * KIB
        const val GIB = 1024 * MIB

        // Provisional, to be set by Stick measurements (#669).
        private const val DEFAULT_MEMORY_CAP = 32 * MIB
        private const val DEFAULT_PIECE_CACHE_CAP = 4L * GIB
        private const val DEFAULT_KEEP_FREE = 512L * MIB
        private const val DEFAULT_UPLOAD_CAP = 128 * KIB
    }
}

/**
 * What's held of a film too big to keep whole, around the play position (ADR 0014). Provisional, as above.
 */
data class TorrentWindow(
    /** How much is held after the play position. A film kept whole fetches this much before the rest too. */
    val aheadBytes: Long = DEFAULT_AHEAD,
    /** How much is held before it, for a short skip back. */
    val behindBytes: Long = DEFAULT_BEHIND,
    /** The part of what's ahead that's fetched before the rest. */
    val urgentBytes: Long = DEFAULT_URGENT,
    /** The least of each end of the file that's never deleted: the player's index is there. */
    val smallestEndBytes: Long = DEFAULT_END,
    /** The least room there must be beyond the window, for the ends and pieces still arriving. */
    val smallestSlackBytes: Long = DEFAULT_SLACK,
    /** How long a partly fetched piece goes without a write before it can be deleted. */
    val partialIdleMillis: Long = 60_000,
) {
    init {
        require(aheadBytes > 0) { "The window must reach past the play position" }
        require(behindBytes >= 0) { "The window behind can't be negative" }
        require(urgentBytes in 1..aheadBytes) { "What's fetched first must be part of what's ahead" }
        require(smallestEndBytes > 0) { "Some of each end must be kept" }
        require(smallestSlackBytes >= 0) { "The slack can't be negative" }
        require(partialIdleMillis > 0) { "A part must be left alone for a while" }
    }

    /** How much of each end of the file is never deleted. */
    fun endBytes(pieceLength: Long): Long = maxOf(pieceLength, smallestEndBytes)

    /** The room the window takes. Nothing is deleted until more than this is held. */
    fun space(pieceLength: Long): Long =
        aheadBytes + behindBytes + maxOf(smallestSlackBytes, 2 * endBytes(pieceLength) + 2 * pieceLength)

    private companion object {
        const val DEFAULT_AHEAD = 256L * TorrentEngineConfig.MIB
        const val DEFAULT_BEHIND = 128L * TorrentEngineConfig.MIB
        const val DEFAULT_URGENT = 16L * TorrentEngineConfig.MIB
        const val DEFAULT_END = 8L * TorrentEngineConfig.MIB
        const val DEFAULT_SLACK = 64L * TorrentEngineConfig.MIB
    }
}
