package com.nuvio.tv

import com.nuvio.tv.ui.screens.player.PeakLimiter
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The tone work of "TV hoparlörü modu" and of "Diyalog netleştirme" on stereo films (22 Aralık), on
 * one stereo frame as middle and side: what small speakers cannot play is taken off the bottom,
 * the consonants come up a little, and on a stereo film the voice band of the middle comes up.
 * The peaks this makes are held by a limiter, not cut. No delay; five small filters a frame.
 */
internal class LeXiaSpeakerTone {
    private var rate = 0
    private val limiter = PeakLimiter(ceiling = 0.97f)
    private val lowMid = Filter()
    private val lowSide = Filter()
    private val clearMid = Filter()
    private val clearSide = Filter()
    private val voice = Filter()
    private var voiceDb = 0
    // How much of each is mixed in, ramped so a change is never a jump.
    private var speakerMix = 0f
    private var voiceMix = 0f
    private var speakerTo = 0f
    private var voiceTo = 0f
    private var step = 0f

    var mid = 0f
        private set
    var side = 0f
        private set

    /** Before each buffer: what is wanted now. [voiceDb] 0: the voices as mixed. */
    fun set(sampleRate: Int, speaker: Boolean, voiceDb: Int) {
        if (rate != sampleRate) {
            rate = sampleRate
            val r = sampleRate.toDouble()
            limiter.configure(sampleRate)
            lowMid.highPass(LOW_HZ, r); lowSide.highPass(LOW_HZ, r)
            clearMid.peak(CLEAR_HZ, 0.8, CLEAR_DB, r); clearSide.peak(CLEAR_HZ, 0.8, CLEAR_DB, r)
            this.voiceDb = 0
            step = 1f / (RAMP_S * sampleRate)
        }
        if (voiceDb > 0 && voiceDb != this.voiceDb) {
            this.voiceDb = voiceDb
            voice.peak(VOICE_HZ, 0.6, voiceDb.toDouble(), sampleRate.toDouble())
        }
        speakerTo = if (speaker) 1f else 0f
        voiceTo = if (voiceDb > 0) 1f else 0f
    }

    /** One frame in, [mid] and [side] out. */
    fun run(m: Float, s: Float) {
        speakerMix = towards(speakerMix, speakerTo)
        voiceMix = towards(voiceMix, voiceTo)
        var a = m
        var b = s
        if (speakerMix > 0f) {
            a += speakerMix * (clearMid.run(lowMid.run(a)) - a)
            b += speakerMix * (clearSide.run(lowSide.run(b)) - b)
        }
        if (voiceMix > 0f) a += voiceMix * (voice.run(a) - a)
        if (speakerMix > 0f || voiceMix > 0f) {
            val g = limiter.gainFor(max(abs(a + b), abs(a - b)))
            a *= g
            b *= g
        }
        mid = a
        side = b
    }

    fun reset() {
        lowMid.reset(); lowSide.reset(); clearMid.reset(); clearSide.reset(); voice.reset()
        limiter.reset()
        // After a seek nothing fades in again.
        speakerMix = speakerTo
        voiceMix = voiceTo
    }

    private fun towards(now: Float, to: Float) = if (now < to) minOf(to, now + step) else maxOf(to, now - step)

    /** A second-order filter (RBJ's audio EQ cookbook). */
    private class Filter {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
        private var z1 = 0f; private var z2 = 0f

        fun highPass(hz: Double, rate: Double) {
            val w = 2 * Math.PI * hz / rate
            val alpha = sin(w) / sqrt(2.0)
            val c = cos(w)
            put((1 + c) / 2, -(1 + c), (1 + c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        fun peak(hz: Double, q: Double, db: Double, rate: Double) {
            val a = 10.0.pow(db / 40)
            val w = 2 * Math.PI * minOf(hz, rate * 0.45) / rate
            val alpha = sin(w) / (2 * q)
            val c = cos(w)
            put(1 + alpha * a, -2 * c, 1 - alpha * a, 1 + alpha / a, -2 * c, 1 - alpha / a)
        }

        private fun put(b0: Double, b1: Double, b2: Double, a0: Double, a1: Double, a2: Double) {
            this.b0 = (b0 / a0).toFloat(); this.b1 = (b1 / a0).toFloat(); this.b2 = (b2 / a0).toFloat()
            this.a1 = (a1 / a0).toFloat(); this.a2 = (a2 / a0).toFloat()
        }

        fun run(x: Float): Float {
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y
        }

        fun reset() { z1 = 0f; z2 = 0f }
    }

    private companion object {
        /** Below this a TV's small speakers only rattle. */
        const val LOW_HZ = 70.0
        const val CLEAR_HZ = 3200.0
        const val CLEAR_DB = 2.5
        const val VOICE_HZ = 1500.0
        const val RAMP_S = 0.2f
    }
}
