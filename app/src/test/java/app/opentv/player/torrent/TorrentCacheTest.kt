/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.player.torrent

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class TorrentCacheTest {
    @get:Rule val temp = TemporaryFolder()

    private val mib = 1024L * 1024
    private val gib = 1024 * mib
    private val config = TorrentEngineConfig(pieceCacheCapBytes = 4 * gib, keepFreeBytes = gib / 2)

    private fun cache(freeBytes: Long = 100 * gib) = TorrentCache(
        dir = File(temp.root, "torrents"),
        config = config,
        freeBytes = { freeBytes },
    )

    @Test
    fun `a leftover cache from a crash is cleared, leaving an empty folder`() {
        val dir = File(temp.root, "torrents")
        File(dir, "abc/Film/film.mkv").apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(1024))
        }
        File(dir, "loose.part").writeBytes(ByteArray(10))

        cache().clearLeftovers()

        assertThat(dir.isDirectory).isTrue()
        assertThat(dir.list()).isEmpty()
    }

    @Test
    fun `clearing with no cache yet does nothing wrong`() {
        cache().clearLeftovers()

        assertThat(File(temp.root, "torrents").list()).isEmpty()
    }

    @Test
    fun `clearing leaves the rest of the app's cache alone`() {
        val images = File(temp.root, "image_cache/poster").apply {
            parentFile!!.mkdirs()
            writeBytes(ByteArray(10))
        }

        cache().clearLeftovers()

        assertThat(images.exists()).isTrue()
    }

    @Test
    fun `a file that fits under the cap with room to spare has room`() {
        assertThat(cache(freeBytes = 10 * gib).space().fits(2 * gib)).isTrue()
    }

    @Test
    fun `a file bigger than the cache cap has no room, however much space is free`() {
        assertThat(cache(freeBytes = 100 * gib).space().fits(5 * gib)).isFalse()
    }

    @Test
    fun `a file that would eat into the space kept free for the system has no room`() {
        // 2 GiB free, half a GiB kept back: 1.5 GiB is usable.
        assertThat(cache(freeBytes = 2 * gib).space().fits(gib + gib / 2)).isTrue()
        assertThat(cache(freeBytes = 2 * gib).space().fits(gib + gib / 2 + 1)).isFalse()
    }

    @Test
    fun `less free space than the amount kept back leaves room for nothing`() {
        assertThat(cache(freeBytes = gib / 4).space().fits(1)).isFalse()
    }

    @Test
    fun `the room a torrent has is the free space less what's kept back, up to the cache cap`() {
        assertThat(cache(freeBytes = 3 * gib).room()).isEqualTo(gib * 5 / 2)
        assertThat(cache(freeBytes = 100 * gib).room()).isEqualTo(4 * gib)
        assertThat(cache(freeBytes = gib / 4).room()).isEqualTo(0)
    }

    @Test
    fun `a film that fits plays, even when the room is smaller than the window's space`() {
        // 300 MiB of room, with 448 MiB needed for the window.
        val space = cache(freeBytes = gib / 2 + 300 * mib).space()

        assertThat(space.plays(300 * mib)).isTrue()
        assertThat(space.fits(300 * mib)).isTrue()
        assertThat(space.plays(300 * mib + 1)).isFalse()
    }

    @Test
    fun `a film bigger than the room plays only once the room covers the window's space`() {
        assertThat(cache(freeBytes = gib / 2 + 448 * mib - 1).space().plays(10 * gib)).isFalse()

        val space = cache(freeBytes = gib / 2 + 448 * mib).space()
        assertThat(space.plays(10 * gib)).isTrue()
        assertThat(space.fits(10 * gib)).isFalse()
    }

    @Test
    fun `a film over the cache cap plays, but isn't kept whole`() {
        val space = cache(freeBytes = 100 * gib).space()

        assertThat(space.plays(5 * gib)).isTrue()
        assertThat(space.fits(5 * gib)).isFalse()
    }

    @Test
    fun `pieces up to 16 MiB need no more than the window's 448 MiB, and 64 MiB pieces need 640`() {
        val space = cache(freeBytes = gib / 2 + 448 * mib).space()
        assertThat(space.plays(10 * gib, pieceLength = 16 * mib)).isTrue()
        assertThat(space.plays(10 * gib, pieceLength = 64 * mib)).isFalse()

        assertThat(cache(freeBytes = gib / 2 + 640 * mib - 1).space().plays(10 * gib, 64 * mib)).isFalse()
        assertThat(cache(freeBytes = gib / 2 + 640 * mib).space().plays(10 * gib, 64 * mib)).isTrue()
    }

    @Test
    fun `the free space a film needs is its own size or the window's, whichever is smaller, and what's kept free`() {
        val space = cache().space()

        assertThat(space.freeNeeded(10 * gib)).isEqualTo(960 * mib)
        assertThat(space.freeNeeded(10 * gib, pieceLength = 64 * mib)).isEqualTo(1152 * mib)
        assertThat(space.freeNeeded(200 * mib)).isEqualTo(712 * mib)
    }

    @Test
    fun `once a film is playing, the free space it needs is its own size if kept whole, and the window's if not`() {
        val space = cache().space()

        assertThat(space.freeNeededToPlay(gib, pieceLength = 0, keptWhole = true)).isEqualTo(1536 * mib)
        assertThat(space.freeNeededToPlay(10 * gib, pieceLength = 0, keptWhole = false)).isEqualTo(960 * mib)
        assertThat(space.freeNeededToPlay(10 * gib, pieceLength = 64 * mib, keptWhole = false)).isEqualTo(1152 * mib)
    }

    @Test
    fun `each torrent's pieces go in their own folder inside the cache`() {
        val folder = cache().folderFor("0123456789ABCDEF0123456789ABCDEF01234567")

        assertThat(folder.parentFile).isEqualTo(File(temp.root, "torrents"))
        assertThat(folder.name).isEqualTo("0123456789abcdef0123456789abcdef01234567")
    }
}
