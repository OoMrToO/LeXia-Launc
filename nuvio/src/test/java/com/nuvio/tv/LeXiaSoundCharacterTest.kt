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

    /** [frames] of sound through a processor in [mode], in pieces as decoders give it ([pieces]: 1024 frames each). */
    private fun run(mode: String, l: (Int) -> Float, r: (Int) -> Float, frames: Int = 4800, pieces: List<Int> = emptyList()): FloatArray {
        LeXiaSoundCharacter.mode = mode
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(stereoFloat)
        p.flush()
        val out = FloatArray(frames * 2)
        var at = 0
        var piece = 0
        while (at < frames) {
            val n = minOf(pieces.getOrElse(piece++) { 1024 }, frames - at)
            val input = ByteBuffer.allocateDirect(n * 8).order(ByteOrder.nativeOrder())
            for (i in at until at + n) { input.putFloat(l(i)); input.putFloat(r(i)) }
            input.flip()
            val o = if (p.isActive) {
                p.queueInput(input)
                assertFalse(input.hasRemaining())
                p.output.order(ByteOrder.nativeOrder())
            } else input
            assertEquals(n * 8, o.remaining())
            for (i in 2 * at until 2 * (at + n)) out[i] = o.float
            at += n
        }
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

    /** How much louder a faint tone of [hz] comes out, in the middle or at the [sides], while someone is [talking] or not. */
    private fun heard(mode: String, hz: Double, talking: Boolean, sides: Boolean = false): Double {
        val voice = { i: Int -> if (talking) LikeSpeech.at(i) else 0f }
        val faint = tone(hz, 0.02f)
        val out = run(mode, { i -> voice(i) + faint(i) }, { i -> voice(i) + if (sides) -faint(i) else faint(i) }, frames = 96_000)
        return levelAt(hz, out, sides) / 0.02
    }

    @Test fun dialogueBringsTheMiddleForwardWhileSomeoneSpeaks() {
        val voice = heard("dialogue", 1000.0, talking = true)
        val sides = heard("dialogue", 1000.0, talking = true, sides = true)
        assertTrue("voice $voice vs side $sides", voice > sides * 1.5)
        // Nobody speaks: the music keeps most of its room.
        val musicSides = heard("dialogue", 1000.0, talking = false, sides = true)
        assertTrue("music at the sides $musicSides", musicSides > sides * 1.2)
        val music = heard("dialogue", 1000.0, talking = false)
        assertTrue("its middle $music", music < voice * 0.96 && music > 1.0)
    }

    @Test fun aWideFilmDrawsInALittleWhileSomeoneSpeaks() {
        val open = heard("wide", 2000.0, talking = false, sides = true)
        assertTrue("open $open", open in 1.38..1.45)
        val speaking = heard("wide", 2000.0, talking = true, sides = true)
        assertTrue("speaking $speaking", speaking in 1.05..1.25)
        assertTrue("the voice", heard("wide", 500.0, talking = true) > heard("wide", 500.0, talking = false) * 1.05)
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

    /** "Akıllı diyalog" (25 Aralık): all of it while someone speaks, a part of it when a quiet line could be missed. */
    @Test fun voicesComeUpWhileSomeoneSpeaks() {
        LeXiaSoundCharacter.voiceDb = 6
        LeXiaSoundCharacter.stereoSource = true
        val speaking = heard("", 1500.0, talking = true)
        assertTrue("speaking $speaking", speaking in 1.9..2.05)
        val music = heard("", 1500.0, talking = false)
        assertTrue("music $music", music in 1.3..1.5)
        // A 5.1 film has its own voice channel, raised in the mix.
        LeXiaSoundCharacter.stereoSource = false
        assertEquals(1.0, heard("", 1500.0, talking = true), 0.01)
    }

    @Test fun theSidesStepBackALittleWhileSomeoneSpeaks() {
        LeXiaSoundCharacter.voiceDb = 3
        for (stereo in listOf(true, false)) {
            LeXiaSoundCharacter.stereoSource = stereo
            val speaking = heard("", 2000.0, talking = true, sides = true)
            assertTrue("speaking $speaking", speaking in 0.8..0.88)
            assertEquals("nobody speaks", 1.0, heard("", 2000.0, talking = false, sides = true), 0.005)
        }
        // Without "Diyalog netleştirme" and the speaker mode, nothing is touched at all.
        LeXiaSoundCharacter.voiceDb = 0
        assertEquals(1.0, heard("", 2000.0, talking = true, sides = true), 0.0001)
    }

    /** What follows the voice glides: a tone under it is never cut by a step. */
    @Test fun nothingJumpsWhenSomeoneStartsToSpeak() {
        LeXiaSoundCharacter.voiceDb = 6
        LeXiaSoundCharacter.stereoSource = true
        val under = tone(100.0, 0.05f)
        val said = { i: Int -> if (i < 48_000) 0f else LikeSpeech.at(i - 48_000) }
        for (mode in listOf("", "wide", "dialogue")) for (piece in listOf(40, 1024, 6000)) {
            val out = run(mode, { i -> said(i) + under(i) }, { i -> said(i) - under(i) }, frames = 96_000, pieces = List(2_400) { piece })
            // The sides hold only the tone: its steepest step is 0.00131 of full scale a sample at most, times the widest gain.
            var step = 0f
            for (i in 4_801 until 96_000) step = maxOf(step, abs((out[2 * i] - out[2 * i + 1]) - (out[2 * i - 2] - out[2 * i - 1])) / 2)
            assertTrue("$mode in pieces of $piece: $step", step < 0.05f * 2 * Math.PI.toFloat() * 100 / 48000 * 1.5f)
        }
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

    /** What is in [out] besides a clean tone of [hz], as a share of it (left speaker, last half). */
    private fun dirt(out: FloatArray, hz: Double): Double {
        // Whole turns of the tone only, or the measure itself would leak.
        val turn = (48000 / hz).toInt()
        val n = out.size / 4 / turn * turn
        val from = out.size / 2 - n
        var a = 0.0; var b = 0.0; var all = 0.0
        for (i in 0 until n) {
            val x = out[2 * (from + i)].toDouble()
            val w = 2 * Math.PI * hz * (from + i) / 48000
            a += x * sin(w); b += x * kotlin.math.cos(w); all += x * x
        }
        val clean = (a * a + b * b) * 2 / n
        return kotlin.math.sqrt(maxOf(0.0, all - clean) / clean)
    }

    @Test fun aLoudSceneStaysCleanWithTheFilmsCharacter() {
        // 24 Aralık: the widened sides went over full scale after the limiter and were bent (12 % dirt).
        for (hz in listOf(100.0, 480.0, 2000.0)) {
            val wide = dirt(run("wide", tone(hz, 0.95f), { i -> -tone(hz, 0.95f)(i) }, frames = 48000), hz)
            assertTrue("wide $hz Hz: $wide", wide < 0.01)
            val voices = dirt(run("dialogue", tone(hz, 0.95f), tone(hz, 0.95f), frames = 48000), hz)
            assertTrue("dialogue $hz Hz: $voices", voices < 0.01)
        }
        // With the TV speaker's tone work on top.
        LeXiaSoundCharacter.speaker = true
        val both = dirt(run("wide", tone(2000.0, 0.95f), { i -> -tone(2000.0, 0.95f)(i) }, frames = 48000), 2000.0)
        assertTrue("wide on the TV's speakers: $both", both < 0.01)
    }

    /** [frames] of 16-bit sound through a processor in [mode], 1024 at a time. */
    private fun run16(mode: String, frames: Int, l: (Int) -> Short, r: (Int) -> Short): ShortArray {
        LeXiaSoundCharacter.mode = mode
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val out = ShortArray(frames * 2)
        for (at in 0 until frames step 1024) {
            val n = minOf(1024, frames - at)
            val input = ByteBuffer.allocateDirect(n * 4).order(ByteOrder.nativeOrder())
            for (i in at until at + n) { input.putShort(l(i)); input.putShort(r(i)) }
            input.flip()
            p.queueInput(input)
            val o = p.output.order(ByteOrder.nativeOrder())
            for (i in 2 * at until 2 * (at + n)) out[i] = o.short
        }
        return out
    }

    @Test fun aWhisperIsNotLostInRounding() {
        // A tone smaller than one step of 16-bit sound once its side steps back: cut off, it was silence.
        val whisper = { i: Int -> if (i % 96 < 48) 1.toShort() else (-1).toShort() }
        val out = run16("dialogue", 9_600, whisper, { i -> (-whisper(i)).toShort() })
        val exact = run("dialogue", { whisper(it) / 32768f }, { -whisper(it) / 32768f }, frames = 9_600)
        for (i in 4_800 until 9_600) assertEquals(exact[i] * 32768f, out[i].toFloat(), 0.501f)
        // Loud and quiet, above and below zero alike.
        val tone16 = { i: Int -> (tone(700.0, 0.4f)(i) * 32768).toInt().toShort() }
        val loud = run16("dialogue", 9_600, tone16, tone16)
        val exactLoud = run("dialogue", { tone16(it) / 32768f }, { tone16(it) / 32768f }, frames = 9_600)
        for (i in 4_800 until 9_600) assertEquals(exactLoud[i] * 32768f, loud[i].toFloat(), 0.51f)
    }

    @Test fun silenceStaysSilent() {
        assertTrue(run16("wide", 4_800, { 0 }, { 0 }).all { it == 0.toShort() })
    }

    @Test fun neverOverFullScale() {
        for (mode in listOf("wide", "dialogue")) {
            val loud = run(mode, { 1f }, { -1f })
            assertTrue(loud.all { it in -1f..1f })
            val loud2 = run(mode, { 1f }, { 1f })
            assertTrue(loud2.all { it in -1f..1f })
        }
        // A film already over full scale too (a decoder's own mix can be).
        assertTrue(run("wide", { 3f }, { -3f }).all { it in -1f..1f })
        assertTrue(run16("wide", 4_800, { Short.MAX_VALUE }, { Short.MIN_VALUE }).all { it in -32768..32767 })
    }

    /** How loud a tone of [hz] is in the middle of [out], or at its [sides] (last half). */
    private fun levelAt(hz: Double, out: FloatArray, sides: Boolean = false): Double {
        val n = out.size / 4
        var a = 0.0; var b = 0.0
        for (i in n until 2 * n) {
            val x = (out[2 * i] + (if (sides) -out[2 * i + 1] else out[2 * i + 1])) / 2.0
            a += x * sin(2 * Math.PI * hz * i / 48000)
            b += x * kotlin.math.cos(2 * Math.PI * hz * i / 48000)
        }
        return 2 * kotlin.math.sqrt(a * a + b * b) / n
    }

    @Test fun aLoudSceneAroundTheVoicesDoesNotPushThemDown() {
        // A voice in the middle, effects at the sides that go over full scale once opened.
        val voice = tone(500.0, 0.3f)
        val around = tone(2000.0, 0.6f)
        val quiet = levelAt(500.0, run("wide", voice, voice, frames = 48000))
        val loud = levelAt(500.0, run("wide", { i -> voice(i) + around(i) }, { i -> voice(i) - around(i) }, frames = 48000))
        assertEquals(quiet, loud, quiet * 0.02)
    }

    @Test fun soundKeepsItsPlaceBetweenBuffers() {
        LeXiaSoundCharacter.speaker = true
        val l = tone(700.0, 0.9f)
        val r = tone(1100.0, 0.9f)
        // The first piece only brings the character in; the rest is the same sound however it is cut.
        val even = run("wide", l, r, frames = 9_000, pieces = listOf(3_000, 6_000))
        val uneven = run("wide", l, r, frames = 9_000, pieces = listOf(3_000, 700, 2_301, 1_499, 1_500))
        for (i in even.indices) assertEquals(even[i], uneven[i], 1e-4f)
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
