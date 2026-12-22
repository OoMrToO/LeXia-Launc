package com.nuvio.tv

import android.media.AudioDeviceInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LeXiaSoundPathTest {
    private val speaker = AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
    private val arc = AudioDeviceInfo.TYPE_HDMI_ARC

    @Test fun onlyWhenASettingNeedsIt() {
        assertFalse(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 0, character = false, speakerMode = false))
        assertTrue(LeXiaSoundPath.wanted(true, false, night = true, dialogueDb = 0, character = false, speakerMode = false))
        assertTrue(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 3, character = false, speakerMode = false))
        assertTrue(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 0, character = true, speakerMode = false))
    }

    @Test fun aSoundSystemKeepsItsDolby() {
        assertFalse(LeXiaSoundPath.wanted(false, false, night = true, dialogueDb = 6, character = true, speakerMode = false))
        assertFalse(LeXiaSoundPath.wanted(true, true, night = true, dialogueDb = 6, character = true, speakerMode = false))
    }

    @Test fun whereTheSoundGoes() {
        assertTrue(LeXiaSoundPath.onSpeakers(listOf(speaker), listOf(speaker, arc)))
        assertFalse(LeXiaSoundPath.onSpeakers(listOf(arc), listOf(speaker, arc)))
        assertTrue(LeXiaSoundPath.onSpeakers(emptyList(), listOf(speaker, AudioDeviceInfo.TYPE_LINE_DIGITAL)))
        assertFalse(LeXiaSoundPath.onSpeakers(emptyList(), listOf(speaker, arc)))
        assertFalse(LeXiaSoundPath.onSpeakers(emptyList(), emptyList()))
    }

    @Test fun theSpeakerModeAlone() {
        assertTrue(LeXiaSoundPath.wanted(true, false, night = false, dialogueDb = 0, character = false, speakerMode = true))
        assertFalse(LeXiaSoundPath.wanted(false, false, night = false, dialogueDb = 0, character = false, speakerMode = true))
        assertTrue(LeXiaSoundPath.voiceDb(0, false) == 0)
        assertTrue(LeXiaSoundPath.voiceDb(0, true) == 3)
        assertTrue(LeXiaSoundPath.voiceDb(6, true) == 6)
    }
}
