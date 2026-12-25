package com.nuvio.tv

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Sound made to be like someone speaking, for the tests of what listens for it. */
internal object LikeSpeech {
    /**
     * A voice of 130 Hz with its overtones, in syllables: four a second, the vowel of every other one
     * brighter, and a breath after each six. [i]: the sample, at [rate].
     */
    fun at(i: Int, amp: Float = 0.2f, rate: Int = 48000): Float {
        val t = i / rate.toDouble()
        val syllable = (t * 4).toInt()
        if (syllable % 7 == 6) return 0f
        val inside = t * 4 - syllable
        // Opens in a tenth of the syllable, closes over its last third.
        val open = min(1.0, inside / 0.12) * min(1.0, max(0.0, (0.85 - inside) / 0.3))
        val bright = if (syllable % 2 == 0) 0.35 else 0.9
        var x = 0.0
        for (h in 1..24) {
            val hz = 130.0 * h
            x += (if (hz < 900) 1.0 else bright) / (1 + h * 0.35) * sin(2 * PI * hz * t + h)
        }
        return (amp * 0.4 * open * x).toFloat()
    }

    fun tone(hz: Double, i: Int, amp: Float = 0.2f, rate: Int = 48000) = (amp * sin(2 * PI * hz * i / rate)).toFloat()
}

class LeXiaVoiceSenseTest {
    /** What [sense] makes of [seconds] of a sound given as middle and side, in [pieces] of frames. */
    private fun hear(
        sense: LeXiaVoiceSense, seconds: Double, m: (Int) -> Float, s: (Int) -> Float = { 0f },
        rate: Int = 48000, piece: Int = 1024, from: Int = 0
    ): Float {
        val frames = (seconds * rate).toInt()
        var at = 0
        while (at < frames) {
            val n = min(piece, frames - at)
            sense.hear(FloatArray(n) { m(from + at + it) }, FloatArray(n) { s(from + at + it) }, n, rate)
            at += n
        }
        return sense.talk
    }

    @Test fun someoneSpeakingIsHeard() {
        val sense = LeXiaVoiceSense()
        assertTrue("after half a second ${hear(sense, 0.5, { LikeSpeech.at(it) })}", sense.talk > 0.8f)
        for (k in 1..8) {
            val now = hear(sense, 0.25, { LikeSpeech.at(it) }, from = 24_000 + (k - 1) * 12_000)
            assertTrue("still speaking at $k: $now", now > 0.8f)
        }
    }

    @Test fun aVoiceOverMusicIsHeard() {
        val music = { i: Int -> LikeSpeech.tone(220.0, i, 0.02f) + LikeSpeech.tone(277.2, i, 0.02f) + LikeSpeech.tone(1318.5, i, 0.01f) }
        val now = hear(LeXiaVoiceSense(), 2.0, { LikeSpeech.at(it) + music(it) }, { music(it + 500) })
        assertTrue("$now", now > 0.7f)
    }

    @Test fun musicAndSilenceAreNotSpeech() {
        assertEquals("silence", 0f, hear(LeXiaVoiceSense(), 2.0, { 0f }), 0.02f)
        assertEquals("a tone", 0f, hear(LeXiaVoiceSense(), 3.0, { LikeSpeech.tone(1500.0, it) }), 0.02f)
        val chord = { i: Int -> LikeSpeech.tone(220.0, i, 0.1f) + LikeSpeech.tone(329.6, i, 0.1f) + LikeSpeech.tone(1108.7, i, 0.05f) }
        assertEquals("a held chord", 0f, hear(LeXiaVoiceSense(), 3.0, chord), 0.05f)
        // Strings that rise and fall over four seconds.
        assertEquals("a slow swell", 0f, hear(LeXiaVoiceSense(), 6.0, { chord(it) * (0.55f + 0.45f * sin(2 * PI * it / 48000 / 4).toFloat()) }), 0.05f)
    }

    /** Voices are mixed to the middle; what moves at the sides just as much is music or a chase. */
    @Test fun whatMovesAllAroundIsNotSpeech() {
        val moving = { i: Int -> LikeSpeech.tone(900.0, i) * (1 + 0.35f * sin(2 * PI * 4 * i / 48000).toFloat()) }
        val still = { i: Int -> LikeSpeech.tone(900.0, i) }
        val middle = hear(LeXiaVoiceSense(), 3.0, moving, still)
        assertTrue("in the middle alone $middle", middle > 0.2f)
        assertEquals("all around", 0f, hear(LeXiaVoiceSense(), 3.0, moving, moving), 0.02f)
        assertEquals("only at the sides", 0f, hear(LeXiaVoiceSense(), 3.0, { 0f }, { LikeSpeech.at(it) }), 0.02f)
    }

    @Test fun itLetsGoOnceNobodySpeaks() {
        val sense = LeXiaVoiceSense()
        hear(sense, 2.0, { LikeSpeech.at(it) })
        val strings = { i: Int -> LikeSpeech.tone(440.0, i, 0.05f) + LikeSpeech.tone(1318.5, i, 0.05f) }
        assertTrue("between two sentences ${hear(sense, 0.4, strings)}", sense.talk > 0.7f)
        assertTrue("the music after them ${hear(sense, 2.0, strings, from = 19_200)}", sense.talk < 0.4f)
        assertTrue("a while later ${hear(sense, 1.2, strings, from = 115_200)}", sense.talk < 0.05f)
    }

    /** A door slammed in a silent house: one blow is not a voice for long. */
    @Test fun oneBlowIsNotAVoiceForLong() {
        val blow = { i: Int -> if (i < 24_000) 0f else (LikeSpeech.tone(500.0, i, 0.9f) + LikeSpeech.tone(1700.0, i, 0.9f)) * exp(-(i - 24_000) / 4_800.0).toFloat() / 2 }
        val sense = LeXiaVoiceSense()
        hear(sense, 2.4, blow)
        assertTrue("two seconds after the blow ${sense.talk}", sense.talk < 0.4f)
    }

    /** A film found again in the middle of its music is not someone speaking. */
    @Test fun aStartIsNotSpeech() {
        val sense = LeXiaVoiceSense()
        hear(sense, 2.0, { LikeSpeech.at(it) })
        sense.reset()
        var top = 0f
        for (k in 0 until 20) top = max(top, hear(sense, 0.05, { LikeSpeech.tone(700.0, it) }, from = k * 2400))
        assertEquals(0f, top, 0.05f)
    }

    @Test fun howTheSoundIsCutDoesNotMatter() {
        val whole = hear(LeXiaVoiceSense(), 1.0, { LikeSpeech.at(it, 0.02f) }, piece = 48_000)
        for (piece in listOf(40, 1024, 1536, 5000)) {
            assertEquals("pieces of $piece", whole, hear(LeXiaVoiceSense(), 1.0, { LikeSpeech.at(it, 0.02f) }, piece = piece), 1e-3f)
        }
    }

    @Test fun everyRateOfFilmSound() {
        for (rate in listOf(32_000, 44_100, 48_000, 96_000)) {
            val now = hear(LeXiaVoiceSense(), 1.2, { LikeSpeech.at(it, rate = rate) }, rate = rate)
            assertTrue("$rate: $now", now > 0.8f)
            assertEquals("$rate", 0f, hear(LeXiaVoiceSense(), 1.2, { LikeSpeech.tone(1000.0, it, rate = rate) }, rate = rate), 0.05f)
        }
    }

    @Test fun aBrokenSampleIsForgotten() {
        val sense = LeXiaVoiceSense()
        sense.hear(FloatArray(4800) { Float.NaN }, FloatArray(4800) { Float.POSITIVE_INFINITY }, 4800, 48000)
        assertTrue(sense.talk.isFinite())
        assertTrue("${hear(sense, 1.5, { LikeSpeech.at(it) })}", sense.talk > 0.8f)
    }
}
