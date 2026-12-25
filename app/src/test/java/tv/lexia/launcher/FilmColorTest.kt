package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cbrt
import kotlin.math.pow

/** The film's own colour out of its picture: true to the film, and as bright to the eye in every hue. */
class FilmColorTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** A picture of these colours, each taking its share (of 100). */
    private fun picture(vararg parts: Pair<Int, Int>): IntArray {
        val px = IntArray(FilmColor.WIDE * FilmColor.TALL)
        var from = 0
        for ((c, share) in parts) {
            val to = minOf(px.size, from + px.size * share / 100)
            for (i in from until to) px[i] = c
            from = to
        }
        for (i in from until px.size) px[i] = parts.last().first
        return px
    }

    private fun linear(v: Int) = (v / 255.0).let { if (it <= 0.04045) it / 12.92 else ((it + 0.055) / 1.055).pow(2.4) }
    private fun luminance(c: Int) = 0.2126 * linear((c shr 16) and 255) + 0.7152 * linear((c shr 8) and 255) + 0.0722 * linear(c and 255)
    /** How bright it looks (CIE L*, 0 to 100). */
    private fun looks(c: Int) = 116 * cbrt(luminance(c)) - 16
    private fun hue(c: Int): Double {
        val r = ((c shr 16) and 255) / 255.0; val g = ((c shr 8) and 255) / 255.0; val b = (c and 255) / 255.0
        val top = maxOf(r, g, b); val d = top - minOf(r, g, b)
        if (d == 0.0) return -1.0
        return 60 * when (top) { r -> ((g - b) / d + 6) % 6; g -> (b - r) / d + 2; else -> (r - g) / d + 4 }
    }
    private fun apart(a: Double, b: Double) = abs((a - b + 540) % 360 - 180)

    private val films = mapOf(
        "red" to rgb(178, 16, 22), "orange" to rgb(214, 110, 30), "amber" to rgb(240, 170, 20), "yellow" to rgb(250, 225, 40),
        "green" to rgb(60, 150, 50), "teal" to rgb(20, 130, 130), "blue" to rgb(25, 60, 190), "violet" to rgb(90, 40, 170), "pink" to rgb(230, 40, 150)
    )

    @Test fun everyHueIsAsBright() {
        for ((name, c) in films) {
            val a = FilmColor.of(picture(rgb(12, 12, 14) to 40, c to 60))
            assertTrue("$name looks ${looks(a)}", looks(a) in 60.0..83.0)
        }
        // The two the eye minds most: yellow glared (97), blue was dull (56).
        val yellow = looks(FilmColor.of(picture(films.getValue("yellow") to 100)))
        val blue = looks(FilmColor.of(picture(films.getValue("blue") to 100)))
        assertTrue("yellow $yellow, blue $blue", yellow - blue < 18)
    }

    @Test fun theColourIsTheFilmsOwn() {
        for ((name, c) in films) {
            val a = FilmColor.of(picture(rgb(20, 20, 22) to 50, c to 50))
            assertTrue("$name: ${hue(a)} for ${hue(c)}", apart(hue(a), hue(c)) < 16)
        }
    }

    @Test fun aFilmWithoutColourHasNone() {
        assertEquals(0, FilmColor.of(picture(rgb(0, 0, 0) to 50, rgb(128, 128, 128) to 30, rgb(250, 250, 250) to 20)))
        assertEquals("a dark, barely blue one", 0, FilmColor.of(picture(rgb(8, 9, 12) to 80, rgb(60, 62, 66) to 20)))
        assertEquals("nothing", 0, FilmColor.of(IntArray(0)))
        assertEquals("see-through", 0, FilmColor.of(IntArray(400) { 0x00FF0000 }))
    }

    @Test fun oneRedLightInTheDarkIsItsColour() {
        val a = FilmColor.of(picture(rgb(10, 10, 12) to 96, rgb(210, 20, 24) to 4))
        assertNotEquals(0, a)
        assertTrue("${hue(a)}", apart(hue(a), 0.0) < 20)
    }

    /** Faces and wood are in every film: the colour around them is what tells it apart. */
    @Test fun facesDoNotSpeakForTheFilm() {
        val a = FilmColor.of(picture(rgb(196, 148, 120) to 34, rgb(30, 110, 130) to 26, rgb(16, 18, 20) to 40))
        assertTrue("${hue(a)}", apart(hue(a), 192.0) < 25)
        // With nothing else there, they do.
        assertTrue(apart(hue(FilmColor.of(picture(rgb(196, 148, 120) to 40, rgb(16, 16, 16) to 60))), 22.0) < 20)
    }

    @Test fun whiteWordsReadOnIt() {
        for ((name, c) in films) {
            val a = FilmColor.of(picture(c to 100))
            for (wanted in listOf(3.3, 6.5)) {
                val under = FilmColor.underWhite(a, wanted.toFloat())
                val got = 1.05 / (luminance(under) + 0.05)
                assertTrue("$name: $got for $wanted", got >= wanted - 0.05)
                assertTrue("$name keeps its hue: ${hue(under)} of ${hue(a)}", apart(hue(under), hue(a)) < 14)
                assertTrue("$name is no darker than needed: $got", got < wanted * 1.12)
            }
        }
        // Dark enough already: as it is.
        assertEquals(rgb(40, 20, 60), FilmColor.underWhite(rgb(40, 20, 60), 3.3f))
    }
}
