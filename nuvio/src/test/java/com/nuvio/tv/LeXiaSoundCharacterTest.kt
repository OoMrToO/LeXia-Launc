package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
import kotlin.math.sin

class LeXiaSoundCharacterTest {
    @After fun reset() {
        LeXiaSoundCharacter.mode = ""
        LeXiaSoundCharacter.speaker = false
        LeXiaSoundCharacter.voiceDb = 0
        LeXiaSoundCharacter.stereoSource = false
    }

    private val stereoFloat = AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_FLOAT)

    private fun run(mode: String, l: (Int) -> Float, r: (Int) -> Float, frames: Int = 4800, format: AudioProcessor.AudioFormat = stereoFloat): FloatArray {
        LeXiaSoundCharacter.mode = mode
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(format)
        p.flush()
        val input = ByteBuffer.allocateDirect(frames * 8).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) { input.putFloat(l(i)); input.putFloat(r(i)) }
        input.flip()
        val out = FloatArray(frames * 2)
        if (!p.isActive) {
            for (i in out.indices) out[i] = input.float
            return out
        }
        p.queueInput(input)
        val o = p.output.order(ByteOrder.nativeOrder())
        for (i in out.indices) out[i] = o.float
        return out
    }

    private fun tone(hz: Double, amp: Float = 0.3f) = { i: Int -> (amp * sin(2 * Math.PI * hz * i / 48000)).toFloat() }

    @Test fun asMixedWithoutACharacter() {
        LeXiaSoundCharacter.mode = ""
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(stereoFloat)
        p.flush()
        assertFalse(p.isActive)
    }

    @Test fun onlyStereoPcmIsTouched() {
        LeXiaSoundCharacter.mode = "wide"
        val six = LeXiaSoundCharacter.newProcessor()
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, runCatching { six.configure(AudioProcessor.AudioFormat(48000, 6, C.ENCODING_PCM_FLOAT)) }.getOrNull() ?: AudioProcessor.AudioFormat.NOT_SET)
        val ac3 = LeXiaSoundCharacter.newProcessor()
        assertEquals(AudioProcessor.AudioFormat.NOT_SET, runCatching { ac3.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_AC3)) }.getOrNull() ?: AudioProcessor.AudioFormat.NOT_SET)
    }

    @Test fun wideOpensTheSidesButKeepsTheBassCentred() {
        // A sound only on the left: wider means more difference between the speakers.
        val treble = run("wide", tone(2000.0), { 0f })
        val side = (treble.size / 2 / 2 until treble.size / 2).map { abs(treble[2 * it] - treble[2 * it + 1]) }.average()
        val plain = (treble.size / 2 / 2 until treble.size / 2).map { abs(tone(2000.0)(it)) }.average()
        assertTrue("side $side vs $plain", side > plain * 1.2)
        // Bass the same in both speakers stays the same in both (no side to widen).
        val bass = run("wide", tone(60.0), tone(60.0))
        for (i in 0 until bass.size / 2) assertEquals(bass[2 * i], bass[2 * i + 1], 1e-6f)
    }

    @Test fun dialogueBringsTheMiddleForward() {
        val voice = run("dialogue", tone(1000.0), tone(1000.0))
        val edge = run("dialogue", tone(1000.0), { i -> -tone(1000.0)(i) })
        val tail = voice.size / 2
        val mid = (tail until voice.size).map { abs(voice[it]) }.average()
        val sides = (tail until edge.size).map { abs(edge[it]) }.average()
        assertTrue("voice $mid vs side $sides", mid > sides * 1.3)
    }

    /** The loudness (rms) of the last half second of [out]. */
    private fun level(out: FloatArray): Double =
        kotlin.math.sqrt((out.size / 2 until out.size).map { out[it].toDouble() * out[it] }.average())

    private fun gainAt(hz: Double, amp: Float = 0.1f): Double {
        val out = run("", tone(hz, amp), tone(hz, amp), frames = 48000)
        return level(out) / (amp / kotlin.math.sqrt(2.0))
    }

    @Test fun speakerModeDropsDeepBassAndClearsSpeech() {
        LeXiaSoundCharacter.speaker = true
        assertTrue("deep ${gainAt(30.0)}", gainAt(30.0) < 0.3)
        assertTrue("bass ${gainAt(120.0)}", gainAt(120.0) in 0.85..1.05)
        assertTrue("middle ${gainAt(500.0)}", gainAt(500.0) in 0.95..1.1)
        assertTrue("clear ${gainAt(3200.0)}", gainAt(3200.0) in 1.25..1.4)
    }

    @Test fun voicesComeUpOnlyInAStereoFilm() {
        LeXiaSoundCharacter.voiceDb = 6
        assertEquals(1.0, gainAt(1500.0), 0.01)
        LeXiaSoundCharacter.stereoSource = true
        assertTrue("voice ${gainAt(1500.0)}", gainAt(1500.0) in 1.9..2.05)
        // The edges stay as they are.
        val edge = run("", tone(1500.0, 0.1f), { i -> -tone(1500.0, 0.1f)(i) }, frames = 48000)
        assertEquals(0.1 / kotlin.math.sqrt(2.0), level(edge), 0.001)
    }

    @Test fun aLoudSceneIsHeldNotCut() {
        LeXiaSoundCharacter.speaker = true
        LeXiaSoundCharacter.voiceDb = 6
        LeXiaSoundCharacter.stereoSource = true
        val out = run("", tone(1500.0, 0.95f), tone(1500.0, 0.95f), frames = 48000)
        assertTrue(out.all { it.isFinite() && it in -1f..1f })
        // Still a clean tone: a cut one would be louder than a sine of this height.
        val top = (out.size / 2 until out.size).maxOf { abs(out[it]) }
        assertEquals(top / kotlin.math.sqrt(2.0), level(out), 0.03)
    }

    @Test fun neverOverFullScale() {
        for (mode in listOf("wide", "dialogue")) {
            val loud = run(mode, { 1f }, { -1f })
            assertTrue(loud.all { it in -1f..1f })
            val loud2 = run(mode, { 1f }, { 1f })
            assertTrue(loud2.all { it in -1f..1f })
        }
        assertEquals(0.5f, LeXiaSoundCharacter.soft(0.5f), 0f)
        assertTrue(LeXiaSoundCharacter.soft(3f) <= 1f && LeXiaSoundCharacter.soft(-3f) >= -1f)
    }

    @Test fun pcm16TooAndBrokenSamplesSilenced() {
        LeXiaSoundCharacter.mode = "wide"
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val input = ByteBuffer.allocateDirect(8).order(ByteOrder.nativeOrder())
        input.putShort(32767); input.putShort(-32768); input.putShort(1000); input.putShort(1000)
        input.flip()
        p.queueInput(input)
        assertEquals(8, p.output.remaining())
        val f = run("wide", { Float.NaN }, { 0.1f }, frames = 4)
        assertTrue(f.all { it.isFinite() })
    }
}
