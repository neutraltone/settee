/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import com.google.common.truth.Truth.assertThat
import java.io.File
import org.junit.Test

/**
 * The torrent library's licences ship with the app (ADR 0014), and name the versions it's built from, the
 * way [FfmpegNoticeTest] holds FFmpeg to its notice.
 */
class TorrentNoticeTest {

    private val licences = File("src/main/assets/licences")

    /** The modules torrent-licences.txt names, each line `module version`. */
    private val named = Regex("""^((?:[a-z0-9-]+\.)+[a-z]+/\S+ v\S+)$""", RegexOption.MULTILINE)
        .findAll(File(licences, "torrent-licences.txt").readText())
        .map { it.groupValues[1] }.toList()

    private val goMod = File("../torrentlib/go.mod").readText()

    @Test
    fun `every library named is at the version go-mod pins`() {
        assertThat(named).contains("github.com/anacrolix/torrent v1.64.0")
        assertThat(named.filterNot { it in goMod }).isEmpty()
    }

    @Test
    fun `every one of anacrolix's own libraries go-mod pins is named, but the two Settee's build leaves out`() {
        val pinned = Regex("""github\.com/anacrolix/\S+ v\S+""").findAll(goMod).map { it.value }.toList()

        assertThat(pinned.filterNot { it in named }.map { it.substringBefore(' ') })
            .containsExactly("github.com/anacrolix/go-libutp", "github.com/anacrolix/mmsg")
    }

    @Test
    fun `the notice names the version of anacrolix that's built`() {
        val version = Regex("""anacrolix/torrent (v\S+)""").find(goMod)!!.groupValues[1]

        assertThat(File(licences, "TORRENT.md").readText()).contains("github.com/anacrolix/torrent) $version ")
    }
}
