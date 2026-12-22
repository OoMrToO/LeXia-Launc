package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.tanh

/**
 * "Filme göre ses" (21 Aralık): the film's character in its stereo sound, set by LeXia when a film
 * starts ([LeXiaPlayerActivity.EXTRA_SOUND]; empty: as mixed).
 *
 * - "wide": the space between the speakers opens (mid/side: the side, above the bass, raised), so
 *   a stereo or downmixed film fills the room; the bass stays in the middle, as mixers keep it.
 * - "dialogue": the middle, where voices sit, comes forward and the sides step back a little.
 *
 * A few multiplications a sample on the final stereo PCM, no delay (Media3 would not account for
 * one), so nothing the TV feels. Sound sent on untouched to a sound system (passthrough) and more
 * than two channels are not processed. Levels are kept: what is raised is balanced and softly held
 * under full scale, never clipped hard.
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

    internal class Gains(val mid: Float, val side: Float, val out: Float)

    /** Mid gain, side gain (above the bass) and output level for [mode]; null as mixed. */
    internal fun gainsFor(mode: String): Gains? = when (mode) {
        "wide" -> Gains(mid = 1.0f, side = 1.55f, out = 0.92f)
        "dialogue" -> Gains(mid = 1.26f, side = 0.78f, out = 0.88f)
        else -> null
    }

    /** Held softly under full scale: untouched up to 0.9, then bent towards 1. */
    internal fun soft(x: Float): Float {
        val a = abs(x)
        if (a <= KNEE) return x
        val bent = KNEE + (1f - KNEE) * tanh((a - KNEE) / (1f - KNEE))
        return if (x < 0) -bent else bent
    }

    private const val KNEE = 0.9f
    private const val PCM16 = 32768f
    /** Below this the side is left as it is: low bass stays centred. */
    private const val BASS_HZ = 160f

    private class Processor : BaseAudioProcessor() {
        private var lowSide = 0f
        private var lowCoef = 0f
        // Ramped from the last gains so a change is never a jump.
        private var mid = 1f
        private var side = 1f
        private var out = 1f
        private val tone = LeXiaSpeakerTone()

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            if (inputAudioFormat.channelCount != 2) return AudioProcessor.AudioFormat.NOT_SET
            return when (inputAudioFormat.encoding) {
                C.ENCODING_PCM_16BIT, C.ENCODING_PCM_FLOAT -> inputAudioFormat
                else -> AudioProcessor.AudioFormat.NOT_SET
            }
        }

        override fun isActive(): Boolean = super.isActive() && (gainsFor(mode) != null || speaker || voiceDb > 0)

        override fun queueInput(inputBuffer: ByteBuffer) {
            if (!inputBuffer.hasRemaining()) return
            val output = replaceOutputBuffer(inputBuffer.remaining())
            val target = gainsFor(mode) ?: Gains(1f, 1f, 1f)
            val rate = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48000
            lowCoef = 1f - exp(-2.0 * Math.PI * BASS_HZ / rate).toFloat()
            // "dialogue" already brings the voices of the middle forward: not twice.
            tone.set(rate, speaker, if (stereoSource && mode != "dialogue") voiceDb else 0)
            inputBuffer.order(ByteOrder.nativeOrder())
            output.order(ByteOrder.nativeOrder())
            val isFloat = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            val frameBytes = if (isFloat) 8 else 4
            val frames = (inputBuffer.remaining() / frameBytes).coerceAtLeast(1)
            val dMid = (target.mid - mid) / frames
            val dSide = (target.side - side) / frames
            val dOut = (target.out - out) / frames
            while (inputBuffer.remaining() >= frameBytes) {
                var l = if (isFloat) inputBuffer.float else inputBuffer.short / PCM16
                var r = if (isFloat) inputBuffer.float else inputBuffer.short / PCM16
                if (!l.isFinite()) l = 0f
                if (!r.isFinite()) r = 0f
                mid += dMid; side += dSide; out += dOut
                tone.run((l + r) * 0.5f, (l - r) * 0.5f)
                val m = tone.mid
                val s = tone.side
                lowSide += lowCoef * (s - lowSide)
                val s2 = lowSide + (s - lowSide) * side
                val m2 = m * mid
                val nl = soft((m2 + s2) * out)
                val nr = soft((m2 - s2) * out)
                if (isFloat) {
                    output.putFloat(nl); output.putFloat(nr)
                } else {
                    output.putShort((nl * PCM16).toInt().coerceIn(-32768, 32767).toShort())
                    output.putShort((nr * PCM16).toInt().coerceIn(-32768, 32767).toShort())
                }
            }
            if (inputBuffer.hasRemaining()) output.put(inputBuffer)
            output.flip()
        }

        override fun onFlush() {
            lowSide = 0f
            tone.reset()
        }

        override fun onReset() {
            lowSide = 0f
            tone.reset()
            mid = 1f; side = 1f; out = 1f
        }
    }
}
