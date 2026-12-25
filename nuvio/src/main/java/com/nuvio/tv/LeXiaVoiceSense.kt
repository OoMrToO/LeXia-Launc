package com.nuvio.tv

import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * "Akıllı diyalog" (25 Aralık): hears whether someone is speaking, from the film's stereo sound
 * itself ([LeXiaSoundCharacter]). Speech gives itself away by its syllables: its loudness rises and
 * falls two to eight times a second, in the middle, and not alike in its low and its high tones.
 * Music that is held, wind, engines and silence do not; what moves at the sides just as much is
 * music or a chase.
 *
 * Measured on real films against their subtitles (Tears of Steel in 5.1 and in stereo, Sintel; 1 is
 * never wrong, 0.5 is guessing): 0.86, 0.88 and 0.79, where RNNoise, a small neural listener, comes
 * to 0.82, 0.79 and 0.67 at best. It costs next to nothing: the sound is thinned to 8000 samples a second,
 * three small filters go over those, and a few sums are made every 16 ms. No delay.
 */
internal class LeXiaVoiceSense {
    /** 0: nobody speaks, 1: someone does. */
    var talk = 0f
        private set

    private var rate = 0
    /** So many samples make one of the thinned sound. */
    private var thin = 6
    private var sumM = 0f
    private var sumS = 0f
    private var held = 0
    private val low = Band()
    private val high = Band()
    private val side = Band()
    private var lowE = 0f
    private var highE = 0f
    private var sideE = 0f
    private var heard = 0
    // The syllables: how the loudness of each band moves.
    private val lowMoves = Band()
    private val highMoves = Band()
    private val sideMoves = Band()
    private var started = false
    private var quick = 0f
    private var slow = 0f
    private var tintQuick = 0f
    private var tintSlow = 0f
    private var around = 0f

    /** [n] frames of the middle [m] and the side [s] of the film's own sound, before anything is done to them. */
    fun hear(m: FloatArray, s: FloatArray, n: Int, sampleRate: Int) {
        if (rate != sampleRate) tune(sampleRate)
        val thin = thin
        val scale = 1f / thin
        var a = sumM
        var b = sumS
        var k = held
        for (i in 0 until n) {
            a += m[i]
            b += s[i]
            if (++k == thin) {
                sample(a * scale, b * scale)
                a = 0f; b = 0f; k = 0
            }
        }
        sumM = a
        sumS = b
        held = k
    }

    fun reset() {
        talk = 0f
        sumM = 0f; sumS = 0f; held = 0
        low.reset(); high.reset(); side.reset()
        lowE = 0f; highE = 0f; sideE = 0f; heard = 0
        started = false
        quick = 0f; slow = 0f; tintQuick = 0f; tintSlow = 0f; around = 0f
    }

    private fun tune(sampleRate: Int) {
        rate = sampleRate
        thin = max(1, (sampleRate / THIN_HZ).roundToInt())
        val r = sampleRate.toDouble() / thin
        low.between(300.0, 1000.0, r)
        high.between(1000.0, 3400.0, r)
        side.between(300.0, 3400.0, r)
        for (band in listOf(lowMoves, highMoves, sideMoves)) band.between(2.0, 8.0, r / BLOCK)
        reset()
    }

    private fun sample(m: Float, s: Float) {
        val l = low.next(m)
        val h = high.next(m)
        val o = side.next(s)
        lowE += l * l
        highE += h * h
        sideE += o * o
        if (++heard == BLOCK) block()
    }

    /** Every 16 ms. */
    private fun block() {
        val l = loudness(lowE)
        val h = loudness(highE)
        val o = loudness(sideE)
        heard = 0
        lowE = 0f; highE = 0f; sideE = 0f
        if (l.isNaN() || h.isNaN() || o.isNaN()) { reset(); return }
        if (!started) {
            // The first sound after a jump in the film is where it starts from, not a syllable.
            started = true
            lowMoves.settle(l); highMoves.settle(h); sideMoves.settle(o)
        }
        val a = lowMoves.next(l)
        val b = highMoves.next(h)
        val c = sideMoves.next(o)
        // No one movement counts for more than a clear syllable: a door that slams is not a voice for long.
        val both = min((a * a + b * b) / 2, MOST)
        val tint = min((b - a) * (b - a), MOST)
        // Opens within a syllable or two, lets go about a second after the last one.
        quick += (both - quick) * QUICK
        slow += (both - slow) * SLOW
        tintQuick += (tint - tintQuick) * QUICK
        tintSlow += (tint - tintSlow) * SLOW
        around += (min(c * c, MOST) - around) * AROUND
        val moves = sqrt(max(quick, slow)) + sqrt(max(tintQuick, tintSlow)) / 2 - sqrt(around) / 2
        talk = ((moves - FROM) / (SURE - FROM)).coerceIn(0f, 1f)
    }

    private fun loudness(energy: Float) = 10 * log10(energy / BLOCK + QUIET)

    /** What lies between two tones (a first-order Butterworth band). */
    private class Band {
        private var b = 0f; private var a1 = 0f; private var a2 = 0f
        private var z1 = 0f; private var z2 = 0f

        fun between(from: Double, to: Double, rate: Double) {
            val x = tan(PI * from / rate)
            val y = tan(PI * min(to, rate * 0.45) / rate)
            val wide = y - x
            val whole = 1 + wide + x * y
            b = (wide / whole).toFloat()
            a1 = (2 * (x * y - 1) / whole).toFloat()
            a2 = ((1 - wide + x * y) / whole).toFloat()
        }

        fun next(v: Float): Float {
            val y = b * v + z1
            z1 = z2 - a1 * y
            z2 = -b * v - a2 * y
            return y
        }

        /** As if [v] had always been there. */
        fun settle(v: Float) { z1 = -b * v; z2 = z1 }

        fun reset() { z1 = 0f; z2 = 0f }
    }

    private companion object {
        const val THIN_HZ = 8000f
        const val BLOCK = 128
        /** Below this there is nothing to hear: a whisper of the room, not of a person (-62 dB). */
        const val QUIET = 6.3e-7f
        const val QUICK = 1f / 12
        const val SLOW = 1f / 48
        const val AROUND = 1f / 48
        /** Of one movement: 6 dB, squared. */
        const val MOST = 36f
        /** So much movement (dB) is the least of a voice, so much is surely one. */
        const val FROM = 1.4f
        const val SURE = 3.2f
    }
}
