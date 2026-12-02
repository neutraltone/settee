/*
 * This file is part of OpenTV.
 * Copyright (C) 2026 The OpenTV Contributors
 * Licensed under the GNU General Public License v3.0 or later.
 */
package app.opentv

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Typeface
import android.text.Spanned
import android.text.style.StyleSpan
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.common.util.UnstableApi
import androidx.media3.ui.SubtitleView
import androidx.test.core.app.ApplicationProvider
import app.opentv.player.DownloadedSubtitleCues
import app.opentv.ui.player.useViewerStyle
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// Robolectric: the SRT's styling is read with Android's Html, and the lines are drawn to see where they land.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@OptIn(UnstableApi::class)
class DownloadedSubtitleCuesTest {

    private val cues = DownloadedSubtitleCues.parse(
        """
        1
        00:00:01,000 --> 00:00:02,000
        Hello

        2
        00:00:05,000 --> 00:00:06,500
        <i>Goodbye</i>
        """.trimIndent(),
    )

    private fun shown(positionMillis: Long, offsetMillis: Long = 0) = cues.textAt(positionMillis, offsetMillis)

    @Test
    fun `a line shows from its start to its end`() {
        assertThat(shown(900)).isEmpty()
        assertThat(shown(1_500)).containsExactly("Hello")
        assertThat(shown(2_100)).isEmpty()
        assertThat(shown(5_200)).containsExactly("Goodbye")
    }

    @Test
    fun `a positive offset shows every line later`() {
        assertThat(shown(1_100, offsetMillis = 300)).isEmpty()
        assertThat(shown(2_200, offsetMillis = 300)).containsExactly("Hello")
    }

    @Test
    fun `a negative offset shows every line earlier`() {
        assertThat(shown(600, offsetMillis = -500)).containsExactly("Hello")
        assertThat(shown(1_700, offsetMillis = -500)).isEmpty()
    }

    @Test
    fun `a file that isn't SRT shows nothing rather than failing`() {
        assertThat(DownloadedSubtitleCues.parse("not a subtitle").at(1_000, 0)).isEmpty()
    }

    @Test
    fun `two entries showing at once are drawn one under the other`() {
        assertThat(rowsDrawn(together("HHHHHH", "EEEEEE").at(1_500, 0))).isEqualTo(2)
    }

    @Test
    fun `an entry starting before the last has ended goes under it, and stays when it goes`() {
        assertThat(overlapping.textAt(1_500)).containsExactly("HHHHHH")
        assertThat(overlapping.textAt(2_500)).containsExactly("HHHHHH\nEEEEEE")
        assertThat(rowsDrawn(overlapping.at(2_500, 0))).isEqualTo(2)
        assertThat(overlapping.textAt(3_500)).containsExactly("EEEEEE")
    }

    @Test
    fun `Timing moves entries that overlap together`() {
        assertThat(overlapping.textAt(2_500, offsetMillis = 1_000)).containsExactly("HHHHHH")
        assertThat(overlapping.textAt(3_500, offsetMillis = 1_000)).containsExactly("HHHHHH\nEEEEEE")
    }

    @Test
    fun `the entry that started first is on top, wherever it is in the file`() {
        val cues = parse("00:00:02,000 --> 00:00:04,000" to "Second", "00:00:01,000 --> 00:00:03,000" to "First")
        assertThat(cues.textAt(2_500)).containsExactly("First\nSecond")
    }

    @Test
    fun `an entry with nothing to read takes up no row`() {
        assertThat(together("Speech", "<i></i>").textAt(1_500)).containsExactly("Speech")
        assertThat(together("{\\an2}", "Speech").textAt(1_500)).containsExactly("Speech")
        assertThat(together("<i> </i>").at(1_500, 0)).isEmpty()
    }

    @Test
    fun `an entry keeps its italics under another, and they stop where it does`() {
        assertThat(italicsIn(together("Plain", "<i>Slanted</i>"))).containsExactly("Slanted")
        assertThat(italicsIn(together("<i>Slanted</i>", "Plain"))).containsExactly("Slanted")
    }

    @Test
    fun `entries for the top and the bottom of the picture stay apart`() {
        val both = together("{\\an8}HHHHHH", "EEEEEE")
        assertThat(both.textAt(1_500)).containsExactly("HHHHHH", "EEEEEE")
        val (top, bottom) = rowTops(both.at(1_500, 0))
        assertThat(top).isLessThan(HEIGHT / 2)
        assertThat(bottom).isGreaterThan(HEIGHT / 2)
    }

    @Test
    fun `two entries for the top of the picture are drawn there one under the other`() {
        val rows = rowTops(together("{\\an8}HHHHHH", "{\\an8}EEEEEE").at(1_500, 0))
        assertThat(rows).hasSize(2)
        assertThat(rows.max()).isLessThan(HEIGHT / 2)
    }

    @Test
    fun `an entry placed bottom centre goes under one placed there by having no place`() {
        assertThat(rowsDrawn(together("HHHHHH", "{\\an2}EEEEEE").at(1_500, 0))).isEqualTo(2)
    }

    private val overlapping
        get() = parse("00:00:01,000 --> 00:00:03,000" to "HHHHHH", "00:00:02,000 --> 00:00:04,000" to "EEEEEE")

    /** Entries all showing from the first second to the second. */
    private fun together(vararg texts: String) =
        parse(*texts.map { "00:00:01,000 --> 00:00:02,000" to it }.toTypedArray())

    private fun parse(vararg entries: Pair<String, String>) = DownloadedSubtitleCues.parse(
        entries.withIndex().joinToString("\n") { (i, entry) -> "${i + 1}\n${entry.first}\n${entry.second}\n" },
    )

    private fun DownloadedSubtitleCues.textAt(positionMillis: Long, offsetMillis: Long = 0) =
        at(positionMillis, offsetMillis).map { it.text.toString() }

    private fun italicsIn(cues: DownloadedSubtitleCues): List<String> {
        val text = cues.at(1_500, 0).single().text as Spanned
        return text.getSpans(0, text.length, StyleSpan::class.java).filter { it.style == Typeface.ITALIC }
            .map { text.substring(text.getSpanStart(it), text.getSpanEnd(it)) }
    }

    /** How many rows of text [cues] come out as, drawn as the player draws them: overlapping lines make one. */
    private fun rowsDrawn(cues: List<Cue>) = rowTops(cues).size

    /** Where each row of text starts, from the top. */
    private fun rowTops(cues: List<Cue>): List<Int> {
        val view = SubtitleView(ApplicationProvider.getApplicationContext()).apply {
            useViewerStyle()
            setCues(cues)
        }
        view.measure(exactly(WIDTH), exactly(HEIGHT))
        view.layout(0, 0, WIDTH, HEIGHT)
        val picture = Bitmap.createBitmap(WIDTH, HEIGHT, Bitmap.Config.ARGB_8888)
        view.draw(Canvas(picture))
        // Light text on a dark box, so a row of pixels with light in it is text.
        val inked = (0 until HEIGHT).map { y -> (0 until WIDTH).any { x -> Color.red(picture.getPixel(x, y)) > LIGHT } }
        return (1 until HEIGHT).filter { inked[it] && !inked[it - 1] }
    }

    private fun exactly(size: Int) = View.MeasureSpec.makeMeasureSpec(size, View.MeasureSpec.EXACTLY)

    private companion object {
        const val WIDTH = 1920
        const val HEIGHT = 1080
        const val LIGHT = 128
    }
}
