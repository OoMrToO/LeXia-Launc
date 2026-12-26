package com.nuvio.tv

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.pow

/**
 * "Salon hissi" (26 Aralık, the owner: "1,2ok"): the music and the effects of a film sound on as in a cinema, a large
 * one for spectacle, a small one for stories led by talk; [SoundCharacter]'s own two kinds. The voices never go
 * in, so they stay as near and as clear as they were: a 5.1 film has them in a channel of their own; in stereo
 * they are in the middle, of which little goes in, and nothing while someone speaks. [LeXiaSoundCharacter] calls it.
 *
 * Eight delays feeding one another, after three short ones that make a clap a wash and not a row of claps; their
 * lengths were chosen of several hundred for the evenest tone and two ears that hear different things. It works
 * on every second sample: a hall has nothing up there to be heard, and the TV has half the work.
 */
internal class LeXiaHall {
    private class Room(val seconds: Float, val dampHz: Float, val aheadMs: Float, val level: Float, val ms: FloatArray, val left: FloatArray, val right: FloatArray)

    private var room: Room? = null
    private var rate = 0
    private val lines = Array(8) { FloatArray(0) }
    private val at = IntArray(8)
    private val fall = FloatArray(8)
    private val soft = FloatArray(8)
    private var damp = 0f
    /** The three short delays of each ear, and the way from the screen to the walls. */
    private val passes = Array(6) { FloatArray(0) }
    private val passAt = IntArray(6)
    private var aheadLeft = FloatArray(0)
    private var aheadRight = FloatArray(0)
    private var aheadAt = 0
    private var deep = 0f
    private var deepLeft = 0f
    private var deepRight = 0f

    /** What goes in of the piece being worked on, left and right. */
    private var left = FloatArray(0)
    private var right = FloatArray(0)
    private var midGain = 0f
    /** What comes out, 0 to 1: a change is never a jump. */
    private var out = 0f

    // Between two pieces: the last samples in, and out.
    private var odd = false
    private var inLeft1 = 0f
    private var inLeft2 = 0f
    private var inRight1 = 0f
    private var inRight2 = 0f
    private var wasLeft = 0f
    private var wasRight = 0f
    private var nowLeft = 0f
    private var nowRight = 0f
    /** So many samples nothing went in: once it has died away there is nothing to do. */
    private var still = 0
    private var empty = true

    /** The front goes in: the middle [m] at [middle], the side [s] whole. [kind] "wide", "dialogue" or "" (no hall); false: nothing to do. */
    fun front(kind: String, m: FloatArray, s: FloatArray, n: Int, sampleRate: Int, middle: Float): Boolean {
        val to = when (kind) { "wide" -> LARGE; "dialogue" -> SMALL; else -> null }
        if (to == null && out == 0f) { if (!empty) reset(); return false }
        if (to != null && (to !== room || rate != sampleRate)) build(to, sampleRate)
        if (left.size < n) { left = FloatArray(n); right = FloatArray(n) }
        val l = left
        val r = right
        var g = midGain
        val d = (middle - g) / n
        for (i in 0 until n) {
            g += d
            val a = m[i] * g
            l[i] = a + s[i]
            r[i] = a - s[i]
        }
        midGain = middle
        return true
    }

    /** What is behind the viewer goes in too, [by] so loud. */
    fun behind(l: FloatArray, r: FloatArray, n: Int, by: Float) {
        val a = left
        val b = right
        for (i in 0 until n) { a[i] += l[i] * by; b[i] += r[i] * by }
    }

    /** The hall's answer on top of the middle [m] and the side [s], [loud] so much of it (0 to 1). */
    fun answer(m: FloatArray, s: FloatArray, n: Int, loud: Float) {
        val to = room ?: return
        var top = 0f
        for (i in 0 until n) { val p = abs(left[i]) + abs(right[i]); if (p > top) top = p }
        still = if (top > SILENT) 0 else (still + n).coerceAtMost(Int.MAX_VALUE / 2)
        if (still > rate * to.seconds * 2) {
            if (!empty) reset()
            out = loud
            return
        }
        empty = false
        var g = out * to.level * 0.5f
        val dg = (loud * to.level * 0.5f - g) / n
        out = loud
        val l = left
        val r = right
        for (i in 0 until n) {
            val a = l[i]
            val b = r[i]
            val x: Float
            val y: Float
            if (odd) {
                wasLeft = nowLeft
                wasRight = nowRight
                step(0.25f * (inLeft2 + a) + 0.5f * inLeft1, 0.25f * (inRight2 + b) + 0.5f * inRight1)
                x = 0.5f * (wasLeft + nowLeft)
                y = 0.5f * (wasRight + nowRight)
            } else {
                x = nowLeft
                y = nowRight
            }
            odd = !odd
            inLeft2 = inLeft1; inLeft1 = a
            inRight2 = inRight1; inRight1 = b
            g += dg
            m[i] += (x + y) * g
            s[i] += (x - y) * g
        }
    }

    /** One sample of the hall, at half the film's rate. */
    private fun step(l: Float, r: Float) {
        // Its bass stays out: small speakers only boom with it.
        deepLeft += deep * (l + ABOVE - deepLeft)
        deepRight += deep * (r + ABOVE - deepRight)
        var a = aheadLeft[aheadAt]
        var b = aheadRight[aheadAt]
        aheadLeft[aheadAt] = l - deepLeft
        aheadRight[aheadAt] = r - deepRight
        if (++aheadAt == aheadLeft.size) aheadAt = 0
        for (k in 0 until 3) { a = pass(k, a); b = pass(k + 3, b) }
        val z = soft
        val c = damp
        for (k in 0 until 8) z[k] += c * (lines[k][at[k]] * fall[k] - z[k])
        nowLeft = z[0] - z[2] + z[4] - z[6]
        nowRight = z[1] - z[3] + z[5] - z[7]
        // Each goes on into all the others, none louder than it came.
        val p0 = z[0] + z[1]; val p1 = z[0] - z[1]; val p2 = z[2] + z[3]; val p3 = z[2] - z[3]
        val p4 = z[4] + z[5]; val p5 = z[4] - z[5]; val p6 = z[6] + z[7]; val p7 = z[6] - z[7]
        val q0 = p0 + p2; val q1 = p1 + p3; val q2 = p0 - p2; val q3 = p1 - p3
        val q4 = p4 + p6; val q5 = p5 + p7; val q6 = p4 - p6; val q7 = p5 - p7
        a *= 0.5f
        b *= 0.5f
        put(0, (q0 + q4) * EIGHTH + a); put(1, (q1 + q5) * EIGHTH + b)
        put(2, (q2 + q6) * EIGHTH + a); put(3, (q3 + q7) * EIGHTH + b)
        put(4, (q0 - q4) * EIGHTH + a); put(5, (q1 - q5) * EIGHTH + b)
        put(6, (q2 - q6) * EIGHTH + a); put(7, (q3 - q7) * EIGHTH + b)
    }

    private fun put(k: Int, x: Float) {
        val line = lines[k]
        val i = at[k]
        line[i] = x
        at[k] = if (i + 1 == line.size) 0 else i + 1
    }

    private fun pass(k: Int, x: Float): Float {
        val line = passes[k]
        val i = passAt[k]
        val old = line[i]
        val kept = x + PASS * old
        line[i] = kept
        passAt[k] = if (i + 1 == line.size) 0 else i + 1
        return old - PASS * kept
    }

    private fun build(to: Room, sampleRate: Int) {
        room = to
        rate = sampleRate
        val half = sampleRate / 2f
        fun long(ms: Float) = (ms * half / 1000).toInt().coerceAtLeast(1)
        for (k in 0 until 8) {
            lines[k] = FloatArray(long(to.ms[k]))
            fall[k] = 10f.pow(-3f * lines[k].size / half / to.seconds)
        }
        for (k in 0 until 3) { passes[k] = FloatArray(long(to.left[k])); passes[k + 3] = FloatArray(long(to.right[k])) }
        aheadLeft = FloatArray(long(to.aheadMs))
        aheadRight = FloatArray(aheadLeft.size)
        damp = 1f - exp(-2 * PI * to.dampHz / half).toFloat()
        deep = 1f - exp(-2 * PI * DEEP_HZ / half).toFloat()
        reset()
    }

    fun reset() {
        lines.forEach { it.fill(0f) }
        passes.forEach { it.fill(0f) }
        aheadLeft.fill(0f); aheadRight.fill(0f)
        at.fill(0); passAt.fill(0); soft.fill(0f)
        aheadAt = 0
        deepLeft = 0f; deepRight = 0f
        odd = false
        inLeft1 = 0f; inLeft2 = 0f; inRight1 = 0f; inRight2 = 0f
        wasLeft = 0f; wasRight = 0f; nowLeft = 0f; nowRight = 0f
        still = 0
        empty = true
        out = 0f
    }

    private companion object {
        const val DEEP_HZ = 200.0
        const val SILENT = 1e-5f
        const val PASS = 0.62f
        /** Never quite nothing: numbers fading towards it are many times slower to work with. */
        const val ABOVE = 1e-18f
        const val EIGHTH = 0.35355338f

        /** Spectacle: a large cinema, a second and more until it is still. */
        val LARGE = Room(
            1.1f, 5200f, 18f, 0.43f, floatArrayOf(27.77f, 36.14f, 40.25f, 47.12f, 20.16f, 32.52f, 24.62f, 44.80f),
            floatArrayOf(4.7f, 8.3f, 13.1f), floatArrayOf(5.3f, 7.7f, 12.3f)
        )
        /** Stories led by talk: a small one, near walls and soon still. */
        val SMALL = Room(
            0.45f, 6500f, 8f, 0.34f, floatArrayOf(19.74f, 15.04f, 11.39f, 10.35f, 17.17f, 13.39f, 23.70f, 21.55f),
            floatArrayOf(2.9f, 5.3f, 8.3f), floatArrayOf(3.3f, 4.7f, 7.9f)
        )
    }
}
