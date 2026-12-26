package com.nuvio.tv

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * "LeXia Sinema Sesi" (26 Aralık, the owner: "sinema ve dolby ses kendimiz yaratabilir miyiz"): a film's own
 * channels (5.1, 7.1…) mixed for the TV's two speakers here, each on its own, instead of by the decoder,
 * which only adds them up and cuts what goes over full scale flat. [LeXiaSoundCharacter] calls it.
 *
 * - The voice channel comes up by itself while someone speaks, and everything around it steps back: measured
 *   on Tears of Steel, voices stand 6 and 11 dB further before what is around them ("Hafif", "Güçlü"), where
 *   the same settings on the finished stereo sound gave 3.5 and 7.
 * - The channels behind the viewer come as a hall's first echoes, other ones left and right, and a little of
 *   each against the other: at the ears they are no longer a point between the speakers (likeness of the two
 *   ears 0.47, 0.93 when only added up; at the seat before the TV, further aside there is little of it).
 *   Their bass stays in the middle.
 *
 * No delay: what is straight ahead goes out at once, only its echoes come later.
 */
internal class LeXiaSurround {
    /** The voices, the bass channel and what is behind the viewer, of the piece being worked on. */
    private var voice = FloatArray(0)
    private var low = FloatArray(0)
    private var left = FloatArray(0)
    private var right = FloatArray(0)
    /** What is behind as it comes out of the two speakers. */
    private var outLeft = FloatArray(0)
    private var outRight = FloatArray(0)

    private var rate = 0
    private var deepCoef = 0f
    private var deepLeft = 0f
    private var deepRight = 0f
    /** The end of the piece before, for the echoes of this one. */
    private var reach = 0
    private var pastLeft = FloatArray(0)
    private var pastRight = FloatArray(0)
    private val leftAt = IntArray(LEFT_MS.size)
    private val rightAt = IntArray(RIGHT_MS.size)
    /** So many samples behind the viewer were silent up to now: with none left to echo there is nothing to do. */
    private var still = Int.MAX_VALUE / 2
    private var behind = false

    // As the last piece ended: a change is never a jump.
    private var voiceGain = 1f
    private var lowGain = 0f
    private var backGain = 1f
    private var wide = 0f

    /** The loudness of the voice channel and of all else, over seconds. */
    private var voices = 0f
    private var others = 0f
    private var hasCentre = false
    private var hasLow = false

    /**
     * The voices of this film are in a channel of their own. Some films say 5.1 and have nothing in it: their
     * voices are in the two front channels, and are helped as a stereo film's.
     */
    var ownVoice = false
        private set

    val centre: FloatArray get() = voice

    /** [n] frames of [x] in [channels] channels taken apart: the front two into the middle [m] and the side [s]. */
    fun split(x: FloatArray, n: Int, channels: Int, sampleRate: Int, m: FloatArray, s: FloatArray) {
        if (rate != sampleRate) tune(sampleRate)
        if (voice.size < n) {
            voice = FloatArray(n); low = FloatArray(n); left = FloatArray(n); right = FloatArray(n)
            outLeft = FloatArray(n); outRight = FloatArray(n)
        }
        if (channels == 1) {
            // One channel plays on both speakers as it is.
            for (i in 0 until n) { m[i] = x[i]; s[i] = 0f }
            hasCentre = false; hasLow = false; behind = false; ownVoice = false
            return
        }
        var j = 0
        for (i in 0 until n) {
            val l = x[j] * 0.5f
            val r = x[j + 1] * 0.5f
            m[i] = l + r
            s[i] = l - r
            j += channels
        }
        // Android's order: front two, centre, bass, back two, (one behind) or two at the sides.
        hasCentre = channels != 4
        hasLow = channels >= 6
        if (hasCentre) take(x, 2, channels, n, voice)
        if (hasLow) take(x, 3, channels, n, low)
        val back = when (channels) { 3 -> -1; 4 -> 2; 5 -> 3; else -> 4 }
        behind = back >= 0
        if (behind) {
            take(x, back, channels, n, left)
            take(x, back + 1, channels, n, right)
            if (channels == 7) { add(x, 6, channels, n, left, HALF); add(x, 6, channels, n, right, HALF) }
            if (channels >= 8) { add(x, 6, channels, n, left, 1f); add(x, 7, channels, n, right, 1f) }
            var top = 0f
            for (i in 0 until n) { val p = abs(left[i]) + abs(right[i]); if (p > top) top = p }
            still = if (top > SILENT) 0 else (still + n).coerceAtMost(Int.MAX_VALUE / 2)
        }
        listen(m, s, n)
    }

    private fun take(x: FloatArray, from: Int, step: Int, n: Int, to: FloatArray) {
        var j = from
        for (i in 0 until n) { to[i] = x[j]; j += step }
    }

    private fun add(x: FloatArray, from: Int, step: Int, n: Int, to: FloatArray, by: Float) {
        var j = from
        for (i in 0 until n) { to[i] += x[j] * by; j += step }
    }

    private fun listen(m: FloatArray, s: FloatArray, n: Int) {
        if (!hasCentre) { ownVoice = false; return }
        var v = 0f
        var o = 0f
        var i = 0
        while (i < n) {
            v += voice[i] * voice[i]
            o += m[i] * m[i] + s[i] * s[i]
            i += 4
        }
        val part = minOf(1f, n / (LISTEN_S * rate))
        voices += (v * 4 / n - voices) * part
        others += (o * 4 / n - others) * part
        ownVoice = voices > others * NOTHING || others < QUIET
    }

    /**
     * The voices, the bass and what is behind the viewer added to the front's middle [m] and side [s].
     * [voiceTo], [backTo]: how loud, 1 as mixed; [lowTo]: the bass channel, which a plain mix leaves out;
     * [wideTo]: 1 when what is behind is to be around the viewer, 0 as a decoder adds it.
     */
    fun join(m: FloatArray, s: FloatArray, n: Int, voiceTo: Float, backTo: Float, lowTo: Float, wideTo: Float) {
        if (hasCentre) {
            val x = voice
            var g = voiceGain * HALF
            val d = (voiceTo * HALF - g) / n
            for (i in 0 until n) { g += d; m[i] += x[i] * g }
        }
        if (hasLow && (lowTo > 0f || lowGain > 0f)) {
            val x = low
            var g = lowGain * HALF
            val d = (lowTo * HALF - g) / n
            for (i in 0 until n) { g += d; m[i] += x[i] * g }
        }
        if (behind && still < reach + n) around(m, s, n, backTo, wideTo)
        voiceGain = voiceTo
        lowGain = lowTo
        backGain = backTo
        wide = wideTo
    }

    /** What is behind the viewer, for the hall ([by] so loud); before [join], which takes its bass apart. */
    fun into(hall: LeXiaHall, n: Int, by: Float) { if (behind && still < n) hall.behind(left, right, n, by * HALF) }

    private fun around(m: FloatArray, s: FloatArray, n: Int, backTo: Float, wideTo: Float) {
        // A half, for the middle and the side are half of what the two speakers play together.
        var g = backGain * HALF * 0.5f
        val dg = (backTo * HALF * 0.5f - g) / n
        val l = left
        val r = right
        if (wide == 0f && wideTo == 0f) {
            for (i in 0 until n) {
                g += dg
                m[i] += (l[i] + r[i]) * g
                s[i] += (l[i] - r[i]) * g
            }
            keep(l, pastLeft, n); keep(r, pastRight, n)
            return
        }
        // Their bass apart: it is as it was mixed whatever the rest does.
        val ol = outLeft
        val or = outRight
        val coef = deepCoef
        var a = deepLeft
        var b = deepRight
        for (i in 0 until n) {
            a += coef * (l[i] - a)
            b += coef * (r[i] - b)
            ol[i] = a
            or[i] = b
            l[i] -= a
            r[i] -= b
        }
        deepLeft = a
        deepRight = b
        var w = wide
        val dw = (wideTo - w) / n
        for (i in 0 until n) {
            g += dg
            w += dw
            // As mixed; or the bass in the middle, and half of the rest straight on, against the other side.
            val c = (ol[i] + or[i]) * g
            val d = (ol[i] - or[i]) * g
            val p = (l[i] + r[i]) * g
            val q = (l[i] - r[i]) * g
            m[i] += c + p * (1f + w * (AHEAD * (1f - AGAINST) - 1f))
            s[i] += d * (1f - w) + q * (1f + w * (AHEAD * (1f + AGAINST) - 1f))
        }
        echoes(l, pastLeft, leftAt, LEFT, n, ol)
        echoes(r, pastRight, rightAt, RIGHT, n, or)
        g = backGain * HALF * 0.5f
        w = wide
        for (i in 0 until n) {
            g += dg
            w += dw
            val by = g * w
            m[i] += (ol[i] + or[i]) * (by * (1f - AGAINST))
            s[i] += (ol[i] - or[i]) * (by * (1f + AGAINST))
        }
        keep(l, pastLeft, n); keep(r, pastRight, n)
    }

    /** The echoes of [x], and of the piece before it ([past]), into [to]. */
    private fun echoes(x: FloatArray, past: FloatArray, at: IntArray, loud: FloatArray, n: Int, to: FloatArray) {
        to.fill(0f, 0, n)
        for (k in at.indices) {
            val late = at[k]
            val g = loud[k]
            val old = minOf(late, n)
            val from = reach - late
            for (i in 0 until old) to[i] += past[from + i] * g
            for (i in late until n) to[i] += x[i - late] * g
        }
    }

    /** The end of [x] stays for the next piece. */
    private fun keep(x: FloatArray, past: FloatArray, n: Int) {
        if (n >= reach) x.copyInto(past, 0, n - reach, n)
        else {
            past.copyInto(past, 0, n, reach)
            x.copyInto(past, reach - n, 0, n)
        }
    }

    private fun tune(sampleRate: Int) {
        rate = sampleRate
        deepCoef = 1f - exp(-2 * PI * DEEP_HZ / sampleRate).toFloat()
        for (k in leftAt.indices) {
            leftAt[k] = (LEFT_MS[k] * sampleRate / 1000).toInt().coerceAtLeast(1)
            rightAt[k] = (RIGHT_MS[k] * sampleRate / 1000).toInt().coerceAtLeast(1)
        }
        reach = maxOf(leftAt.max(), rightAt.max())
        pastLeft = FloatArray(reach)
        pastRight = FloatArray(reach)
        reset()
    }

    fun reset() {
        pastLeft.fill(0f)
        pastRight.fill(0f)
        deepLeft = 0f
        deepRight = 0f
        still = Int.MAX_VALUE / 2
        voices = 0f
        others = 0f
    }

    internal companion object {
        /** The standard share of a channel that both speakers play, or that stands behind: -3 dB. */
        const val HALF = 0.70710677f
        /** Half of the bass channel, as the decoder gave it with "TV hoparlörü modu". */
        const val LOW = 0.5f
        /** Below this what is behind stays in the middle. */
        private const val DEEP_HZ = 160.0
        private const val AHEAD = 0.5f
        private const val AGAINST = 0.6f
        private const val SILENT = 1e-5f
        private const val LISTEN_S = 2f
        /** 30 dB under the front, a voice channel has nobody in it. */
        private const val NOTHING = 1e-3f
        private const val QUIET = 1e-7f

        /** Ten echoes on each side, one in each 3 ms: chosen of 400 for the evenest tone, alike left and right. */
        private val LEFT_MS = floatArrayOf(9.22f, 13.28f, 16.15f, 19.40f, 20.75f, 23.85f, 27.05f, 30.98f, 33.92f, 36.85f)
        private val LEFT = floatArrayOf(-0.493f, -0.419f, 0.374f, 0.328f, -0.311f, 0.275f, -0.242f, 0.207f, 0.184f, -0.163f)
        private val RIGHT_MS = floatArrayOf(9.81f, 12.21f, 15.83f, 17.85f, 20.39f, 23.91f, 26.62f, 30.14f, 32.77f, 35.88f)
        private val RIGHT = floatArrayOf(-0.473f, 0.430f, 0.372f, -0.343f, 0.310f, -0.269f, 0.242f, -0.210f, 0.189f, -0.167f)

        /** How far the voices come up and what is around them steps back while someone speaks, for "Diyalog netleştirme" at [db]. */
        fun up(db: Int): Float = 10f.pow((if (db >= 6) 4f else if (db > 0) 2f else 0f) / 20)
        fun back(db: Int): Float = 10f.pow((if (db >= 6) -8f else if (db > 0) -4f else 0f) / 20)
    }
}
