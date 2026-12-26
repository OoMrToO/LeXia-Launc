package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** "LeXia Sinema Sesi": a film's own channels mixed for the TV's two speakers. */
class LeXiaSurroundTest {
    private val nothing = AudioProcessor.AudioFormat.NOT_SET
    private val half = 0.70710677f

    @Before fun worked() { LeXiaSoundCharacter.ownMix = true }

    @After fun reset() = LeXiaSoundCharacter.run {
        mode = ""; speaker = false; voiceDb = 0; stereoSource = false; asMixed = false; ownMix = false
    }

    private fun tone(hz: Double, amp: Float = 0.1f) = { i: Int -> (amp * sin(2 * Math.PI * hz * i / 48000)).toFloat() }
    private val none = { _: Int -> 0f }
    private fun talk(i: Int) = LikeSpeech.at(i)

    /** The [channels] of a film through the processor, 1024 frames at a time or as [pieces] say; left and right in turns come out. */
    private fun mix(vararg channels: (Int) -> Float, frames: Int = 96_000, pieces: List<Int> = emptyList(), short: Boolean = false): FloatArray {
        val c = channels.size
        val p = LeXiaSoundCharacter.newProcessor()
        val format = AudioProcessor.AudioFormat(48000, c, if (short) C.ENCODING_PCM_16BIT else C.ENCODING_PCM_FLOAT)
        assertEquals(2, p.configure(format).channelCount)
        p.flush()
        assertTrue(p.isActive)
        val out = FloatArray(frames * 2)
        var at = 0
        var piece = 0
        while (at < frames) {
            val n = minOf(pieces.getOrElse(piece++) { 1024 }, frames - at)
            val input = ByteBuffer.allocateDirect(n * c * 4).order(ByteOrder.nativeOrder())
            for (i in at until at + n) for (f in channels) if (short) input.putShort((f(i) * 32767).toInt().toShort()) else input.putFloat(f(i))
            input.flip()
            p.queueInput(input)
            assertFalse(input.hasRemaining())
            val o = p.output.order(ByteOrder.nativeOrder())
            for (i in 2 * at until 2 * (at + n)) out[i] = if (short) o.short / 32767f else o.float
            assertFalse(o.hasRemaining())
            at += n
        }
        return out
    }

    /** How loud a tone of [hz] is on the left (0) or the right (1), over the last half. */
    private fun at(hz: Double, out: FloatArray, side: Int): Double {
        val n = out.size / 4
        var a = 0.0; var b = 0.0
        for (i in n until 2 * n) {
            val x = out[2 * i + side]
            a += x * sin(2 * Math.PI * hz * i / 48000)
            b += x * cos(2 * Math.PI * hz * i / 48000)
        }
        return 2 * sqrt(a * a + b * b) / n
    }

    @Test fun onlyWhenTheSoundIsWorkedOnHere() {
        val six = AudioProcessor.AudioFormat(48000, 6, C.ENCODING_PCM_16BIT)
        val p = LeXiaSoundCharacter.newProcessor()
        assertEquals(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT), p.configure(six))
        assertEquals(6, LeXiaSoundCharacter.mixes)
        // Every setting taken back while it plays: the TV's way out is open for two channels, so it stays a plain mix.
        LeXiaSoundCharacter.ownMix = false
        p.flush()
        assertTrue(p.isActive)
        p.reset()
        assertEquals(0, LeXiaSoundCharacter.mixes)
        // A sound system, or no setting on: as it is.
        assertEquals(nothing, LeXiaSoundCharacter.newProcessor().also { it.configure(six) }.let { if (it.isActive) six else nothing })
        assertEquals(0, LeXiaSoundCharacter.mixes)
    }

    /** "Farkı dinle", and a film with nothing on but "Gece sesi": what a decoder's own mix is, every channel where it belongs. */
    @Test fun aPlainMixIsTheStandardOne() {
        val hz = listOf(300.0, 500.0, 700.0, 50.0, 1100.0, 1300.0, 1700.0, 1900.0)
        val all = hz.map { tone(it, 0.05f) }
        fun shares(out: FloatArray, n: Int) = hz.take(n).map { h -> (at(h, out, 0) / 0.05).toFloat() to (at(h, out, 1) / 0.05).toFloat() }
        val front = listOf(1f to 0f, 0f to 1f)
        val centre = half to half
        val back = listOf(half to 0f, 0f to half)
        val bass = 0f to 0f
        for ((n, want) in listOf(
            1 to listOf(1f to 1f), 3 to front + centre, 4 to front + back, 5 to front + centre + back,
            6 to front + centre + bass + back, 7 to front + centre + bass + back + (0.5f to 0.5f), 8 to front + centre + bass + back + back
        )) for (short in listOf(false, true)) {
            val got = shares(mix(*all.take(n).toTypedArray(), short = short), n)
            for ((k, g) in got.withIndex()) {
                assertEquals("$n channels, the ${k + 1}. on the left", want[k].first, g.first, 0.01f)
                assertEquals("$n channels, the ${k + 1}. on the right", want[k].second, g.second, 0.01f)
            }
        }
        LeXiaSoundCharacter.run { mode = "wide"; speaker = true; voiceDb = 6; asMixed = true }
        assertEquals(half, shares(mix(*all.take(6).toTypedArray()), 6)[4].first, 0.01f)
    }

    // (The tones stand between the voice's own overtones.)
    /** How far (dB) the voices stand before what is around them, against the film as mixed; and what is around when nobody speaks. */
    private fun forward(db: Int): Pair<Double, Double> {
        LeXiaSoundCharacter.voiceDb = db
        val said = mix(tone(845.0, 0.02f), none, { talk(it) + tone(2500.0, 0.02f)(it) }, none, tone(1365.0, 0.02f), none)
        val quiet = mix(tone(845.0, 0.02f), none, none, none, none, none)
        val around = at(845.0, said, 0) / 0.02
        assertEquals("behind as in front", around, at(1365.0, said, 0) / 0.02 / half, 0.03)
        return 20 * log10(at(2500.0, said, 0) / 0.02 / half / around) to 20 * log10(at(845.0, quiet, 0) / 0.02)
    }

    @Test fun voicesStandFarBeforeWhatIsAroundThem() {
        assertEquals(0.0, forward(0).first, 0.1)
        val (light, calm) = forward(3)
        assertTrue("Hafif $light dB", light in 5.0..6.5)
        val (strong, still) = forward(6)
        assertTrue("Güçlü $strong dB", strong in 10.0..12.5)
        // Nobody speaks: the music and the effects have all their room.
        assertEquals(0.0, calm, 0.1)
        assertEquals(0.0, still, 0.1)
    }

    /** Some films say 5.1 and have the voices in the two front channels: those must not step back with the music. */
    @Test fun aFilmWithoutAVoiceChannelKeepsItsVoices() {
        LeXiaSoundCharacter.voiceDb = 6
        val voice = { i: Int -> talk(i) + tone(1500.0, 0.02f)(i) }
        val out = mix(voice, voice, none, none, tone(700.0, 0.02f), none)
        assertTrue("the voice ${at(1500.0, out, 0) / 0.02}", at(1500.0, out, 0) / 0.02 > 1.5)
        assertTrue("behind it ${at(700.0, out, 0) / 0.02}", at(700.0, out, 0) / 0.02 < half * 0.6)
    }

    /** What is behind the viewer is not one point between the speakers any more, and its bass stays there. */
    @Test fun whatIsBehindComesFromAround() {
        val noise = java.util.Random(7).let { r -> FloatArray(96_000) { (r.nextGaussian() * 0.05).toFloat() } }
        val behind = { i: Int -> noise[i] }
        fun likeness(out: FloatArray): Double {
            var lr = 0.0; var ll = 0.0; var rr = 0.0
            for (i in 48_000 until 96_000) { val l = out[2 * i].toDouble(); val r = out[2 * i + 1]; lr += l * r; ll += l * l; rr += r * r }
            return lr / sqrt(ll * rr)
        }
        fun loud(out: FloatArray) = 10 * log10((96_000 until 192_000).sumOf { out[it].toDouble() * out[it] })
        val plain = mix(none, none, none, none, behind, behind)
        assertTrue(likeness(plain) > 0.99)
        LeXiaSoundCharacter.mode = "wide"
        val around = mix(none, none, none, none, behind, behind)
        assertTrue("alike ${likeness(around)}", likeness(around) < 0.2)
        assertEquals("as loud", loud(plain), loud(around), 3.0)
        val deep = tone(40.0, 0.2f)
        val bass = mix(none, none, none, none, deep, deep)
        assertEquals(at(40.0, bass, 0), at(40.0, bass, 1), 0.02)
        assertTrue("its bass ${at(40.0, bass, 0)}", at(40.0, bass, 0) > 0.2 * half * 0.85)
        // Once the film is silent there, so is the room.
        val ends = mix(none, none, none, none, { if (it < 30_000) noise[it] else 0f }, none)
        assertTrue((2 * 34_000 until 192_000).all { abs(ends[it]) < 1e-4f })
    }

    /** The bass channel, half of it, for the TV's own speakers: as their overtones too. */
    @Test fun theBassChannelIsHeardOnTheTvsSpeakers() {
        val rumble = tone(50.0, 0.3f)
        assertTrue(at(100.0, mix(none, none, none, rumble, none, none), 0) < 0.001)
        LeXiaSoundCharacter.speaker = true
        assertTrue(at(100.0, mix(none, none, none, rumble, none, none), 0) > 0.015)
    }

    @Test fun howeverTheSoundIsCutItIsTheSame() {
        LeXiaSoundCharacter.run { mode = "wide"; speaker = true }
        val film = arrayOf(tone(700.0), tone(1100.0), tone(500.0), tone(60.0), tone(1300.0, 0.2f), tone(1900.0, 0.2f))
        // The first piece only brings the settings in.
        val even = mix(*film, frames = 12_000, pieces = listOf(3_000, 9_000))
        val uneven = mix(*film, frames = 12_000, pieces = listOf(3_000, 256, 2_745, 1, 1_499, 4_499))
        for (i in even.indices) assertEquals("$i", even[i], uneven[i], 2e-4f)
    }

    /** All channels at their loudest is five times what a speaker can play: turned down for that moment, never cut. */
    @Test fun aLoudSceneIsHeldNotCut() {
        LeXiaSoundCharacter.voiceDb = 6
        val loud = tone(480.0, 0.95f)
        val out = mix(loud, loud, loud, none, loud, loud, frames = 48_000)
        assertTrue(out.all { it in -1f..1f })
        val clean = at(480.0, out, 0)
        val all = sqrt((24_000 until 48_000).sumOf { out[2 * it].toDouble() * out[2 * it] } / 24_000 * 2)
        assertEquals("dirt", clean, all, clean * 0.003)
        assertTrue(mix({ Float.NaN }, { Float.POSITIVE_INFINITY }, { 9f }, { 9f }, { -9f }, { 9f }, frames = 4_800).all { it.isFinite() && it in -1f..1f })
    }

    /** Someone starts to speak: what steps back glides. */
    @Test fun nothingJumps() {
        LeXiaSoundCharacter.voiceDb = 6
        for (mode in listOf("", "wide", "dialogue")) for (piece in listOf(40, 1024, 6000)) {
            LeXiaSoundCharacter.mode = mode
            val under = tone(100.0, 0.05f)
            val out = mix(under, { -under(it) }, { if (it < 48_000) 0f else talk(it - 48_000) }, none, none, none, pieces = List(2_400) { piece })
            var step = 0f
            for (i in 4_801 until 96_000) step = maxOf(step, abs((out[2 * i] - out[2 * i + 1]) - (out[2 * i - 2] - out[2 * i - 1])) / 2)
            assertTrue("$mode in pieces of $piece: $step", step < 0.05f * 2 * Math.PI.toFloat() * 100 / 48000 * 1.5f)
        }
    }
}
