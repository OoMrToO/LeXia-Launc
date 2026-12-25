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
