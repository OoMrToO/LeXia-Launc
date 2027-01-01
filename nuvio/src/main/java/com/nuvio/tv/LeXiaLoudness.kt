package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.ui.screens.player.GainAudioProcessor
import com.nuvio.tv.ui.screens.player.NightModeAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/**
 * How loud the film is (26 Aralık): "Gece sesi", "Sesi yükselt" and the fuller sound of "TV hoparlörü modu",
 * the last thing done to it on its way to the speaker, for any number of channels.
 *
 * The player's own two are only asked whether they are on: its "louder" cuts whatever goes over full scale
 * flat (a loud scene at +6 dB crackled), and its night only raises what is quiet, explosions stay as loud.
 * Here one gain follows the film:
 *
 * - night: whispers come up, explosions really go down, talk stays about where it is. The bass is held
 *   back more than the rest: it is what goes through the walls.
 * - louder: what is quiet gets all of it, what is loud already less and less, so nothing is crushed. The bass
 *   is asked on its own (1 Ocak): a loud one took the whole lift back, and the voices over it went down by 3 dB.
 *
 * At the very end a limiter that looks as far ahead as the piece of sound it was given: it is down before
 * the peak comes, without a step. No delay (Media3 would not account for one).
 */
internal class LeXiaLoudness(private val louder: GainAudioProcessor, private val night: NightModeAudioProcessor) : BaseAudioProcessor() {
    /** [quiet]: a whisper goes up so much (dB), [loud]: an explosion so much (below zero: down). */
    private class Curve(val quiet: Float, val loud: Float) {
        /** [usual]: how loud this film mostly is, which is how loud its people talk. */
        fun at(level: Float, usual: Float): Float {
            val part = ((level - usual + WHISPER_DB) / (WHISPER_DB + BLAST_DB)).coerceIn(0f, 1.2f)
            // Near silence there is only hiss: it stays where it is.
            val heard = ((level - HISS_DB) / HISS_FADE_DB).coerceIn(0f, 1f)
            return (quiet + (loud - quiet) * part) * heard
        }
    }

    private var rate = 0
    private var channels = 0
    /** The film's loudness as it is followed (power), and what is being done to it (dB). */
    private var power = 0f
    /** How loud this film mostly is: some are mixed 10 dB louder than others, and night means the same in both. */
    private var usual = USUAL_DB
    private var nightDb = 0f
    private var louderDb = 0f
    /** The same without the bass: its loudness, and how much of "louder" it gets. */
    private var clearPower = 0f
    private var clearDb = 0f
    /** The gain, the bass's share of it and the limiter, as the last block ended. */
    private var gain = 1f
    private var deep = 1f
    private var bass = 1f
    private var held = 1f
    private var lowCoef = 0f
    private var low1 = FloatArray(0)
    private var low2 = FloatArray(0)
    /** Under [BASS_HZ] of each channel, and of what is left above it. */
    private var bassCoef = 0f
    private var bass1 = FloatArray(0)
    private var bass2 = FloatArray(0)
    private var basses = FloatArray(0)
    private var x = FloatArray(0)
    private var shorts = ShortArray(0)
    /** How far the limiter must be down in each block of the piece. */
    private var needs = FloatArray(0)

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat =
        when (inputAudioFormat.encoding) {
            C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
            else -> AudioProcessor.AudioFormat.NOT_SET
        }

    override fun isActive(): Boolean =
        super.isActive() && (louder.isGainEnabled() || night.isNightModeEnabled() || LeXiaSoundCharacter.speaker)

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (!inputBuffer.hasRemaining()) return
        LeXiaSoundCharacter.worked()
        val ch = inputAudioFormat.channelCount
        val r = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48000
        if (r != rate || ch != channels) {
            rate = r
            channels = ch
            lowCoef = 1f - exp(-2.0 * Math.PI * DEEP_HZ / r).toFloat()
            low1 = FloatArray(ch)
            low2 = FloatArray(ch)
            bassCoef = 1f - exp(-2.0 * Math.PI * BASS_HZ / r).toFloat()
            bass1 = FloatArray(ch)
            bass2 = FloatArray(ch)
        }
        val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
        val output = replaceOutputBuffer(inputBuffer.remaining())
        inputBuffer.order(ByteOrder.nativeOrder())
        output.order(ByteOrder.nativeOrder())
        val sampleBytes = if (float) 4 else 2
        val n = inputBuffer.remaining() / (sampleBytes * ch)
        val all = n * ch
        if (x.size < all) x = FloatArray(all)
        val x = x
        if (float) {
            inputBuffer.asFloatBuffer().get(x, 0, all)
            for (i in 0 until all) if (!x[i].isFinite()) x[i] = 0f
        } else {
            if (shorts.size < all) shorts = ShortArray(all)
            val s = shorts
            inputBuffer.asShortBuffer().get(s, 0, all)
            for (i in 0 until all) x[i] = s[i] * (1f / PCM16)
        }
        inputBuffer.position(inputBuffer.position() + all * sampleBytes)
        if (n > 0) work(x, n, ch)
        if (float) output.asFloatBuffer().put(x, 0, all)
        else {
            val s = shorts
            for (i in 0 until all) s[i] = ((x[i] * PCM16 + ABOVE + 0.5f).toInt() - ABOVE).toShort()
            output.asShortBuffer().put(s, 0, all)
        }
        output.position(all * sampleBytes)
        if (inputBuffer.hasRemaining()) output.put(inputBuffer)
        output.flip()
    }

    private fun work(x: FloatArray, n: Int, ch: Int) {
        val plain = LeXiaSoundCharacter.asMixed
        val curve = if (plain) null else CURVES[night.currentMode()]
        val up = if (plain) 0f else (if (louder.isGainEnabled()) LeXiaSoundCharacter.louderDb.coerceIn(0, 10) else 0) +
            (if (LeXiaSoundCharacter.speaker) FULLER_DB else 0f)
        val blocks = (n + BLOCK - 1) / BLOCK
        if (needs.size < blocks) needs = FloatArray(blocks)
        val nights = curve != null || deep != 1f
        val apart = up > 0f || bass != 1f
        if (apart && basses.size < n * ch) basses = FloatArray(n * ch)
        var most = 0f
        for (b in 0 until blocks) {
            val from = b * BLOCK
            val to = min(n, from + BLOCK)
            var sum = 0f
            for (i in from * ch until to * ch) sum += x[i] * x[i]
            val now = sum / ((to - from) * min(ch, 2))
            val part = (to - from).toFloat() / BLOCK
            power += (now - power) * follow(if (now > power) HEAR_MS else FORGET_MS, part)
            val level = 10 * log10(power + 1e-10f)
            if (level > SILENT_DB) usual = (usual + (level - usual) * follow(if (level > usual) LOUDER_MS else QUIETER_MS, part)).coerceIn(USUAL_DB - 8f, USUAL_DB + 8f)
            val wantNight = curve?.at(level, usual) ?: 0f
            nightDb += (wantNight - nightDb) * follow(if (wantNight < nightDb) DOWN_MS else UP_MS, part)
            // What is loud already gets less of the lift.
            louderDb = squeezed(louderDb, level, up, part)
            if (apart) {
                val clear = clear(x, from, to, ch) / ((to - from) * min(ch, 2))
                clearPower += (clear - clearPower) * follow(if (clear > clearPower) HEAR_MS else FORGET_MS, part)
                clearDb = squeezed(clearDb, 10 * log10(clearPower + 1e-10f), up, part)
            } else clearDb = louderDb
            val top = lift(x, from, to, ch, nights, apart,
                if (abs(nightDb + clearDb) < 0.01f) 1f else db(nightDb + clearDb),
                // (Never more of it for the bass than for the rest.)
                if (clearDb - louderDb < 0.02f) 1f else db(louderDb - clearDb),
                if (nightDb > 0.02f) db(-DEEP_UP * nightDb) else if (nightDb < -0.02f) db(DEEP_DOWN * nightDb) else 1f)
            needs[b] = if (top > CEILING) CEILING / top else 1f
            if (top > most) most = top
        }
        if (most > CEILING || held < 1f) hold(x, n, ch, blocks)
    }

    /** "Louder" now, on its way from [now]: [up], and less of it the louder ([level]) the film is there. */
    private fun squeezed(now: Float, level: Float, up: Float, part: Float): Float {
        val over = level + nightDb + up - FULL_DB
        val want = if (over > 0 && up > 0) max(0f, up - over * SQUEEZE) else up
        return now + (want - now) * follow(if (want < now) DOWN_MS else UP_MS, part)
    }

    /** One block without its bass (power, all channels); the bass itself goes into [basses]. */
    private fun clear(x: FloatArray, from: Int, to: Int, ch: Int): Float {
        val coef = bassCoef
        val basses = basses
        var sum = 0f
        for (c in 0 until ch) {
            var p = bass1[c]
            var q = bass2[c]
            var i = from * ch + c
            val end = to * ch
            while (i < end) {
                p += coef * (x[i] - p)
                basses[i] = p
                val h = x[i] - p
                q += coef * (h - q)
                val v = h - q
                sum += v * v
                i += ch
            }
            bass1[c] = p
            bass2[c] = q
        }
        return sum
    }

    /** One block with its gain and its bass, gliding there from the last one's; its highest sample. */
    private fun lift(x: FloatArray, from: Int, to: Int, ch: Int, nights: Boolean, apart: Boolean, gainTo: Float, bassTo: Float, deepTo: Float): Float {
        var g = gain
        var j = bass
        val dj = (bassTo - j) / (to - from)
        // (Most of a film has no loud bass: nothing is done to it then.)
        val bassy = apart && (j != 1f || bassTo != 1f)
        bass = bassTo
        var k = deep
        val dg = (gainTo - g) / (to - from)
        val dk = (deepTo - k) / (to - from)
        gain = gainTo
        deep = deepTo
        val coef = lowCoef
        val low1 = low1; val low2 = low2
        var top = 0f
        var i = from * ch
        for (f in from until to) {
            g += dg; k += dk; j += dj
            for (c in 0 until ch) {
                var v = x[i]
                if (nights) {
                    val p = low1[c] + coef * (v - low1[c])
                    val q = low2[c] + coef * (p - low2[c])
                    low1[c] = p
                    low2[c] = q
                    v += (k - 1f) * q
                }
                if (bassy) v += (j - 1f) * basses[i]
                v *= g
                x[i++] = v
                val a = abs(v)
                if (a > top) top = a
            }
        }
        return top
    }

    /** Nothing over full scale: down by the end of a block for the next one's peak; the first one's is met at once. */
    private fun hold(x: FloatArray, n: Int, ch: Int, blocks: Int) {
        val release = follow(LET_GO_MS, 1f)
        for (b in 0 until blocks) {
            val from = b * BLOCK
            val to = min(n, from + BLOCK)
            var h = min(held, needs[b])
            held = min(min(needs[b], if (b + 1 < blocks) needs[b + 1] else 1f), h + (1f - h) * release)
            if (h == 1f && held == 1f) continue
            if (held > 0.9999f && needs[b] == 1f) held = 1f
            val dh = (held - h) / (to - from)
            var i = from * ch
            for (f in from until to) {
                h += dh
                for (c in 0 until ch) x[i++] *= h
            }
        }
    }

    /** How far to go towards something in a block ([part] of a whole one), to be mostly there in [ms]. */
    private fun follow(ms: Float, part: Float) = min(1f, part * BLOCK * 1000f / (ms * rate + BLOCK * 500f))

    private fun db(v: Float) = 10f.pow(v / 20f)

    override fun onFlush() {
        power = 0f
        clearPower = 0f
        bass1.fill(0f)
        bass2.fill(0f)
        // After a jump in the film: where it was left, not from silence, so the first word does not swell.
        held = 1f
        low1.fill(0f)
        low2.fill(0f)
    }

    override fun onReset() {
        onFlush()
        usual = USUAL_DB
        nightDb = 0f; louderDb = 0f; clearDb = 0f
        gain = 1f; deep = 1f; bass = 1f
    }

    private companion object {
        const val PCM16 = 32768f
        const val ABOVE = 40_000
        const val CEILING = 0.97f
        /** 1.3 ms. */
        const val BLOCK = 64
        const val DEEP_HZ = 120.0
        /** Voices begin to be told from the bass here. */
        const val BASS_HZ = 250.0
        /** Where a film's usual loudness (rms) is taken to be until it is heard; below [SILENT_DB] nothing tells of it. */
        const val USUAL_DB = -24f
        const val SILENT_DB = -48f
        const val LOUDER_MS = 40_000f
        const val QUIETER_MS = 20_000f
        /** A whisper is so far below the usual, an explosion so far above it. */
        const val WHISPER_DB = 14f
        const val BLAST_DB = 14f
        const val HISS_DB = -72f
        const val HISS_FADE_DB = 14f
        /** So much of what a whisper gets, the bass does not; so much more than the rest it goes down. */
        const val DEEP_UP = 0.6f
        const val DEEP_DOWN = 0.4f
        /** Above this what is made louder is squeezed, so much of each dB. */
        const val FULL_DB = -13f
        const val SQUEEZE = 0.65f
        /** "TV hoparlörü modu" alone. */
        const val FULLER_DB = 3f
        const val HEAR_MS = 12f
        const val FORGET_MS = 220f
        const val DOWN_MS = 12f
        const val UP_MS = 320f
        const val LET_GO_MS = 90f

        val CURVES = mapOf(
            NightMode.LIGHT to Curve(quiet = 6.5f, loud = -3f),
            NightMode.MEDIUM to Curve(quiet = 10f, loud = -5f),
            NightMode.STRONG to Curve(quiet = 15f, loud = -7.5f)
        )
    }
}
