package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** TV, 25 Aralık: a film with bars above and below fills the screen by its window's plain size, and the badges say what plays. */
class LeXiaPictureWindowTest {
    private val screen = 1920f / 1080f
    private fun window(mode: AspectMode, video: Float) = LeXiaPictureFit.window(mode, 1920, 1080, video)

    @Test fun aWideFilmFillsTheScreen() {
        for (video in listOf(1.85f, 2.0f, 2.2f, 2.39f, 1.33f)) {
            for (mode in listOf(AspectMode.FULL_SCREEN, AspectMode.STRETCH)) {
                val w = window(mode, video)
                assertNotNull("$mode $video", w)
                assertEquals("$mode $video", screen, w!!.aspect, 0.001f)
                assertEquals("$mode $video", mode != AspectMode.STRETCH, w.cut)
            }
        }
        assertEquals(screen, window(AspectMode.CINEMA_ZOOM, 2.2f)!!.aspect, 0.001f)
        // A little zoom leaves thinner bars: 2.2 / 1.15.
        assertEquals(2.2f / 1.15f, window(AspectMode.SLIGHT_ZOOM, 2.2f)!!.aspect, 0.001f)
    }

    @Test fun whatSizeCannotShowIsLeftToTheOtherWay() {
        for (mode in AspectMode.entries) assertNull("$mode", window(mode, screen))
        assertNull(window(AspectMode.ORIGINAL, 2.2f))
        // The wide film is as wide as the screen already.
        assertNull(window(AspectMode.HORIZONTAL_STRETCH, 2.2f))
        assertNull(LeXiaPictureFit.window(AspectMode.FULL_SCREEN, 0, 0, 2.2f))
    }

    /** A phone's upright film and a very wide one, on every screen a TV or a window has: never past the screen, never squeezed by the zooms. */
    @Test fun anyFilmOnAnyScreen() {
        for ((w, h) in listOf(1280 to 720, 1920 to 1080, 3840 to 2160, 1080 to 1920, 1000 to 900)) for (video in listOf(9f / 16, 0.8f, 1.33f, 1.6f, 2.39f, 3.56f)) {
            val view = w.toFloat() / h
            fun at(mode: AspectMode) = LeXiaPictureFit.window(mode, w, h, video)
            assertEquals("$w $h $video", view, at(AspectMode.FULL_SCREEN)?.aspect ?: view, 0.001f)
            assertEquals("$w $h $video", view, at(AspectMode.STRETCH)?.aspect ?: view, 0.001f)
            for (mode in AspectMode.entries) at(mode)?.let {
                assertEquals("$mode $w $h $video", true, it.aspect in minOf(view, video) - 0.001f..maxOf(view, video) + 0.001f)
                assertEquals("$mode $w $h $video", mode != AspectMode.STRETCH, it.cut)
            }
        }
    }

    /** The other player's fits; the two that go by the film's shape wait for it. */
    @Test fun theOtherPlayersFits() {
        fun fit(mode: AspectMode, video: Float?) = LeXiaPictureFit.mpvFit(mode, screen, video)
        assertEquals(LeXiaPictureFit.Mpv(0.0, 0.0, true), fit(AspectMode.ORIGINAL, null))
        assertEquals(LeXiaPictureFit.Mpv(1.0, 0.0, true), fit(AspectMode.FULL_SCREEN, null))
        assertEquals(false, fit(AspectMode.STRETCH, null)!!.keep)
        assertEquals(1.33, Math.pow(2.0, fit(AspectMode.CINEMA_ZOOM, null)!!.zoom), 0.001)
        assertNull(fit(AspectMode.VERTICAL_STRETCH, null))
        assertNull(fit(AspectMode.HORIZONTAL_STRETCH, null))
        assertEquals(1.0, fit(AspectMode.VERTICAL_STRETCH, 2.39f)!!.panscan, 0.0)
        assertEquals(0.0, fit(AspectMode.VERTICAL_STRETCH, 1.33f)!!.panscan, 0.0)
        assertEquals(1.0, fit(AspectMode.HORIZONTAL_STRETCH, 9f / 16)!!.panscan, 0.0)
        assertEquals(0.0, fit(AspectMode.HORIZONTAL_STRETCH, 2.39f)!!.panscan, 0.0)
    }

    private fun sound(name: String, language: String?, on: Boolean = true) = TrackInfo(0, name, language, isSelected = on)

    @Test fun aDubbedFilmIsNotCalledSubtitled() {
        // The usual site: one sound that names no language, Turkish subtitles beside it.
        assertEquals(true to null, lexiaTalk(listOf(sound("Stereo", null)), true, "TÜRKÇE"))
        assertEquals(true to null, lexiaTalk(listOf(sound("Stereo", "und")), true, "TÜRKÇE"))
        assertEquals(true to null, lexiaTalk(listOf(sound("Türkçe", "tur"), sound("English", "eng", false)), false, "TÜRKÇE"))
        assertEquals(true to "İNGİLİZCE", lexiaTalk(listOf(sound("Türkçe", "tr")), true, "İNGİLİZCE"))
    }

    @Test fun theSoundThatPlaysGoesBeforeWhatTheSiteSays() {
        assertEquals(false to "TÜRKÇE", lexiaTalk(listOf(sound("English", "en"), sound("Türkçe", "tr", false)), true, "TÜRKÇE"))
        assertEquals(false to "TÜRKÇE", lexiaTalk(listOf(sound("Stereo", null)), false, "TÜRKÇE"))
        assertEquals(false to null, lexiaTalk(listOf(sound("Türkçe", "tr")), false, null))
        assertEquals(true to null, lexiaTalk(emptyList(), true, null))
    }

    @Test fun theBadgeIsTheRealPicture() {
        assertEquals(1080, lexiaLines(1920, 800))
        assertEquals(720, lexiaLines(1280, 536))
        assertEquals(720, lexiaLines(1280, 720))
        assertEquals(2160, lexiaLines(3840, 1600))
        assertEquals(480, lexiaLines(854, 480))
        assertEquals(0, lexiaLines(0, 0))
    }
}
