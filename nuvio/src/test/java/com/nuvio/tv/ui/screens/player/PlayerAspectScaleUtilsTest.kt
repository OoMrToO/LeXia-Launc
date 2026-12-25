package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayerAspectScaleUtilsTest {
    private fun assertScale(expectedX: Float, expectedY: Float, actual: AspectScale) {
        assertEquals(expectedX, actual.scaleX, 0.001f)
        assertEquals(expectedY, actual.scaleY, 0.001f)
    }

    @Test
    fun everyPictureModeResolvesToItsExpectedScale() {
        val view = 16f / 9f
        val video = 4f / 3f

        assertScale(1f, 1f, resolveAspectScale(AspectMode.ORIGINAL, view, video))
        assertScale(1.333f, 1.333f, resolveAspectScale(AspectMode.FULL_SCREEN, view, video))
        assertScale(1.333f, 1f, resolveAspectScale(AspectMode.STRETCH, view, video))
        assertScale(1.15f, 1.15f, resolveAspectScale(AspectMode.SLIGHT_ZOOM, view, video))
        assertScale(1.33f, 1.33f, resolveAspectScale(AspectMode.CINEMA_ZOOM, view, video))
        assertScale(1f, 1f, resolveAspectScale(AspectMode.VERTICAL_STRETCH, view, video))
        assertScale(1.333f, 1.333f, resolveAspectScale(AspectMode.HORIZONTAL_STRETCH, view, video))
    }

    @Test
    fun heightAndWidthFitsOnlyCropWhenTheVideoNeedsIt() {
        val wideView = 16f / 9f
        val tallVideo = 4f / 3f
        val wideVideo = 2.35f

        assertScale(1f, 1f, resolveAspectScale(AspectMode.VERTICAL_STRETCH, wideView, tallVideo))
        assertScale(2.35f / wideView, 2.35f / wideView,
            resolveAspectScale(AspectMode.VERTICAL_STRETCH, wideView, wideVideo))
        assertScale(wideView / tallVideo, wideView / tallVideo,
            resolveAspectScale(AspectMode.HORIZONTAL_STRETCH, wideView, tallVideo))
        assertScale(1f, 1f, resolveAspectScale(AspectMode.HORIZONTAL_STRETCH, wideView, wideVideo))
    }

    @Test
    fun videoDependentModesWaitForVideoDimensions() {
        assertTrue(aspectModeNeedsVideoAspect(AspectMode.FULL_SCREEN))
        assertTrue(aspectModeNeedsVideoAspect(AspectMode.STRETCH))
        assertTrue(aspectModeNeedsVideoAspect(AspectMode.VERTICAL_STRETCH))
        assertTrue(aspectModeNeedsVideoAspect(AspectMode.HORIZONTAL_STRETCH))
        assertFalse(aspectModeNeedsVideoAspect(AspectMode.ORIGINAL))
        assertFalse(aspectModeNeedsVideoAspect(AspectMode.SLIGHT_ZOOM))
        assertFalse(aspectModeNeedsVideoAspect(AspectMode.CINEMA_ZOOM))
    }

    @Test
    fun pictureModeCycleContainsEveryModeOnce() {
        var mode = AspectMode.ORIGINAL
        val visited = mutableListOf(mode)
        repeat(AspectMode.entries.size - 1) {
            mode = nextAspectMode(mode)
            visited += mode
        }
        assertEquals(AspectMode.entries.toSet(), visited.toSet())
        assertEquals(AspectMode.entries.size, visited.size)
        assertEquals(AspectMode.ORIGINAL, nextAspectMode(mode))
    }
}
