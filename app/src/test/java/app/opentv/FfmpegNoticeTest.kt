/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import com.google.common.truth.Truth.assertThat
import java.io.File
import java.security.MessageDigest
import org.junit.Test

/**
 * FFmpeg's audio decoder ships exactly as Jellyfin published it, under the LGPL (#685), and FFMPEG.md
 * says which build that is and where its source is. A Media3 bump that brings a new AAR has to update the
 * notice with it, the way [FontFilesTest] holds the fonts to theirs.
 */
class FfmpegNoticeTest {

    private val licences = File("src/main/assets/licences")
    private val notice = File(licences, "FFMPEG.md").readText()

    /** The artifact and its SHA-256, from FFMPEG.md's table row. */
    private val row =
        Regex(
            """^\| `org\.jellyfin\.media3:media3-ffmpeg-decoder:([^`]+)` \|.*\| `([0-9a-f]{64})` \|$""",
            RegexOption.MULTILINE,
        )

    @Test
    fun `the notice names the AAR the app is built with, and its hash`() {
        val (version, hash) = row.find(notice)!!.destructured
        val aar = File(System.getProperty("settee.ffmpegAarDir")!!).listFiles().orEmpty().single()

        assertThat(aar.name).isEqualTo("media3-ffmpeg-decoder-$version.aar")
        assertThat(sha256(aar)).isEqualTo(hash)
    }

    @Test
    fun `the FFmpeg decoder is Jellyfin's build of the Media3 version the app plays with`() {
        // A version catalog can't join a ref to a suffix, so the two entries are kept in step by this test.
        val catalog = File("../gradle/libs.versions.toml").readText()
        fun version(name: String) =
            Regex("""^$name = "([^"]+)"""", RegexOption.MULTILINE).find(catalog)!!.groupValues[1]

        assertThat(version("media3-ffmpeg")).startsWith(version("media3") + "+")
    }

    @Test
    fun `the LGPL ships beside it`() {
        assertThat(File(licences, "ffmpeg-LGPL-2.1.txt").readText()).contains("GNU LESSER GENERAL PUBLIC LICENSE")
    }

    private fun sha256(file: File): String =
        MessageDigest.getInstance("SHA-256").digest(file.readBytes()).joinToString("") { "%02x".format(it) }
}
