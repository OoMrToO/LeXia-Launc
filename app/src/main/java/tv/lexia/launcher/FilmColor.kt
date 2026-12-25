package tv.lexia.launcher

import kotlin.math.atan2
import kotlin.math.cbrt
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

/**
 * The film's own colour, out of its picture (25 Aralık). The hue is the film's: what its picture is
 * most coloured by, a face or a wooden wall counting less than the light around them. How bright it
 * comes out is the eye's: as light in every hue, so a yellow film does not glare and a blue one is
 * not dull. Worked out in OKLab (Björn Ottosson), where equal steps look equal; the search for the
 * hue follows Google's Score (material-color-utilities, Apache-2.0): alike colours are counted
 * together, and each hue is weighed with its neighbours.
 */
internal object FilmColor {
    /** The picture is looked at this small: some 1300 points tell its colour as well as a million. */
    const val WIDE = 48
    const val TALL = 27

    /** How coloured a point must be to count at all: below this it is grey to the eye. */
    private const val GREY = 0.03f
    /** Of all a picture could say, so little is no colour to speak of. */
    private const val LEAST = 0.00045f
    /** The hues of faces and wood (degrees), how pale they are, and what they count. */
    private const val SKIN_FROM = 30f
    private const val SKIN_TO = 75f
    private const val SKIN_PALE = 0.12f
    private const val SKIN_COUNTS = 0.6f
    private const val BINS = 72
    private const val STEP = 360f / BINS
    private val NEAR = floatArrayOf(0.25f, 0.5f, 0.8f, 1f, 1f, 1f, 0.8f, 0.5f, 0.25f)
    /** Points within so many degrees of the film's hue say how coloured it is. */
    private const val ALIKE = 22f

    /** How light each hue comes out: yellow is itself only when light, red and blue only when deeper. */
    private val HUES = floatArrayOf(0f, 25f, 50f, 75f, 100f, 140f, 195f, 230f, 260f, 300f, 330f, 360f)
    private val LIGHT = floatArrayOf(0.70f, 0.69f, 0.745f, 0.80f, 0.84f, 0.80f, 0.79f, 0.76f, 0.725f, 0.715f, 0.71f, 0.70f)

    private val linear = FloatArray(256) { i ->
        val v = i / 255f
        if (v <= 0.04045f) v / 12.92f else ((v + 0.055f) / 1.055f).pow(2.4f)
    }

    /** The colour of a film whose picture has these points; 0 for one with no colour to speak of. */
    fun of(px: IntArray): Int {
        // Points alike to 16 steps a channel are one colour: a few hundred to work out, not all of them.
        val count = IntArray(4096)
        val sum = LongArray(4096)
        var all = 0
        for (p in px) {
            if (p ushr 24 < 128) continue
            val r = (p shr 16) and 255
            val g = (p shr 8) and 255
            val b = p and 255
            val k = ((r shr 4) shl 8) or ((g shr 4) shl 4) or (b shr 4)
            count[k]++
            sum[k] += (r.toLong() shl 40) or (g.toLong() shl 20) or b.toLong()
            all++
        }
        if (all == 0) return 0
        val hues = FloatArray(all)
        val chromas = FloatArray(all)
        val weights = FloatArray(all)
        val bins = FloatArray(BINS)
        val lab = FloatArray(3)
        var n = 0
        for (k in count.indices) {
            val c = count[k]
            if (c == 0) continue
            val s = sum[k]
            toLab(linear[((s shr 40) / c).toInt()], linear[(((s shr 20) and 0xFFFFF) / c).toInt()], linear[((s and 0xFFFFF) / c).toInt()], lab)
            val chroma = hypot(lab[1], lab[2])
            if (chroma <= GREY) continue
            val hue = degrees(lab[1], lab[2])
            // Next to black or white a hue is only a guess.
            var w = c.toFloat() / all * (chroma - GREY) * ((lab[0] - 0.2f) / 0.35f).coerceIn(0f, 1f) * ((1.02f - lab[0]) / 0.15f).coerceIn(0f, 1f)
            if (hue > SKIN_FROM && hue < SKIN_TO && chroma < SKIN_PALE) w *= SKIN_COUNTS
            hues[n] = hue; chromas[n] = chroma; weights[n] = w
            n++
            bins[(hue / STEP).toInt() % BINS] += w
        }
        var best = 0
        var most = 0f
        for (i in 0 until BINS) {
            var s = 0f
            for (j in NEAR.indices) s += NEAR[j] * bins[(i + j - NEAR.size / 2 + BINS) % BINS]
            if (s > most) { most = s; best = i }
        }
        val about = (best + 0.5f) * STEP
        var w = 0f
        var off = 0f
        var strong = 0f
        for (i in 0 until n) {
            val d = (hues[i] - about + 540f) % 360f - 180f
            if (d > ALIKE || d < -ALIKE) continue
            w += weights[i]
            off += weights[i] * d
            strong += weights[i] * chromas[i]
        }
        if (w < LEAST) return 0
        val hue = (about + off / w + 360f) % 360f
        return color(light(hue), (strong / w * 1.25f).coerceIn(0.08f, 0.19f), hue)
    }

    /**
     * [c], deep enough for white words to be read on it ([ratio]: how many times brighter they are,
     * WCAG); the same hue. One that is already deep enough stays as it is.
     */
    fun underWhite(c: Int, ratio: Float): Int {
        val most = 1.05f / ratio - 0.05f
        if (luminance(c) <= most) return c
        val lab = FloatArray(3)
        toLab(linear[(c shr 16) and 255], linear[(c shr 8) and 255], linear[c and 255], lab)
        val hue = degrees(lab[1], lab[2])
        val chroma = hypot(lab[1], lab[2])
        var dark = 0f
        var bright = lab[0]
        var made = c
        repeat(9) {
            val half = (dark + bright) / 2
            val now = color(half, chroma, hue)
            if (luminance(now) <= most) { dark = half; made = now } else bright = half
        }
        return made
    }

    private fun luminance(c: Int) = 0.2126f * linear[(c shr 16) and 255] + 0.7152f * linear[(c shr 8) and 255] + 0.0722f * linear[c and 255]

    private fun light(hue: Float): Float {
        var i = 1
        while (i < HUES.size - 1 && hue > HUES[i]) i++
        val t = (hue - HUES[i - 1]) / (HUES[i] - HUES[i - 1])
        return LIGHT[i - 1] + (LIGHT[i] - LIGHT[i - 1]) * t
    }

    private fun degrees(a: Float, b: Float) = (Math.toDegrees(atan2(b, a).toDouble()).toFloat() + 360f) % 360f

    private fun toLab(r: Float, g: Float, b: Float, out: FloatArray) {
        val l = cbrt(0.4122214708f * r + 0.5363325363f * g + 0.0514459929f * b)
        val m = cbrt(0.2119034982f * r + 0.6806995451f * g + 0.1073969566f * b)
        val s = cbrt(0.0883024619f * r + 0.2817188376f * g + 0.6299787005f * b)
        out[0] = 0.2104542553f * l + 0.7936177850f * m - 0.0040720468f * s
        out[1] = 1.9779984951f * l - 2.4285922050f * m + 0.4505937099f * s
        out[2] = 0.0259040371f * l + 0.7827717662f * m - 0.8086757660f * s
    }

    /** The colour of this lightness and hue, as strong as [chroma] or as the screen can show there. */
    private fun color(light: Float, chroma: Float, hue: Float): Int {
        val rad = Math.toRadians(hue.toDouble()).toFloat()
        val x = cos(rad)
        val y = sin(rad)
        var c = chroma
        while (true) {
            val a = c * x
            val b = c * y
            val l = (light + 0.3963377774f * a + 0.2158037573f * b).let { it * it * it }
            val m = (light - 0.1055613458f * a - 0.0638541728f * b).let { it * it * it }
            val s = (light - 0.0894841775f * a - 1.2914855480f * b).let { it * it * it }
            val red = 4.0767416621f * l - 3.3077115913f * m + 0.2309699292f * s
            val green = -1.2684380046f * l + 2.6097574011f * m - 0.3413193965f * s
            val blue = -0.0041960863f * l - 0.7034186147f * m + 1.7076147010f * s
            if (c <= 0f || min(red, min(green, blue)) >= -0.001f && max(red, max(green, blue)) <= 1.001f)
                return (0xFF shl 24) or (shown(red) shl 16) or (shown(green) shl 8) or shown(blue)
            c -= 0.004f
        }
    }

    private fun shown(v: Float): Int {
        val x = v.coerceIn(0f, 1f)
        return ((if (x <= 0.0031308f) 12.92f * x else 1.055f * x.pow(1 / 2.4f) - 0.055f) * 255f + 0.5f).toInt().coerceIn(0, 255)
    }
}
