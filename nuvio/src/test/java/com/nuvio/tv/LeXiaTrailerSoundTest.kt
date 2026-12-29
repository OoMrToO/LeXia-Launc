package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.nuvio.tv.data.local.NightMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** 29 Aralık: a trailer with the film's sound settings, and as loud as the next one. */
class LeXiaTrailerSoundTest {
    @After fun reset() {
        LeXiaTrailerSound.settings = null
        LeXiaTrailerSound.begin("", 0)
        LeXiaSoundCharacter.stereoSource = false
    }

    private fun settings(worked: Boolean, night: NightMode = NightMode.OFF, louder: Int = 0) =
        LeXiaTrailerSound.Settings(true, worked, speaker = true, character = true, hall = true, voiceDb = 3, night = night, louder = louder)

    @Test fun theFilmsSettingsAreTheTrailers() {
        LeXiaTrailerSound.settings = settings(true, louder = 2)
        LeXiaTrailerSound.begin("wide", 0)
        assertTrue(LeXiaSoundCharacter.ownMix && LeXiaSoundCharacter.speaker)
        assertEquals("wide", LeXiaSoundCharacter.mode)
        assertEquals("wide", LeXiaSoundCharacter.hall)
        assertEquals(3, LeXiaSoundCharacter.voiceDb)
        assertEquals(2, LeXiaSoundCharacter.louderDb)
    }

    /** On a sound system the settings are not for it, but every trailer is still as loud as the next. */
    @Test fun whereTheSettingsAreNotForItOnlyTheLiftIsLeft() {
        LeXiaTrailerSound.settings = settings(false, NightMode.STRONG, 5)
        LeXiaTrailerSound.begin("wide", 7)
        assertFalse(LeXiaSoundCharacter.ownMix || LeXiaSoundCharacter.speaker)
        assertEquals("", LeXiaSoundCharacter.mode)
        assertEquals(7, LeXiaSoundCharacter.louderDb)
        LeXiaTrailerSound.settings = settings(true, louder = 6)
        LeXiaTrailerSound.begin("", 8)
        assertEquals(10, LeXiaSoundCharacter.louderDb)
    }

    /** Through the chain as the player runs it, 16 bit stereo; how loud it came out and its highest sample. */
    private fun run(db: Double): Pair<Double, Double> {
        val out = ArrayList<Float>()
        val chain = LeXiaTrailerSound.chain()
        var format = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)
        for (p in chain) { val f = p.configure(format); p.flush(); if (p.isActive) format = f }
        val loud = Math.pow(10.0, db / 20) * sqrt(2.0) * 32767
        for (at in 0 until 48_000 * 3 step 1024) {
            var b = ByteBuffer.allocateDirect(1024 * 4).order(ByteOrder.nativeOrder())
            for (i in at until at + 1024) { val v = (loud * sin(2 * Math.PI * 700 * i / 48000)).toInt().toShort(); b.putShort(v); b.putShort(v) }
            b.flip()
            for (p in chain) if (p.isActive) { p.queueInput(b); b = p.output.order(ByteOrder.nativeOrder()) }
            if (at > 96_000) while (b.remaining() >= 4) { out += b.short / 32768f; b.short }
        }
        return 20 * log10(sqrt(out.map { it.toDouble() * it }.average())) to out.maxOf { abs(it) }.toDouble()
    }

    @Test fun aQuietOneIsLiftedAndNeverCut() {
        LeXiaTrailerSound.begin("", 0)
        assertEquals(-26.0, run(-26.0).first, 0.2)
        LeXiaTrailerSound.begin("", 8)
        assertEquals(-18.0, run(-26.0).first, 0.5)
        val (_, top) = run(-5.0)
        assertTrue("$top", top <= 0.975)
    }
}
