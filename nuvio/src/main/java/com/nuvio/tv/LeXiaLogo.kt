package com.nuvio.tv

import android.graphics.Bitmap
import android.graphics.Color
import kotlin.math.pow

/**
 * A film's logo as it is seen on a dark page (25 Aralık). One in ten was made for a white poster: black, or a red too
 * deep to read. Its name was written in plain letters instead (16 Aralık). Now a black one comes out white, as on the
 * film's own dark posters, and a dark coloured one keeps its colour with more light in it; one that is seen already,
 * the pure red of "Dexter" too, is left as it was made. Measured on 379 of the day's logos: of the 40 left out, 14 were
 * fine as they are, 13 were black, 13 too deep.
 *
 * Not for the main thread: only a dark one is worked on, once, a few milliseconds.
 */
object LeXiaLogo {
    /** The film's logo as it opens, in dp: the same on LeXia's curtain between two sources. */
    const val OPENING_WIDE = 480
    const val OPENING_TALL = 110

    /** The most a logo is drawn larger than its own file is: past half as much again it goes soft (as HomeLook's). */
    const val STRETCH = 1.5f

    /** The page a logo stands on, about. */
    private val GROUND = light(22)
    /** How much its lighter third has to stand out from it to be seen, and how much a raised one does. */
    private const val SEEN = 3.0
    private const val RAISED = 3.6

    private fun light(v: Int): Double = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private val LIN = FloatArray(256) { light(it).toFloat() }
    /** Back from light to the screen's number. */
    private val OUT = IntArray(4097) { i -> val x = i / 4096.0; (255 * if (x <= 0.0031308) 12.92 * x else 1.055 * x.pow(1 / 2.4) - 0.055).toInt().coerceIn(0, 255) }

    /** [b] itself when it is seen, else a copy that is. */
    fun lit(b: Bitmap): Bitmap {
        if (b.width < 2 || b.height < 2) return b
        return try { made(b) } catch (_: Throwable) { b }
    }

    private fun made(b: Bitmap): Bitmap {
        val w = b.width
        val row = IntArray(w)
        val step = maxOf(1, w / 130)
        val lights = ArrayList<Float>()
        val greys = ArrayList<Int>()
        var luma = 0.0
        for (y in step / 2 until b.height step step) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            for (x in step / 2 until w step step) {
                val p = row[x]
                if (Color.alpha(p) < 128) continue
                val (r, g, u) = Triple(Color.red(p), Color.green(p), Color.blue(p))
                luma += (0.299 * r + 0.587 * g + 0.114 * u) / 255
                lights.add(0.2126f * LIN[r] + 0.7152f * LIN[g] + 0.0722f * LIN[u])
                greys.add(maxOf(r, g, u) - minOf(r, g, u))
            }
        }
        if (lights.size < 20 || luma / lights.size >= 0.35) return b
        lights.sort()
        greys.sort()
        val bright = lights[(lights.size * 0.7f).toInt()]
        if ((bright + 0.05) / (GROUND + 0.05) >= SEEN) return b
        val black = greys[greys.size / 2] < 40
        val gain = ((RAISED * (GROUND + 0.05) - 0.05) / maxOf(bright.toDouble(), 1e-4)).coerceIn(1.0, 12.0).toFloat()
        val out = Bitmap.createBitmap(w, b.height, Bitmap.Config.ARGB_8888)
        out.density = b.density
        for (y in 0 until b.height) {
            b.getPixels(row, 0, w, 0, y, w, 1)
            for (x in 0 until w) row[x] = row[x].let { if (Color.alpha(it) == 0) it else if (black) it xor 0x00FFFFFF else raised(it, gain) }
            out.setPixels(row, 0, w, 0, y, w, 1)
        }
        return out
    }

    /** [p] with [gain] times the light, its hue kept: what goes past the screen's own limit turns towards white. */
    private fun raised(p: Int, gain: Float): Int {
        val r = LIN[Color.red(p)] * gain
        val g = LIN[Color.green(p)] * gain
        val b = LIN[Color.blue(p)] * gain
        val over = maxOf(r, g, b, 1f)
        val white = ((over - 1) / 6).coerceIn(0f, 0.55f)
        fun part(x: Float) = (x / over).let { OUT[((it + (1 - it) * white) * 4096).toInt().coerceIn(0, 4096)] }
        return Color.argb(Color.alpha(p), part(r), part(g), part(b))
    }
}
