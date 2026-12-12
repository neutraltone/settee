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

    private companion object {
        const val MAPPING_ID = "0b5b5f2a-8c1e-4f5e-9d3a-2a7f1c9e4b6d"
    }
}
