package com.nuvio.tv

import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The tone work of "TV hoparlörü modu", of "Diyalog netleştirme" on stereo films (22 Aralık) and of a wide
 * film, on a piece of stereo sound as middle and side.
 *
 * - The TV's speakers: what they cannot play is taken off the bottom, and its weight put back where they can,
 *   as overtones (the ear hears the deep note they belong to); the boxy middle goes, consonants and air come up.
 * - Voices, while someone speaks ([LeXiaVoiceSense]): their band of the middle comes up, the rumble under it,
 *   which hides them, goes down.
 * - The TV turned down ([set]'s `quiet`): the ear loses the bass and the finest tones first (ISO 226), so those two
 *   come up as it goes down. A small speaker has room for it just then; the voices stay where they are.
 * - A wide film: some weight in the bass, and room around a film that has next to nothing at its sides.
 *
 * The peaks this makes are held at the very end ([LeXiaSoundCharacter]). No delay; small filters, each over
 * the whole piece in one go.
 */
internal class LeXiaSpeakerTone {
    private var rate = 0
    private val deep = Filter()
    private val over = Filter()
    private val low = Filter()
    private val box = Filter()
    private val clear = Filter()
    private val air = Filter()
    private val voice = Filter()
    private val rumble = Filter()
    private val weight = Filter()
    private val body = Filter()
    private val fine = Filter()
    private var voiceDb = 0
    // How much of each is mixed in, ramped so a change is never a jump.
    private var speakerMix = 0f
    private var voiceMix = 0f
    private var wideMix = 0f
    private var quietMix = 0f
    private var quietTo = 0f
    private var roomMix = 0f
    private var speakerTo = 0f
    private var voiceTo = 0f
    private var wideTo = 0f
    private var talk = 0f
    private var step = 0f
    private var bassy = FloatArray(0)
    /** The middle of a moment ago, for the room around it. */
    private var past = FloatArray(0)
    private var pastAt = 0
    private var thick = 0f
    private var thicker = 0f
    private var thickCoef = 0f
    /** The loudness of the middle and of the sides, over seconds. */
    private var middles = 0f
    private var sides = 0f

    /** Before each piece: what is wanted now. [voiceDb] 0: the voices as mixed; [talk]: how surely someone speaks (0 to 1); [quiet]: how far the TV is turned down (0 to 1). */
    fun set(sampleRate: Int, speaker: Boolean, voiceDb: Int, wide: Boolean, talk: Float, quiet: Float = 0f) {
        if (rate != sampleRate) {
            rate = sampleRate
            val r = sampleRate.toDouble()
            deep.lowPass(DEEP_HZ, r)
            over.band(OVER_HZ, 0.7, r)
            low.highPass(LOW_HZ, r)
            box.peak(BOX_HZ, 0.9, BOX_DB, r)
            clear.peak(CLEAR_HZ, 0.7, CLEAR_DB, r)
            air.highShelf(AIR_HZ, AIR_DB, r)
            weight.peak(WEIGHT_HZ, 0.7, WEIGHT_DB, r)
            body.peak(BODY_HZ, 0.8, BODY_DB, r)
            fine.highShelf(FINE_HZ, FINE_DB, r)
            this.voiceDb = 0
            step = 1f / (RAMP_S * sampleRate)
            past = FloatArray((ROOM_S * sampleRate).toInt().coerceAtLeast(1))
            pastAt = 0
            thickCoef = 1f - kotlin.math.exp(-2 * Math.PI * ROOM_HZ / r).toFloat()
        }
        if (voiceDb > 0 && voiceDb != this.voiceDb) {
            this.voiceDb = voiceDb
            voice.peak(VOICE_HZ, 0.55, if (voiceDb >= 6) VOICE_STRONG_DB else VOICE_DB, sampleRate.toDouble())
            rumble.lowShelf(RUMBLE_HZ, if (voiceDb >= 6) RUMBLE_STRONG_DB else RUMBLE_DB, sampleRate.toDouble())
        }
        speakerTo = if (speaker) 1f else 0f
        quietTo = if (speaker) quiet.coerceIn(0f, 1f) else 0f
        voiceTo = if (voiceDb > 0) ALWAYS + (1 - ALWAYS) * talk else 0f
        wideTo = if (wide) 1f else 0f
        this.talk = talk
    }

    /** [n] frames of the middle [m] and the side [s], worked on where they are. */
    fun run(m: FloatArray, s: FloatArray, n: Int) {
        if (wideMix > 0f || wideTo > 0f) {
            weight.run(m, n, wideMix, wideTo, step)
            wideMix = towards(wideMix, wideTo, n * step)
        }
        room(m, s, n)
        if (speakerMix > 0f || speakerTo > 0f) {
            overtones(m, n)
            low.run(m, s, n, speakerMix, speakerTo, step)
            box.run(m, s, n, speakerMix, speakerTo, step)
            clear.run(m, s, n, speakerMix, speakerTo, step)
            air.run(m, s, n, speakerMix, speakerTo, step)
            speakerMix = towards(speakerMix, speakerTo, n * step)
        }
        if (quietMix > 0f || quietTo > 0f) {
            body.run(m, n, quietMix, quietTo, step)
            fine.run(m, s, n, quietMix, quietTo, step)
            quietMix = towards(quietMix, quietTo, n * step)
        }
        if (voiceMix > 0f || voiceTo > 0f) {
            rumble.run(m, n, voiceMix, voiceTo, step)
            voice.run(m, n, voiceMix, voiceTo, step)
            voiceMix = towards(voiceMix, voiceTo, n * step)
        }
    }

    /** The deep bass a small speaker cannot play, as its overtones (twice and four times the note). */
    private fun overtones(m: FloatArray, n: Int) {
        if (bassy.size < n) bassy = FloatArray(n)
        val b = bassy
        m.copyInto(b, 0, 0, n)
        deep.run(b, n, 1f, 1f, 0f)
        for (i in 0 until n) b[i] = kotlin.math.abs(b[i])
        over.run(b, n, 1f, 1f, 0f)
        var g = speakerMix
        for (i in 0 until n) {
            if (g != speakerTo) g = towards(g, speakerTo, step)
            m[i] += b[i] * (OVER * g)
        }
    }

    /**
     * Room around a wide film that has none of its own: the middle of 13 ms ago, without its bass, one way in the
     * left speaker and the other way in the right. Together they are the film as it was mixed. Less while someone speaks.
     */
    private fun room(m: FloatArray, s: FloatArray, n: Int) {
        if (wideTo == 0f && roomMix == 0f) return
        var mm = 0f
        var ss = 0f
        var i = 0
        while (i < n) { mm += m[i] * m[i]; ss += s[i] * s[i]; i += 4 }
        val part = minOf(1f, n / (LISTEN_S * rate))
        middles += (mm * 4 / n - middles) * part
        sides += (ss * 4 / n - sides) * part
        val narrow = if (middles < 1e-7f) 0f else ((NARROW - sides / middles) / NARROW).coerceIn(0f, 1f)
        val to = wideTo * narrow * (ROOM + (ROOM_TALK - ROOM) * talk)
        val past = past
        var at = pastAt
        var g = roomMix
        var d = thick
        var e = thicker
        val coef = thickCoef
        val by = step * ROOM
        for (k in 0 until n) {
            if (g != to) g = towards(g, to, by)
            val v = m[k]
            // Twice: the bass stays in the middle.
            d += coef * (v - d)
            val w = v - d
            e += coef * (w - e)
            s[k] += past[at] * g
            past[at] = w - e
            if (++at == past.size) at = 0
        }
        thick = d
        thicker = e
        pastAt = at
        roomMix = g
    }

    fun reset() {
        for (f in listOf(deep, over, low, box, clear, air, voice, rumble, weight, body, fine)) f.reset()
        past.fill(0f)
        pastAt = 0
        thick = 0f
        thicker = 0f
        // After a seek nothing fades in again.
        speakerMix = speakerTo
        quietMix = quietTo
        voiceMix = voiceTo
        wideMix = wideTo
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

        fun lowPass(hz: Double, rate: Double) {
            val w = 2 * Math.PI * hz / rate
            val alpha = sin(w) / sqrt(2.0)
            val c = cos(w)
            put((1 - c) / 2, 1 - c, (1 - c) / 2, 1 + alpha, -2 * c, 1 - alpha)
        }

        /** What is around [hz], as loud there as it was. */
        fun band(hz: Double, q: Double, rate: Double) {
            val w = 2 * Math.PI * hz / rate
            val alpha = sin(w) / (2 * q)
            put(alpha, 0.0, -alpha, 1 + alpha, -2 * cos(w), 1 - alpha)
        }

        fun highShelf(hz: Double, db: Double, rate: Double) {
            val a = 10.0.pow(db / 40)
            val w = 2 * Math.PI * minOf(hz, rate * 0.4) / rate
            val c = cos(w)
            val e = sqrt(2 * a) * sin(w)
            put(a * ((a + 1) + (a - 1) * c + e), -2 * a * ((a - 1) + (a + 1) * c), a * ((a + 1) + (a - 1) * c - e),
                (a + 1) - (a - 1) * c + e, 2 * ((a - 1) - (a + 1) * c), (a + 1) - (a - 1) * c - e)
        }

        fun lowShelf(hz: Double, db: Double, rate: Double) {
            val a = 10.0.pow(db / 40)
            val w = 2 * Math.PI * hz / rate
            val c = cos(w)
            val e = sqrt(2 * a) * sin(w)
            put(a * ((a + 1) - (a - 1) * c + e), 2 * a * ((a - 1) - (a + 1) * c), a * ((a + 1) - (a - 1) * c - e),
                (a + 1) + (a - 1) * c + e, -2 * ((a - 1) + (a + 1) * c), (a + 1) + (a - 1) * c - e)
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
        private const val LOW_HZ = 80.0
        /** What is below this comes back as its overtones, around [OVER_HZ], so loud. */
        private const val DEEP_HZ = 110.0
        private const val OVER_HZ = 170.0
        private const val OVER = 1.2f
        /** The middle that makes a thin cabinet sound like a box. */
        private const val BOX_HZ = 400.0
        private const val BOX_DB = -3.0
        private const val CLEAR_HZ = 3000.0
        private const val CLEAR_DB = 4.5
        private const val AIR_HZ = 8000.0
        private const val AIR_DB = 3.0
        private const val BODY_HZ = 150.0
        private const val BODY_DB = 4.0
        private const val FINE_HZ = 7500.0
        private const val FINE_DB = 2.0
        private const val VOICE_HZ = 1600.0
        private const val VOICE_DB = 3.5
        private const val VOICE_STRONG_DB = 6.0
        private const val RUMBLE_HZ = 180.0
        private const val RUMBLE_DB = -2.0
        private const val RUMBLE_STRONG_DB = -4.0
        private const val WEIGHT_HZ = 100.0
        private const val WEIGHT_DB = 3.0
        private const val ROOM_S = 0.013f
        private const val ROOM_HZ = 300.0
        private const val ROOM = 0.32f
        private const val ROOM_TALK = 0.1f
        /** With so much of the middle's loudness at its sides a film has room of its own. */
        private const val NARROW = 0.12f
        private const val LISTEN_S = 2f

        fun towards(now: Float, to: Float, step: Float) = if (now < to) minOf(to, now + step) else maxOf(to, now - step)
    }
}
