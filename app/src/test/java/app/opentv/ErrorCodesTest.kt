/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import app.opentv.core.ErrorCode
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import java.io.File
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The app's error codes and the Code column of docs/ERRORS.md's tables are the same (#304). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class ErrorCodesTest {

    /** One row of an error table: its Code cell, and the strings its String key cell names. */
    private class Row(val codes: Set<String>, val keys: Set<String>, val line: String)

    private val rows: List<Row> by lazy {
        val found = mutableListOf<Row>()
        var header: List<String>? = null
        File("../docs/ERRORS.md").readLines().forEach { line ->
            if (!line.startsWith("|")) {
                header = null
                return@forEach
            }
            val cells = line.trim().trim('|').split('|').map { it.trim() }
            val columns = header
            when {
                columns == null -> header = cells
                cells.all { cell -> cell.all { it == '-' } } -> Unit
                "Code" in columns -> found += Row(
                    Regex("[A-Z][0-9]+").findAll(cells[columns.indexOf("Code")]).map { it.value }.toSet(),
                    keysIn(cells[columns.indexOf("String key")]),
                    line,
                )
            }
        }
        found
    }

    /** The strings [cell] names. `x_tv` / `_device` stands for both. */
    private fun keysIn(cell: String): Set<String> {
        val keys = mutableListOf<String>()
        Regex("`([a-z0-9_]+)`").findAll(cell).map { it.groupValues[1] }.forEach { key ->
            keys += if (key == "_device") keys.last().removeSuffix("_tv") + key else key
        }
        // A hint added to other sentences, with no problem of its own.
        return keys.toSet() - "playback_try_other_quality"
    }

    private val resources = ApplicationProvider.getApplicationContext<Application>().resources

    private val codeByKey = ErrorCode.entries.flatMap { code ->
        code.sentences.map { resources.getResourceEntryName(it) to code.name }
    }

    @Test
    fun `every code is in docs ERRORS md, and every code there is the app's`() {
        assertThat(rows.flatMap { it.codes }.toSet()).containsExactlyElementsIn(ErrorCode.entries.map { it.name })
    }

    @Test
    fun `each row gives the codes of the strings it names`() {
        val codes = codeByKey.toMap()
        rows.filter { it.keys.isNotEmpty() }.forEach { row ->
            val expected = row.keys.mapNotNull { codes[it] }.toSet()
            assertWithMessage(row.line).that(row.codes).isEqualTo(expected)
            if (row.codes.isNotEmpty()) {
                assertWithMessage("strings with no code in ${row.line}").that(row.keys - codes.keys).isEmpty()
            }
        }
    }

    @Test
    fun `every string with a code is in docs ERRORS md`() {
        assertThat(codeByKey.map { it.first } - rows.flatMap { it.keys }.toSet()).isEmpty()
    }

    @Test
    fun `a string has one code`() {
        assertThat(codeByKey.map { it.first }).containsNoDuplicates()
    }
}
