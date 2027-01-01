package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.BaseAudioProcessor
import com.nuvio.tv.ui.screens.player.GainAudioProcessor
import com.nuvio.tv.ui.screens.player.NightModeAudioProcessor
import com.nuvio.tv.ui.screens.player.PeakLimiter
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min

/**
 * "Filme göre ses" (21 Aralık): the film's character in its stereo sound, set by LeXia when a film
 * starts ([LeXiaPlayerActivity.EXTRA_SOUND]; empty: as mixed).
 *
 * - "wide": the space between the speakers opens (mid/side: the side, above the bass, raised), so
 *   a stereo or downmixed film fills the room; the bass stays in the middle, as mixers keep it, and
 *   gets some weight. A film with next to nothing at its sides (many dubs) is given a little room of its own.
 * - "dialogue": the middle, where voices sit, comes forward and the sides step back a little.
 *
 * "Akıllı diyalog" (25 Aralık): all that brings voices forward follows the film ([LeXiaVoiceSense]):
 * the whole of it while someone speaks, and what is around them steps back a little; once they are
 * done the music and the effects have their room again.
 *
 * Made to be heard (26 Aralık, the owner: "fark edilmiyor"): measured on a real film, each of these moved
 * the sound by 1 dB or so, which nobody hears. Someone speaking now stands 4 to 8 dB further before what is
 * around them, and "wide" opens the sides by 6. How loud all of it is, comes after ([LeXiaLoudness]).
 *
 * "LeXia Sinema Sesi" (26 Aralık): a film with more channels (5.1, 7.1) is mixed for the two speakers here
 * ([LeXiaSurround]), its voices from their own channel, and goes on as the stereo sound the rest works on.
 *
 * "Salon hissi" (26 Aralık): what is not a voice sounds on as in a cinema of the film's kind ([LeXiaHall]).
 *
 * A few multiplications a sample on the final PCM, no delay (Media3 would not account for one), so
 * nothing the TV feels. Sound sent on untouched to a sound system (passthrough) is not processed,
 * nor is any with every setting off ([ownMix]). Levels are kept: what is raised is balanced, and a loud
 * scene is held under full scale by turning it down for that moment, never cut or bent (24 Aralık:
 * the opened sides came after the limiter and were bent, up to 12 % of a loud scene was dirt).
 */
object LeXiaSoundCharacter {
    @Volatile var mode: String = ""

    /** "Salon hissi" ([LeXiaHall]) for the film playing: "wide" a large hall, "dialogue" a small one, "" none. */
    @Volatile var hall: String = ""

    /** "TV hoparlörü modu" is on and films are heard from the TV's own speakers ([LeXiaSoundPath]). */
    @Volatile var speaker: Boolean = false

    /** How far the TV is turned down (0: as usual, 1: very low), as it tells ([LeXiaTvVolume]); only the speaker mode asks. */
    @Volatile var quiet: Float = 0f

    /** How much voices come up (dB, 0 as mixed): their tones in a stereo film, their own channel in a 5.1 one. */
    @Volatile var voiceDb: Int = 0

    /** The sound playing now is stereo (or one channel) in the file itself; not known: false, and voices stay as mixed. */
    @Volatile var stereoSource: Boolean = false

    /** The sound is worked on here ([LeXiaSoundPath]): what has more or fewer than two channels is mixed to two from its next beginning on. */
    @Volatile var ownMix: Boolean = false

    /** The sound playing is mixed here ([ownMix] when it began): so many channels of it; 0: it is not. */
    @Volatile var mixes: Int = 0
        private set

    /** "Sesi yükselt" now (dB), as the player has it; [LeXiaLoudness] makes it. */
    @Volatile var louderDb: Int = 0

    /** "Farkı dinle": the film as it was mixed for a moment, with every setting as it is. */
    @Volatile var asMixed: Boolean = false

    /** Goes up with each piece of sound worked on: whether the settings are really heard is asked of this. */
    @Volatile var pieces: Int = 0
        private set

    /** Only the sound's own thread calls it. */
    internal fun worked() { pieces++ }

    /** What works on the sound of one audio sink, in this order; [louder] and [night] are the player's own, asked only whether they are on. */
    internal fun chain(louder: GainAudioProcessor, night: NightModeAudioProcessor): Array<AudioProcessor> =
        arrayOf(newProcessor(), LeXiaLoudness(louder, night))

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
    /** The sides 6 dB over the middle; as voices come most of that goes. */
    private val WIDE = Character(Gains(mid = 0.95f, side = 1.9f, bass = 0.95f), Gains(mid = 1f, side = 1.25f, bass = 1f))
    private val DIALOGUE = Gains(mid = 1.06f, side = 0.6f, bass = 0.85f).let { Character(PLAIN.towards(it, LeXiaSpeakerTone.ALWAYS), it) }
    /** What "Diyalog netleştirme" leaves of what is around someone who speaks: -3.5 dB, and "Güçlü" -7. */
    private const val STEP_BACK = 0.67f
    private const val STEP_FAR_BACK = 0.45f
    /** "dialogue" helps the voices as "Diyalog netleştirme › Hafif" does, at least. */
    private const val LEAST_DB = 3

    private fun stepBack(voiceDb: Int) = if (voiceDb >= 6) STEP_FAR_BACK else if (voiceDb > 0) STEP_BACK else 1f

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
        private val surround = LeXiaSurround()
        private val room = LeXiaHall()
        /** The sound that begins is mixed to two channels. Told once: the TV's way out is opened for so many. */
        private var folds = false

        override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
            val pcm = inputAudioFormat.encoding == C.ENCODING_PCM_16BIT || inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            val channels = inputAudioFormat.channelCount
            folds = pcm && channels != 2 && channels in 1..8 && ownMix
            mixes = if (folds) channels else 0
            return when {
                folds -> AudioProcessor.AudioFormat(inputAudioFormat.sampleRate, 2, inputAudioFormat.encoding)
                pcm && channels == 2 -> inputAudioFormat
                else -> AudioProcessor.AudioFormat.NOT_SET
            }
        }

        override fun isActive(): Boolean = super.isActive() && (folds || characterFor(mode) !== AS_MIXED || speaker || voiceDb > 0 || hall.isNotEmpty())

        /** Each step goes over the whole piece at once: several times lighter than sample by sample (24 Aralık). */
        override fun queueInput(inputBuffer: ByteBuffer) {
            if (!inputBuffer.hasRemaining()) return
            worked()
            val plain = asMixed
            val mode = if (plain) "" else mode
            val hall = if (plain) "" else hall
            val speaker = speaker && !plain
            val voiceDb = if (plain) 0 else voiceDb
            val channels = inputAudioFormat.channelCount
            val r = inputAudioFormat.sampleRate.takeIf { it > 0 } ?: 48000
            if (r != rate) {
                rate = r
                limiter.configure(r)
                sides.configure(r)
                lowCoef = 1f - exp(-2.0 * Math.PI * BASS_HZ / r).toFloat()
            }
            inputBuffer.order(ByteOrder.nativeOrder())
            val float = inputAudioFormat.encoding == C.ENCODING_PCM_FLOAT
            val sampleBytes = if (float) 4 else 2
            val n = inputBuffer.remaining() / (sampleBytes * channels)
            val output = replaceOutputBuffer(n * 2 * sampleBytes)
            output.order(ByteOrder.nativeOrder())
            if (n == 0) { inputBuffer.position(inputBuffer.limit()); output.flip(); return }
            if (m.size < n) { m = FloatArray(n); s = FloatArray(n) }
            if (channels != 2) readAll(inputBuffer, n, channels, float, r)
            else if (float) readFloat(inputBuffer, n) else read16(inputBuffer, n)
            // (Decoders give whole frames; a broken end is left out.)
            inputBuffer.position(inputBuffer.limit())
            val many = channels > 2
            // Voices with a channel of their own are listened to there, before anything is over them.
            val ownVoice = many && surround.ownVoice
            sense.hear(if (ownVoice) surround.centre else m, s, n, r)
            val most = n / (LeXiaSpeakerTone.RAMP_S * r)
            // Forward at once, back slowly: what is around does not breathe between two sentences.
            talk += (sense.talk - talk).coerceIn(-most / 3, most)
            val lift = if (mode == "dialogue") max(voiceDb, LEAST_DB) else voiceDb
            // A 5.1 film's voices are raised in its own voice channel; in stereo it is their tones that come up.
            val tones = if (many) !ownVoice else stereoSource
            tone.set(r, speaker, if (tones) lift else 0, mode == "wide", talk, if (plain) 0f else quiet)
            if (many) {
                mix(n, mode, speaker, if (ownVoice) lift else 0, if (ownVoice) 1f else stepBack(voiceDb), hall, r)
                tone.run(m, s, n)
            } else {
                tone.run(m, s, n)
                character(n, characterFor(mode), stepBack(voiceDb), 1f)
                if (room.front(hall, m, s, n, r, MIDDLE * (1f - talk))) room.answer(m, s, n, heard(hall) * STEREO)
            }
            hold(n)
            if (float) writeFloat(output, n) else write16(output, n)
            output.position(n * 2 * sampleBytes)
            output.flip()
        }

        /**
         * The film's channels to two. [lift]: "Diyalog netleştirme" for voices in a channel of their own, all
         * around them steps back while they speak and is as mixed when they are done; [back]: what the sides give
         * way when the voices are among them.
         */
        private fun mix(n: Int, mode: String, speaker: Boolean, lift: Int, back: Float, hall: String, rate: Int) {
            val around = 1f + (LeXiaSurround.back(lift) - 1f) * talk
            character(n, if (lift > 0 && mode == "dialogue") AS_MIXED else characterFor(mode), back, around)
            // The voice channel stays out of the hall; so do voices that are among the rest, as in stereo.
            val sounds = room.front(hall, m, s, n, rate, if (surround.ownVoice) 1f else MIDDLE * (1f - talk))
            if (sounds) surround.into(room, n, around)
            surround.join(
                m, s, n,
                voiceTo = 1f + (LeXiaSurround.up(lift) - 1f) * (LeXiaSpeakerTone.ALWAYS + (1f - LeXiaSpeakerTone.ALWAYS) * talk),
                backTo = around * (1f + (back - 1f) * talk),
                lowTo = if (speaker) LeXiaSurround.LOW else 0f,
                wideTo = if (mode == "wide" || speaker) 1f else 0f
            )
            if (sounds) room.answer(m, s, n, heard(hall))
        }

        /** How much of the hall is heard: less while someone speaks. */
        private fun heard(hall: String) = if (hall.isEmpty()) 0f else 1f - 0.5f * talk

        private fun readAll(from: ByteBuffer, n: Int, channels: Int, float: Boolean, rate: Int) {
            val all = n * channels
            // (Written back from as two channels, which are more than one.)
            val room = max(all, 2 * n)
            if (floats.size < room) floats = FloatArray(room)
            if (shorts.size < room && !float) shorts = ShortArray(room)
            val x = floats
            if (float) {
                from.asFloatBuffer().get(x, 0, all)
                for (i in 0 until all) if (!x[i].isFinite()) x[i] = 0f
            } else {
                val y = shorts
                from.asShortBuffer().get(y, 0, all)
                for (i in 0 until all) x[i] = y[i] * (1f / PCM16)
            }
            surround.split(x, n, channels, rate, m, s)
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

        /** The film's character: the middle, the side above the bass, and the level of both; [around]: of all of it. */
        private fun character(n: Int, to: Character, back: Float, around: Float) {
            val midTo = (to.quiet.mid + (to.talk.mid - to.quiet.mid) * talk) * around
            // Both ask what is around the voices to step back: the one that asks for more is followed, not both.
            val sideTalk = if (to === DIALOGUE) min(to.talk.side, back) else to.talk.side * back
            val sideQuiet = to.quiet.side * (1f - (1f - back) * LeXiaSpeakerTone.ALWAYS)
            val sideTo = (sideQuiet + (sideTalk - sideQuiet) * talk) * around
            val bassTo = (to.quiet.bass + (to.talk.bass - to.quiet.bass) * talk) * around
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
            surround.reset()
            room.reset()
            limiter.reset()
            sides.reset()
            atRest = true
        }

        override fun onReset() {
            onFlush()
            mid = 1f; side = 1f; bass = 1f
            if (folds) mixes = 0
            folds = false
        }
    }

    /** So much of a stereo film's middle goes into the hall while nobody speaks: voices missed there must not. */
    private const val MIDDLE = 0.5f
    /** Its sides alone are little to fill a hall with: as much of it is heard as in a 5.1 film. */
    private const val STEREO = 1.5f

    private const val PCM16 = 32768f
    private const val HALF16 = 0.5f / PCM16
    private const val ABOVE = 40_000
}
