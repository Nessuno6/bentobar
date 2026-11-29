package com.meridian11.books.bentobar.bar

import androidx.compose.ui.graphics.Color

/**
 * The status bar's colours, worked out from the pixels of its own window around the clock. No
 * Android types, so the cases the devices showed (a see-through bar, a black one, a bar caught
 * while it fades) are unit-tested.
 */
object BarPixels {
    /** Fewer opaque pixels than this is no reading: an empty box, or a bar caught while it fades in. */
    private const val MIN_OPAQUE = 12
    private const val OPAQUE_ALPHA = 230
    /** A translucent glyph's alpha at least (a light bar's dark icons are black at about 60%, alpha 153). */
    private const val INK_ALPHA = 96
    /** Below this alpha a pixel is the bar's clear background. */
    private const val CLEAR_ALPHA = 16
    /** Summed channel difference from the background below which nothing in the box counts as text. */
    private const val MIN_TEXT_DISTANCE = 60

    /** Number of pixels sampled along the status bar strip (10 left + 10 right of notch/center). */
    const val STRIP_SAMPLES = 20
    /** Hysteresis thresholds on Rec. 709 luminance (0..1) so borderline wallpapers don't flicker. */
    const val DARK_BELOW = 0.46f
    const val LIGHT_ABOVE = 0.54f

    /** Rec. 709 perceived luminance (0..1) of an ARGB pixel. */
    fun luminance(argb: Int): Float {
        val r = (argb shr 16) and 0xFF
        val g = (argb shr 8) and 0xFF
        val b = argb and 0xFF
        return (0.2126f * r + 0.7152f * g + 0.0722f * b) / 255f
    }

    /** Median luminance of [pixels], or null if empty. */
    fun medianLuminance(pixels: IntArray): Float? {
        if (pixels.isEmpty()) return null
        val lums = FloatArray(pixels.size) { luminance(pixels[it]) }
        lums.sort()
        val mid = lums.size / 2
        return if (lums.size % 2 == 1) lums[mid] else (lums[mid - 1] + lums[mid]) / 2f
    }

    /**
     * Hysteresis decision: below [DARK_BELOW] is a dark bar (light text), above [LIGHT_ABOVE] is a
     * light bar (dark text); inside the dead-band the previous [wasLight] state is kept.
     */
    fun isLightBar(luminance: Float, wasLight: Boolean?): Boolean = when {
        luminance < DARK_BELOW -> false
        luminance > LIGHT_ABOVE -> true
        else -> wasLight ?: (luminance >= 0.50f)
    }

    /**
     * Picks [count] X coordinates evenly along the status bar strip, split to the left and right of
     * the cutout (or screen center when there is no cutout).
     */
    fun stripSampleXs(
        width: Int,
        cutoutLeft: Int? = null,
        cutoutRight: Int? = null,
        count: Int = STRIP_SAMPLES,
    ): IntArray {
        if (width <= 0 || count <= 0) return IntArray(0)
        val margin = (width * 0.04f).toInt().coerceIn(2, (width / 6).coerceAtLeast(2))
        val cLeft = (cutoutLeft ?: (width / 2 - width / 16)).coerceIn(margin + 1, width - margin - 1)
        val cRight = (cutoutRight ?: (width / 2 + width / 16)).coerceIn(cLeft, width - margin - 1)
        val half = count / 2
        val rightCount = count - half
        val out = IntArray(count)
        val lSpan = (cLeft - margin).coerceAtLeast(1)
        for (i in 0 until half) {
            out[i] = (margin + (lSpan * (i + 0.5f) / half).toInt()).coerceIn(0, width - 1)
        }
        val rSpan = ((width - margin) - cRight).coerceAtLeast(1)
        for (i in 0 until rightCount) {
            out[half + i] = (cRight + (rSpan * (i + 0.5f) / rightCount).toInt()).coerceIn(0, width - 1)
        }
        return out
    }

    /**
     * Converts 20 sampled strip pixels + previous [wasLight] state into [BarColors] using median luminance + hysteresis.
     * Leaves [BarColors.background] null so [Contrast.resolve] preserves the hysteresis decision without
     * overriding borderline mid-gray wallpapers.
     */
    fun fromStripPixels(pixels: IntArray, wasLight: Boolean?): BarColors? {
        val med = medianLuminance(pixels) ?: return null
        val light = isLightBar(med, wasLight)
        val text = if (light) Contrast.DARK_TEXT else Color.White
        return BarColors(text = text, background = null)
    }

    /**
     * The text colour and, when the bar is opaque there, the bar's own colour, from the ARGB pixels
     * [px] of a box [width] wide (rows top to bottom). Null when the box holds nothing readable.
     *
     * A see-through bar has only its glyphs opaque, so they are the text colour. On an opaque bar
     * the background is the commonest colour along the box's edge, where a text box has no ink
     * (the commonest colour anywhere could be the solid inside of the digits when the background is
     * a gradient), and the text is the colour of the glyphs' cores: their edges blend into the
     * background, and averaging them in drew the strip a shade grayer than the system's clock
     * (#EFEFEF beside white on a black bar).
     */
    fun colors(px: IntArray, width: Int): BarColors? {
        if (width <= 0 || px.isEmpty()) return null
        val height = px.size / width
        val opaque = px.filter { (it ushr 24) >= OPAQUE_ALPHA }
        if (opaque.size < MIN_OPAQUE) return translucentInk(px)
        if (opaque.size < px.size * 0.8) return BarColors(average(opaque), null)

        val edge = ArrayList<Int>()
        for (y in 0 until height) for (x in 0 until width) {
            if (x < 2 || y < 2 || x >= width - 2 || y >= height - 2) px[y * width + x].let { if ((it ushr 24) >= OPAQUE_ALPHA) edge += it }
        }
        val bg = commonest(if (edge.size >= MIN_OPAQUE) edge else opaque)
        val far = opaque.maxOf { distance(it, bg) }
        if (far < MIN_TEXT_DISTANCE) return BarColors(null, color(bg)) // nothing readable in the box
        val glyphs = opaque.filter { distance(it, bg) >= far * 0.6 }.sortedByDescending { distance(it, bg) }
        return BarColors(average(glyphs.take(maxOf(8, glyphs.size / 5))), color(bg))
    }

    /**
     * Dark glyphs on a see-through bar: Android draws a light bar's dark icons and clock as translucent black (about
     * 60%), where its white ones are opaque, so none of them counts as opaque. Read only when everything else in the
     * box is clear: a whole bar caught fading in is translucent all over, and that is still no reading. The pixels
     * come unpremultiplied, so a translucent glyph's colour is its own.
     */
    private fun translucentInk(px: IntArray): BarColors? {
        if (px.count { (it ushr 24) < CLEAR_ALPHA } < px.size * 0.6) return null
        val ink = px.filter { (it ushr 24) >= INK_ALPHA }
        if (ink.size < MIN_OPAQUE) return null
        return BarColors(average(ink.sortedByDescending { it ushr 24 }.take(maxOf(8, ink.size / 3))), null)
    }

    /** The commonest colour of [px], as RGB: colours are grouped 16 levels to a channel, so a dithered or slightly graded background still counts as one. */
    private fun commonest(px: List<Int>): Int = averageRgb(px.groupBy { it and 0xF0F0F0 }.maxBy { it.value.size }.value)

    private fun averageRgb(px: List<Int>): Int {
        var rr = 0L; var gg = 0L; var bb = 0L
        for (p in px) { rr += (p shr 16) and 0xFF; gg += (p shr 8) and 0xFF; bb += p and 0xFF }
        return ((rr / px.size).toInt() shl 16) or ((gg / px.size).toInt() shl 8) or (bb / px.size).toInt()
    }

    private fun average(px: List<Int>) = color(averageRgb(px))

    private fun color(rgb: Int) = Color(0xFF000000.toInt() or rgb)

    private fun distance(a: Int, b: Int): Int =
        kotlin.math.abs(((a shr 16) and 0xFF) - ((b shr 16) and 0xFF)) +
            kotlin.math.abs(((a shr 8) and 0xFF) - ((b shr 8) and 0xFF)) + kotlin.math.abs((a and 0xFF) - (b and 0xFF))
}
