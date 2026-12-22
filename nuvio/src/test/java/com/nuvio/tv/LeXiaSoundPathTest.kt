package com.nuvio.tv

import android.media.AudioDeviceInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeXiaSoundPathTest {
    private val speaker = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    private val arc = AudioDeviceInfo.TYPE_HDMI_ARC

    @Test fun onlyWhenASettingNeedsIt() {
        assertFalse(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 0, character = false))
        assertTrue(LeXiaSoundPath.wanted(true, false, night = true, dialogueDb = 0, character = false))
        assertTrue(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 3, character = false))
        assertTrue(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 0, character = true))
    }

    @Test fun aSoundSystemKeepsItsDolby() {
        assertFalse(LeXiaSoundPath.wanted(false, false, night = true, dialogueDb = 6, character = true))
        assertFalse(LeXiaSoundPath.wanted(true, true, night = true, dialogueDb = 6, character = true))
    }

    @Test fun whereTheSoundGoes() {
        assertTrue(LeXiaSoundPath.onSpeakers(listOf(speaker), listOf(speaker, arc)))
        assertFalse(LeXiaSoundPath.onSpeakers(listOf(arc), listOf(speaker, arc)))
        assertTrue(LeXiaSoundPath.onSpeakers(emptyList(), listOf(speaker, AudioDeviceInfo.TYPE_LINE_DIGITAL)))
        assertFalse(LeXiaSoundPath.onSpeakers(emptyList(), listOf(speaker, arc)))
        assertFalse(LeXiaSoundPath.onSpeakers(emptyList(), emptyList()))
    }
}
