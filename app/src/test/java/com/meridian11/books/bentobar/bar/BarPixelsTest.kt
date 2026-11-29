package com.meridian11.books.bentobar.bar

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class BarPixelsTest {
    private val w = 54
    private val h = 26

    /**
     * A clock-sized box: [bg] per row, with digit-like bars of [ink] in rows 6..19. Each bar has a
     * solid core and one column of half-blended edge on both sides, as anti-aliased text has.
     */
    private fun box(ink: Int, bg: (row: Int) -> Int): IntArray {
        val px = IntArray(w * h) { bg(it / w) }
        for (y in 6..19) for (bar in 0 until 5) {
            val x = 4 + bar * 10
            px[y * w + x] = blend(ink, bg(y))
            for (dx in 1..3) px[y * w + x + dx] = ink
            px[y * w + x + 4] = blend(ink, bg(y))
        }
        return px
    }

    private fun blend(a: Int, b: Int): Int {
        fun ch(shift: Int) = (((a ushr shift) and 0xFF) + ((b ushr shift) and 0xFF)) / 2
        return (ch(24) shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }

    private fun rgb(c: Color?) = c!!.toArgb() and 0xFFFFFF

    @Test fun seeThroughBarReadsItsGlyphs() {
        val c = BarPixels.colors(box(WHITE) { 0 }, w)!!
        assertEquals(0xFFFFFF, rgb(c.text))
        assertNull(c.background)
    }

    @Test fun blackBarReadsWhiteTextNotGray() {
        val c = BarPixels.colors(box(WHITE) { BLACK }, w)!!
        assertEquals(0x000000, rgb(c.background))
        // The blended edges used to be averaged in: #EFEFEF beside the system's white on a device.
        assertEquals(0xFFFFFF, rgb(c.text))
    }

    @Test fun lightBarReadsDarkText() {
        val c = BarPixels.colors(box(0xFF1F1F1F.toInt()) { WHITE }, w)!!
        assertEquals(0xFFFFFF, rgb(c.background))
        assertEquals(0x1F1F1F, rgb(c.text))
    }

    /** No single background colour is as common as the digits' solid white: the edge of the box still says which is which. */
    @Test fun gradedBackgroundIsNotTakenForTheText() {
        val c = BarPixels.colors(box(WHITE) { row -> (0xFF shl 24) or ((row * 9) shl 16) or ((row * 9) shl 8) or (row * 9) }, w)!!
        assertTrue("background is dark", Contrast.ratio(Color.White, c.background!!) > 4.5f)
        assertEquals(0xFFFFFF, rgb(c.text))
    }

    @Test fun emptyBoxHasABackgroundAndNoText() {
        val c = BarPixels.colors(IntArray(w * h) { BLACK }, w)!!
        assertNull(c.text)
        assertNotNull(c.background)
    }

    /** A light bar's dark glyphs are translucent black (about 60%) on a clear bar: they still read as dark text. */
    @Test fun translucentDarkGlyphsReadAsDarkText() {
        val c = BarPixels.colors(box(0x99000000.toInt()) { 0 }, w)!!
        assertEquals(0x000000, rgb(c.text))
        assertNull(c.background)
        assertTrue(Contrast.resolve(c.text!!, null).let { !it.barDark })
    }

    /** Caught while the bar fades in: nothing is opaque yet, so there is no reading (the last one is kept). */
    @Test fun fadingBarIsNoReading() {
        assertNull(BarPixels.colors(box(0x80FFFFFF.toInt()) { 0x40000000 }, w))
        assertNull(BarPixels.colors(IntArray(0), w))
    }

    @Test fun medianLuminanceAndHysteresisPreventBorderlineFlicker() {
        // 20 dark pixels -> light text (dark bar)
        val darkPx = IntArray(20) { 0xFF101010.toInt() }
        assertEquals(0xFFFFFF, rgb(BarPixels.fromStripPixels(darkPx, wasLight = true)!!.text))
        // 20 light pixels -> dark text (light bar)
        val lightPx = IntArray(20) { 0xFFF2F2F2.toInt() }
        assertEquals(Contrast.DARK_TEXT.toArgb() and 0xFFFFFF, rgb(BarPixels.fromStripPixels(lightPx, wasLight = false)!!.text))
        // Borderline gray (luminance ~0.50, inside 0.46..0.54 dead-band) preserves previous state
        val midPx = IntArray(20) { 0xFF808080.toInt() }
        assertEquals(Contrast.DARK_TEXT.toArgb() and 0xFFFFFF, rgb(BarPixels.fromStripPixels(midPx, wasLight = true)!!.text))
        assertEquals(0xFFFFFF, rgb(BarPixels.fromStripPixels(midPx, wasLight = false)!!.text))
        // Outliers don't sway the median (3 bright icons among 17 dark pixels stays dark)
        val mixed = IntArray(20) { if (it < 3) WHITE else BLACK }
        assertEquals(0xFFFFFF, rgb(BarPixels.fromStripPixels(mixed, wasLight = true)!!.text))
        // 20 sample X coordinates stay in bounds and split left/right of center
        val xs = BarPixels.stripSampleXs(1080)
        assertEquals(20, xs.size)
        assertTrue(xs.all { it in 0 until 1080 })
        assertTrue(xs[9] < 540 && xs[10] > 540)
    }

    private companion object {
        const val WHITE = 0xFFFFFFFF.toInt()
        const val BLACK = 0xFF000000.toInt()
    }
}
