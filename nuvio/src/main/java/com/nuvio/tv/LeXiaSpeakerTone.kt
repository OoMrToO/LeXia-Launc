package com.nuvio.tv

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The tone work of "TV hoparlörü modu" and of "Diyalog netleştirme" on stereo films (22 Aralık), on
 * a piece of stereo sound as middle and side: what small speakers cannot play is taken off the
 * bottom, the consonants come up a little, and on a stereo film the voice band of the middle comes
 * up while someone speaks ([LeXiaVoiceSense]). The peaks this makes are held at the very end ([LeXiaSoundCharacter]). No delay; at most three
 * small filters, each over the whole piece in one go.
 */
internal class LeXiaSpeakerTone {
    private var rate = 0
    private val low = Filter()
    private val clear = Filter()
    private val voice = Filter()
    private var voiceDb = 0
    // How much of each is mixed in, ramped so a change is never a jump.
    private var speakerMix = 0f
    private var voiceMix = 0f
    private var speakerTo = 0f
    private var voiceTo = 0f
    private var step = 0f

    /** Before each piece: what is wanted now. [voiceDb] 0: the voices as mixed; [talk]: how surely someone speaks (0 to 1). */
    fun set(sampleRate: Int, speaker: Boolean, voiceDb: Int, talk: Float) {
        if (rate != sampleRate) {
            rate = sampleRate
            val r = sampleRate.toDouble()
            low.highPass(LOW_HZ, r)
            clear.peak(CLEAR_HZ, 0.8, CLEAR_DB, r)
            this.voiceDb = 0
            step = 1f / (RAMP_S * sampleRate)
        }
        if (voiceDb > 0 && voiceDb != this.voiceDb) {
            this.voiceDb = voiceDb
            voice.peak(VOICE_HZ, 0.6, voiceDb.toDouble(), sampleRate.toDouble())
        }
        speakerTo = if (speaker) 1f else 0f
        voiceTo = if (voiceDb > 0) ALWAYS + (1 - ALWAYS) * talk else 0f
    }

    /** [n] frames of the middle [m] and the side [s], worked on where they are. */
    fun run(m: FloatArray, s: FloatArray, n: Int) {
        if (speakerMix > 0f || speakerTo > 0f) {
            low.run(m, s, n, speakerMix, speakerTo, step)
            clear.run(m, s, n, speakerMix, speakerTo, step)
            speakerMix = towards(speakerMix, speakerTo, n * step)
        }
        if (voiceMix > 0f || voiceTo > 0f) {
            voice.run(m, n, voiceMix, voiceTo, step)
            voiceMix = towards(voiceMix, voiceTo, n * step)
        }
    }

    fun reset() {
        low.reset(); clear.reset(); voice.reset()
        // After a seek nothing fades in again.
        speakerMix = speakerTo
        voiceMix = voiceTo
    }

    /** A second-order filter (RBJ's audio EQ cookbook). */
    private class Filter {
        private var b0 = 1f; private var b1 = 0f; private var b2 = 0f; private var a1 = 0f; private var a2 = 0f
        private var z1 = 0f; private var z2 = 0f
        /** The same for the side. */
        private var w1 = 0f; private var w2 = 0f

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

        /** [x] through the filter; how much of it is mixed in goes from [mix] towards [to] by [step] a sample. */
        fun run(x: FloatArray, n: Int, mix: Float, to: Float, step: Float) {
            // In the processor's own registers for the whole piece, not fetched for every sample.
            val b0 = b0; val b1 = b1; val b2 = b2; val a1 = a1; val a2 = a2
            var z1 = z1
            var z2 = z2
            var g = mix
            for (i in 0 until n) {
                if (g != to) g = towards(g, to, step)
                val v = x[i]
                val y = b0 * v + z1
                z1 = b1 * v - a1 * y + z2
                z2 = b2 * v - a2 * y
                x[i] = v + g * (y - v)
            }
            this.z1 = z1
            this.z2 = z2
        }

        /** The middle [x] and the side [o] at once, each on its own: twice the sound for little more time. */
        fun run(x: FloatArray, o: FloatArray, n: Int, mix: Float, to: Float, step: Float) {
            val b0 = b0; val b1 = b1; val b2 = b2; val a1 = a1; val a2 = a2
            var z1 = z1
            var z2 = z2
            var w1 = w1
            var w2 = w2
            var g = mix
            for (i in 0 until n) {
                if (g != to) g = towards(g, to, step)
                val v = x[i]
                val u = o[i]
                val y = b0 * v + z1
                val t = b0 * u + w1
                z1 = b1 * v - a1 * y + z2
                w1 = b1 * u - a1 * t + w2
                z2 = b2 * v - a2 * y
                w2 = b2 * u - a2 * t
                x[i] = v + g * (y - v)
                o[i] = u + g * (t - u)
            }
            this.z1 = z1
            this.z2 = z2
            this.w1 = w1
            this.w2 = w2
        }

        fun reset() { z1 = 0f; z2 = 0f; w1 = 0f; w2 = 0f }
    }

    internal companion object {
        /** So much of what lifts the voices stays when nobody seems to speak: a quiet line can be missed. */
        const val ALWAYS = 0.4f
        /** What follows the film glides this long from none to all of it. */
        const val RAMP_S = 0.2f
        /** Below this a TV's small speakers only rattle. */
        private const val LOW_HZ = 70.0
        private const val CLEAR_HZ = 3200.0
        private const val CLEAR_DB = 2.5
        private const val VOICE_HZ = 1500.0

        fun towards(now: Float, to: Float, step: Float) = if (now < to) minOf(to, now + step) else maxOf(to, now - step)
    }
}
