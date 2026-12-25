package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.nuvio.tv.ui.screens.player.PeakLimiter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max

/**
 * "Filme göre ses" (21 Aralık): the film's character in its stereo sound, set by LeXia when a film
 * starts ([LeXiaPlayerActivity.EXTRA_SOUND]; empty: as mixed).
 *
 * - "wide": the space between the speakers opens (mid/side: the side, above the bass, raised), so
 *   a stereo or downmixed film fills the room; the bass stays in the middle, as mixers keep it.
 * - "dialogue": the middle, where voices sit, comes forward and the sides step back a little.
 *
 * "Akıllı diyalog" (25 Aralık): all that brings voices forward follows the film ([LeXiaVoiceSense]):
 * the whole of it while someone speaks, and what is around them steps back a little; once they are
 * done the music and the effects have their room again.
 *
 * A few multiplications a sample on the final stereo PCM, no delay (Media3 would not account for
 * one), so nothing the TV feels. Sound sent on untouched to a sound system (passthrough) and more
 * than two channels are not processed. Levels are kept: what is raised is balanced, and a loud
 * scene is held under full scale by turning it down for that moment, never cut or bent (24 Aralık:
 * the opened sides came after the limiter and were bent, up to 12 % of a loud scene was dirt).
 */
object LeXiaSoundCharacter {
    @Volatile var mode: String = ""

    /** "TV hoparlörü modu" is on and films are heard from the TV's own speakers ([LeXiaSoundPath]). */
    @Volatile var speaker: Boolean = false

    /** How much voices come up in a stereo film (dB, 0 as mixed); a 5.1 film has its own voice channel for it. */
    @Volatile var voiceDb: Int = 0

    /** The sound playing now is stereo in the file itself; not known: false, and voices stay as mixed. */
    @Volatile var stereoSource: Boolean = false

    /** A processor for one audio sink (each player its own; they all follow [mode]). */
    fun newProcessor(): AudioProcessor = Processor()

    /** How loud the middle comes out, the sides (above the bass) and the bass at the sides. */
    private class Gains(val mid: Float, val side: Float, val bass: Float) {
        /** [part] of the way from here to [to]. */
        fun towards(to: Gains, part: Float) =
            Gains(mid + (to.mid - mid) * part, side + (to.side - side) * part, bass + (to.bass - bass) * part)
    }

    /** What a film sounds like while nobody speaks, and while someone does. */
    private class Character(val quiet: Gains, val talk: Gains)

    private val PLAIN = Gains(1f, 1f, 1f)
    private val AS_MIXED = Character(PLAIN, PLAIN)
    /** The sides 3.8 dB over the middle; as voices come, most of that goes and they are as loud as mixed. */
    private val WIDE = Character(Gains(mid = 0.92f, side = 1.426f, bass = 0.92f), Gains(mid = 1f, side = 1.15f, bass = 1f))
    private val DIALOGUE = Gains(mid = 1.109f, side = 0.686f, bass = 0.88f).let { Character(PLAIN.towards(it, LeXiaSpeakerTone.ALWAYS), it) }
    /** What "Diyalog netleştirme" and the speaker mode leave of the sides while someone speaks (-1.5 dB). */
    private const val STEP_BACK = 0.84f

    private fun characterFor(mode: String): Character = when (mode) {
        "wide" -> WIDE
        "dialogue" -> DIALOGUE
        else -> AS_MIXED
    }

    /** The highest a sample may go. */
    private const val CEILING = 0.97f
    /** Held as long as Kodi's own mixer does, so a deep bass note does not wobble. */
    private const val HOLD_MS = 25f
    /** Below this the side is left as it is: low bass stays centred. */
    private const val BASS_HZ = 160f

    private class Processor : BaseAudioProcessor() {
        private val tone = LeXiaSpeakerTone()
        private val limiter = PeakLimiter(ceiling = CEILING, holdMs = HOLD_MS)
        private val sides = PeakLimiter(ceiling = CEILING, holdMs = HOLD_MS)
        /** Nothing is being held down since the last piece. */
        private var atRest = true
        private var rate = 0
        private var lowSide = 0f
        private var lowCoef = 0f
        private val sense = LeXiaVoiceSense()
        /** How surely someone speaks (0 to 1), as the sound follows it: gliding, never at once. */
        private var talk = 0f
        // The gains now: each piece starts from the last one's, so a change is never a jump.
        private var mid = 1f
        private var side = 1f
        private var bass = 1f
        // The piece being worked on, as the film's samples and as middle and side.
        private var floats = FloatArray(0)
        private var shorts = ShortArray(0)
        private var m = FloatArray(0)
        private var s = FloatArray(0)

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
            return when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
                else -> AudioProcessor.AudioFormat.NOT_SET
            }
        }

        override fun isActive(): Boolean = super.isActive() && (characterFor(mode) !== AS_MIXED || speaker || voiceDb > 0)

        /** Each step goes over the whole piece at once: several times lighter than sample by sample (24 Aralık). */
        override fun queueInput(inputBuffer: ByteBuffer) {
            if (!inputBuffer.hasRemaining()) return
            val output = replaceOutputBuffer(inputBuffer.remaining())
            val r = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48000
            if (r != rate) {
                rate = r
                limiter.configure(r)
                sides.configure(r)
                lowCoef = 1f - exp(-2.0 * Math.PI * BASS_HZ / r).toFloat()
            }
            inputBuffer.order(ByteOrder.nativeOrder())
            output.order(ByteOrder.nativeOrder())
            val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            val frameBytes = if (float) 8 else 4
            val n = inputBuffer.remaining() / frameBytes
            if (m.size < n) { m = FloatArray(n); s = FloatArray(n) }
            if (float) readFloat(inputBuffer, n) else read16(inputBuffer, n)
            inputBuffer.position(inputBuffer.position() + n * frameBytes)
            sense.hear(m, s, n, r)
            val most = n / (LeXiaSpeakerTone.RAMP_S * r)
            talk += (sense.talk - talk).coerceIn(-most, most)
            // "dialogue" already brings the voices of the middle forward: not twice.
            tone.set(r, speaker, if (stereoSource && mode != "dialogue") voiceDb else 0, talk)
            tone.run(m, s, n)
            character(n)
            hold(n)
            if (float) writeFloat(output, n) else write16(output, n)
            output.position(n * frameBytes)
            if (inputBuffer.hasRemaining()) output.put(inputBuffer)
            output.flip()
        }

        private fun read16(from: ByteBuffer, n: Int) {
            if (shorts.size < 2 * n) shorts = ShortArray(2 * n)
            val x = shorts; val m = m; val s = s
            from.asShortBuffer().get(x, 0, 2 * n)
            for (i in 0 until n) {
                val l = x[2 * i] * HALF16
                val r = x[2 * i + 1] * HALF16
                m[i] = l + r
                s[i] = l - r
            }
        }

        private fun readFloat(from: ByteBuffer, n: Int) {
            if (floats.size < 2 * n) floats = FloatArray(2 * n)
            val x = floats; val m = m; val s = s
            from.asFloatBuffer().get(x, 0, 2 * n)
            for (i in 0 until n) {
                var l = x[2 * i] * 0.5f
                var r = x[2 * i + 1] * 0.5f
                if (!l.isFinite()) l = 0f
                if (!r.isFinite()) r = 0f
                m[i] = l + r
                s[i] = l - r
            }
        }

        /** The film's character: the middle, the side above the bass, and the level of both. */
        private fun character(n: Int) {
            val to = characterFor(mode)
            val back = if (voiceDb > 0 && to !== DIALOGUE) STEP_BACK else 1f
            val midTo = to.quiet.mid + (to.talk.mid - to.quiet.mid) * talk
            val sideTo = to.quiet.side + (to.talk.side * back - to.quiet.side) * talk
            val bassTo = to.quiet.bass + (to.talk.bass - to.quiet.bass) * talk
            if (mid == 1f && side == 1f && bass == 1f && midTo == 1f && sideTo == 1f && bassTo == 1f) return
            var a = mid
            var high = side
            var low = bass - side
            val da = (midTo - a) / n
            val dHigh = (sideTo - high) / n
            val dLow = (bassTo - sideTo - low) / n
            mid = midTo
            side = sideTo
            bass = bassTo
            val m = m; val s = s
            val coef = lowCoef
            var deep = lowSide
            for (i in 0 until n) {
                a += da; high += dHigh; low += dLow
                val x = s[i]
                deep += coef * (x - deep)
                m[i] *= a
                s[i] = x * high + deep * low
            }
            lowSide = deep
        }

        /**
         * Nothing over full scale. Too loud, the opened sides give way first, down to as they were
         * mixed, so the voices in the middle stay as loud; what is still too much is turned down as
         * one. Most of a film never comes here: one look at its highest sample is all it costs.
         */
        private fun hold(n: Int) {
            val m = m; val s = s
            var top = 0f
            for (i in 0 until n) {
                val p = abs(m[i]) + abs(s[i])
                if (p > top) top = p
            }
            if (top <= CEILING && atRest) return
            val least = mid / max(side, mid)
            var g = 1f
            var w = 1f
            for (i in 0 until n) {
                val a = m[i]
                var b = s[i]
                if (least < 1f) {
                    val room = CEILING - abs(a)
                    w = sides.gainFor(if (abs(b) > room) CEILING / max(room / abs(b), least) else CEILING)
                    b *= w
                }
                g = limiter.gainFor(abs(a) + abs(b))
                m[i] = a * g
                s[i] = b * g
            }
            atRest = g == 1f && w == 1f
        }

        private fun write16(to: ByteBuffer, n: Int) {
            val x = shorts; val m = m; val s = s
            for (i in 0 until n) {
                // Rounded: with the rest cut off, the quietest sounds came out rough or not at all.
                // (Moved above zero first, so toInt() rounds alike on both sides of silence.)
                x[2 * i] = (((m[i] + s[i]) * PCM16 + ABOVE + 0.5f).toInt() - ABOVE).toShort()
                x[2 * i + 1] = (((m[i] - s[i]) * PCM16 + ABOVE + 0.5f).toInt() - ABOVE).toShort()
            }
            to.asShortBuffer().put(x, 0, 2 * n)
        }

        private fun writeFloat(to: ByteBuffer, n: Int) {
            val x = floats; val m = m; val s = s
            for (i in 0 until n) {
                x[2 * i] = m[i] + s[i]
                x[2 * i + 1] = m[i] - s[i]
            }
            to.asFloatBuffer().put(x, 0, 2 * n)
        }

        override fun onFlush() {
            lowSide = 0f
            sense.reset()
            talk = 0f
            tone.reset()
            limiter.reset()
            sides.reset()
            atRest = true
        }

        override fun onReset() {
            onFlush()
            mid = 1f; side = 1f; bass = 1f
        }
    }

    private const val PCM16 = 32768f
    private const val HALF16 = 0.5f / PCM16
    private const val ABOVE = 40_000
}
