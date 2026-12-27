package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.random.Random

/** The black bars drawn into a film's own picture (27 Aralık: "Kırp" and "Genişlet" did nothing in most films). */
class LeXiaBarsTest {
    private val w = 480
    private val h = 270

    /** A film [wide] by [tall] parts of the frame, in the middle; [black] is what the TV gives for black. */
    private fun picture(tall: Float, wide: Float = 1f, black: Int = 0, light: Int = 120, seed: Int = 1): IntArray {
        val r = Random(seed)
        val y = Math.round(h * (1 - tall) / 2)
        val x = Math.round(w * (1 - wide) / 2)
        return IntArray(w * h) {
            val inside = it / w in y until h - y && it % w in x until w - x
            val v = if (inside) (light / 2 + r.nextInt(light)).coerceAtMost(255) else (black + r.nextInt(3))
            (255 shl 24) or (v shl 16) or (v shl 8) or v
        }
    }
    private fun read(p: IntArray) = LeXiaBars.read(p, w, h)

    @Test fun barsAreReadOnAnyBlack() {
        for (black in listOf(0, 16, 24)) {
            val scope = read(picture(0.744f, black = black))!!
            assertEquals("black $black", 0.744f, scope.tall, 0.015f)
            assertEquals(1f, scope.wide, 0f)
            assertTrue(LeXiaBars.known(scope, 16f / 9))
            val old = read(picture(1f, wide = 0.75f, black = black))!!
            assertEquals(0.75f, old.wide, 0.015f)
            assertEquals(1f, old.tall, 0f)
        }
        assertTrue("a film without bars", read(picture(1f))!!.whole)
        assertNull("a dark scene tells nothing", read(picture(0.744f, light = 12)))
        assertNull(read(IntArray(w * h)))
        assertTrue(LeXiaBars.nothing(IntArray(w * h) { 255 shl 24 }))
        assertFalse(LeXiaBars.nothing(picture(0.744f, light = 12)))
    }

    /** Words or a channel's sign on the bar are part of the picture: nothing of them is cut. */
    @Test fun wordsOnTheBarStay() {
        val p = picture(0.744f)
        for (y in 12 until 24) for (x in 200 until 280) p[y * w + x] = -1
        val seen = read(p)!!
        assertTrue("the words would be cut: $seen", (1 - seen.tall) / 2 * h <= 13f)
    }

    /** Without bars every fit is what the player itself makes of it. */
    @Test fun withoutBarsAsThePlayer() {
        for (video in listOf(1.33f, 16f / 9, 1.85f, 2.4f)) for (mode in AspectMode.entries) {
            val vw = 1920f; val vh = 1080f
            val fw = minOf(vw, vh * video); val fh = minOf(vh, vw / video)
            val own = resolveAspectScale(mode, vw / vh, video)
            val ours = LeXiaBars.fit(mode, vw, vh, fw, fh, LeXiaInside.WHOLE)
            assertEquals("$mode $video", own.scaleX, ours.scaleX, 0.002f)
            assertEquals("$mode $video", own.scaleY, ours.scaleY, 0.002f)
        }
    }

    @Test fun barsAreFilled() {
        val scope = LeXiaInside(1f, 0.744f)
        fun of(mode: AspectMode) = LeXiaBars.fit(mode, 1920f, 1080f, 1920f, 1080f, scope).let { it.scaleX to it.scaleY }
        val full = 1 / 0.744f
        assertEquals(full to full, of(AspectMode.FULL_SCREEN))
        assertEquals(1f to full, of(AspectMode.STRETCH))
        assertEquals(full to full, of(AspectMode.VERTICAL_STRETCH))
        assertEquals(1f to 1f, of(AspectMode.HORIZONTAL_STRETCH))
        assertEquals(1f to 1f, of(AspectMode.ORIGINAL))
    }

    private val frame = 16f / 9
    private val scope = LeXiaInside(1f, 0.744f)

    @Test fun oneLookIsNotBelieved() {
        val s = LeXiaShape()
        repeat(3) { assertFalse(s.saw(it * 300L, scope, frame)) }
        assertTrue(s.saw(900, scope, frame))
        assertEquals(scope, s.inside)
    }

    /** A logo in the middle of a black screen is no film's shape: what is seen after it counts. */
    @Test fun aLogoIsNoShape() {
        val s = LeXiaShape()
        repeat(9) { s.saw(it * 300L, LeXiaInside(0.55f, 0.52f), frame) }
        assertNull(s.inside)
        repeat(4) { s.saw(3_000 + it * 300L, scope, frame) }
        assertTrue("never less than what was seen: ${s.inside}", s.inside!!.tall >= scope.tall && s.inside!!.wide == 1f)
    }

    /** A night scene taken for bars: the first brighter one puts it right, and soon. */
    @Test fun morePictureIsBelievedSoon() {
        val s = LeXiaShape()
        repeat(4) { s.saw(it * 300L, scope, frame) }
        assertFalse(s.doubted)
        assertFalse(s.saw(2_000, LeXiaInside.WHOLE, frame))
        assertTrue(s.doubted)
        assertTrue(s.saw(2_300, LeXiaInside.WHOLE, frame))
        assertTrue(s.inside!!.whole)
    }

    /** Less picture only after a good while, and a film that goes back and forth keeps the larger. */
    @Test fun thePictureStandsStill() {
        val s = LeXiaShape()
        repeat(4) { s.saw(it * 300L, LeXiaInside.WHOLE, frame) }
        var t = 2_000L
        fun see(what: LeXiaInside, ms: Long) { val end = t + ms; while (t < end) { s.saw(t, what, frame); t += 1_000 } }
        see(scope, 10_000)
        assertTrue("a dark scene made it smaller", s.inside!!.whole)
        see(scope, 10_000)
        assertTrue(abs(s.inside!!.tall - scope.tall) < 0.001f)
        see(LeXiaInside.WHOLE, 3_000)
        assertTrue(s.inside!!.whole)
        see(scope, 60_000)
        assertTrue("back and forth", s.inside!!.whole)
    }
}
