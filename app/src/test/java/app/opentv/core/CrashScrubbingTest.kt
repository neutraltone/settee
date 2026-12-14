/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv.core

import com.google.common.truth.Truth.assertThat
import io.sentry.SentryEvent
import io.sentry.protocol.DebugImage
import io.sentry.protocol.DebugMeta
import io.sentry.protocol.SentryThread
import org.junit.Test

/**
 * The parts of the allow-list [CrashReportsTest] can't reach through a real crash: the build id a
 * release's APK carries (#577) exists only in a minified build, which unit tests never run.
 */
class CrashScrubbingTest {

    @Test
    fun `a report keeps the id of its release's R8 mapping, and no other debug image`() {
        val event = SentryEvent().apply {
            debugMeta = DebugMeta().apply {
                images = listOf(
                    DebugImage().apply {
                        type = DebugImage.PROGUARD
                        uuid = MAPPING_ID
                        codeFile = "/data/app/uk.neutraltone.settee/base.apk"
                    },
                    DebugImage().apply {
                        type = DebugImage.JVM
                        debugId = "source-bundle"
                    },
                )
            }
        }

        val images = CrashScrubbing.event(event, installId = null, screen = null).debugMeta?.images

        assertThat(images).hasSize(1)
        assertThat(images!!.single().type).isEqualTo(DebugImage.PROGUARD)
        assertThat(images.single().uuid).isEqualTo(MAPPING_ID)
        assertThat(images.single().codeFile).isNull()
    }

    @Test
    fun `a report from a build without a mapping has no debug images at all`() {
        val event = SentryEvent().apply {
            debugMeta = DebugMeta().apply { images = listOf(DebugImage().apply { type = DebugImage.JVM }) }
        }

        assertThat(CrashScrubbing.event(event, installId = null, screen = null).debugMeta).isNull()
    }

    @Test
    fun `a return from a player's page, busy and since-start tags pass, and no other new tag does`() {
        val event = SentryEvent().apply {
            setTag("journey", "back-from-player")
            setTag("page", "returned")
            setTag("busy", "refresh,guide")
            setTag("since-start-s", "120")
            setTag("title", "The Quiet Road")
            setTag("series-id", "7")
        }

        val tags = CrashScrubbing.event(event, installId = null, screen = null).tags

        assertThat(tags).containsExactly(
            "journey",
            "back-from-player",
            "page",
            "returned",
            "busy",
            "refresh,guide",
            "since-start-s",
            "120",
        )
    }

    @Test
    fun `a slow return's thread samples keep their summary tags and fixed thread names, and no other name`() {
        val event = SentryEvent().apply {
            setTag("journey", "back-from-player")
            setTag("db-3s", "writer:3,sql:1")
            setTag("db-10s", "idle:4")
            setTag("db-5s", "writer:1")
            threads = listOf(
                "db-3s arch_disk_io_0 writer",
                "db-10s main idle",
                "db-3s thread other",
                "OkHttp https://example.com/get.php",
                "db-3s The Quiet Road writer",
            ).map { thread -> SentryThread().apply { name = thread } }
        }

        val scrubbed = CrashScrubbing.event(event, installId = null, screen = null)

        assertThat(scrubbed.tags).containsExactly(
            "journey",
            "back-from-player",
            "db-3s",
            "writer:3,sql:1",
            "db-10s",
            "idle:4",
        )
        assertThat(scrubbed.threads!!.map { it.name })
            .containsExactly("db-3s arch_disk_io_0 writer", "db-10s main idle", "db-3s thread other", null, null)
            .inOrder()
    }

    @Test
    fun `a slow cold start's thread samples keep their summary tags, thread names and statements`() {
        val event = SentryEvent().apply {
            setTag("journey", "cold-start")
            setTag("db-6s", "sql:1")
            setTag("db-20s", "writer:2")
            setTag("db-60s", "idle:4")
            setTag("db-7s", "writer:1")
            threads = listOf(
                "db-6s arch_disk_io_0 sql",
                "db-20s main other",
                "db-60s thread idle",
                "db-7s arch_disk_io_0 sql",
            ).map { thread -> SentryThread().apply { name = thread } }
            contexts[CrashScrubbing.STATEMENTS_CONTEXT] = mapOf(
                "db-6s arch_disk_io_0 sql" to "SELECT * FROM channels WHERE source = ?",
                "db-7s arch_disk_io_0 sql" to "SELECT * FROM movies WHERE source = ?",
            )
        }

        val scrubbed = CrashScrubbing.event(event, installId = null, screen = null)

        assertThat(scrubbed.tags).containsExactly(
            "journey",
            "cold-start",
            "db-6s",
            "sql:1",
            "db-20s",
            "writer:2",
            "db-60s",
            "idle:4",
        )
        assertThat(scrubbed.threads!!.map { it.name })
            .containsExactly("db-6s arch_disk_io_0 sql", "db-20s main other", "db-60s thread idle", null)
            .inOrder()
        assertThat(scrubbed.contexts[CrashScrubbing.STATEMENTS_CONTEXT])
            .isEqualTo(mapOf("db-6s arch_disk_io_0 sql" to "SELECT * FROM channels WHERE source = ?"))
    }

    @Test
    fun `a sampled thread's statement passes as statement text, and nothing else in that field does`() {
        val event = SentryEvent().apply {
            setTag("journey", "back-from-player")
            contexts[CrashScrubbing.STATEMENTS_CONTEXT] = mapOf(
                "db-3s arch_disk_io_0 sql" to "SELECT * FROM channels WHERE source = ? AND streamId = ?",
                "db-10s arch_disk_io_1 connection" to
                    "SELECT id FROM movies WHERE url = 'http://u:p@panel.example.com/movie/u/p/7.mkv'",
                "db-3s arch_disk_io_2 sql" to "The Quiet Road",
                "db-3s arch_disk_io_3 sql" to "00:1A:79:00:00:01",
                "db-3s arch_disk_io_5 sql" to "Select Few: Live at the Roundhouse",
                "db-3s arch_disk_io_6 sql" to "UPDATE: The Quiet Road, Season 2",
                "db-3s arch_disk_io_7 sql" to "DELETED SCENES",
                "db-3s arch_disk_io_8 sql" to "END OF DAYS",
                "OkHttp https://example.com/get.php" to "SELECT 1",
                "db-3s arch_disk_io_4 sql" to 42,
            )
            contexts["title"] = mapOf("db-3s arch_disk_io_0 sql" to "SELECT 1")
        }

        val scrubbed = CrashScrubbing.event(event, installId = null, screen = null)

        assertThat(scrubbed.contexts[CrashScrubbing.STATEMENTS_CONTEXT]).isEqualTo(
            mapOf(
                "db-3s arch_disk_io_0 sql" to "SELECT * FROM channels WHERE source = ? AND streamId = ?",
                "db-10s arch_disk_io_1 connection" to "SELECT id FROM movies WHERE url = 'http:///movie/*/*/7.mkv'",
            ),
        )
        assertThat(scrubbed.contexts["title"]).isNull()
    }

    @Test
    fun `a statements field with no statement in it is dropped whole`() {
        val event = SentryEvent().apply {
            contexts[CrashScrubbing.STATEMENTS_CONTEXT] = mapOf("db-3s arch_disk_io_2 sql" to "The Quiet Road")
        }

        val scrubbed = CrashScrubbing.event(event, installId = null, screen = null)

        assertThat(scrubbed.contexts[CrashScrubbing.STATEMENTS_CONTEXT]).isNull()
    }

    private companion object {
        const val MAPPING_ID = "0b5b5f2a-8c1e-4f5e-9d3a-2a7f1c9e4b6d"
    }
}
