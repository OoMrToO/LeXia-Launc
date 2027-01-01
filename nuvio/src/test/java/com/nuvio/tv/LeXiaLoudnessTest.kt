package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.ui.screens.player.GainAudioProcessor
import com.nuvio.tv.ui.screens.player.NightModeAudioProcessor
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.log10
import kotlin.math.sin
import kotlin.math.sqrt

/** "Gece sesi", "Sesi yükselt" and the fuller sound of the speaker mode: how loud the film comes out (26 Aralık). */
class LeXiaLoudnessTest {
    @After fun reset() {
        LeXiaSoundCharacter.speaker = false
        LeXiaSoundCharacter.louderDb = 0
        LeXiaSoundCharacter.asMixed = false
    }

    private fun processor(night: NightMode = NightMode.OFF, up: Int = 0): AudioProcessor {
        LeXiaSoundCharacter.louderDb = up
        return LeXiaSoundCharacter.chain(GainAudioProcessor().apply { setGainDb(up) }, NightModeAudioProcessor().apply { setMode(night) }).last()
    }

    /** [film] (a sample of its left speaker by its number) through [p], [ch] speakers alike, pieces of [piece] frames. */
    private fun run(p: AudioProcessor, frames: Int, ch: Int = 2, piece: Int = 1024, film: (Int) -> Float): FloatArray {
        p.configure(AudioProcessor.AudioFormat(48000, ch, C.ENCODING_PCM_FLOAT))
        p.flush()
        assertTrue(p.isActive)
        val out = FloatArray(frames)
        for (at in 0 until frames step piece) {
            val n = minOf(piece, frames - at)
            val b = ByteBuffer.allocateDirect(n * 4 * ch).order(ByteOrder.nativeOrder())
            for (i in at until at + n) repeat(ch) { b.putFloat(film(i)) }
            b.flip()
            p.queueInput(b)
            assertFalse(b.hasRemaining())
            val o = p.output
            assertEquals(n * 4 * ch, o.remaining())
            for (i in at until at + n) { out[i] = o.float; repeat(ch - 1) { assertEquals(out[i], o.float, 0f) } }
        }
        return out
    }

    private fun tone(hz: Double, db: Double) = { i: Int -> (10.0.pow20(db) * sqrt(2.0) * sin(2 * Math.PI * hz * i / 48000)).toFloat() }
    private fun Double.pow20(db: Double) = Math.pow(this, db / 20)
    /** The loudness of [x] in seconds [from] to [to] (dB, rms). */
    private fun level(x: FloatArray, from: Double, to: Double): Double =
        20 * log10(sqrt(((from * 48000).toInt() until (to * 48000).toInt()).map { x[it].toDouble() * x[it] }.average()))

    /**
     * (A tone is steadier than talk, whose syllables are heard some 4 dB louder than it is on the whole: on a real film
     * talk came out within 1.5 dB of where it was.)
     * Talk, then a whisper, an explosion, and talk again; how much each comes up (dB). */
    private fun night(mode: NightMode, usual: Double, hz: Double = 700.0): List<Double> {
        val talk = tone(hz, usual); val whisper = tone(hz, usual - 16); val blast = tone(hz, usual + 13)
        val out = run(processor(mode), 48_000 * 32) { i -> when { i < 48_000 * 20 -> talk; i < 48_000 * 24 -> whisper; i < 48_000 * 28 -> blast; else -> talk }(i) }
        return listOf(level(out, 18.0, 20.0) - usual, level(out, 22.0, 24.0) - (usual - 16), level(out, 26.0, 28.0) - (usual + 13), level(out, 30.5, 32.0) - usual)
    }

    @Test fun atNightWhispersComeUpAndExplosionsGoDown() {
        var least = 0.0
        for (mode in listOf(NightMode.LIGHT, NightMode.MEDIUM, NightMode.STRONG)) {
            val (talk, whisper, blast, after) = night(mode, -26.0)
            assertTrue("$mode talk $talk, after $after", talk in 0.0..5.0 && after in -1.0..5.0)
            assertTrue("$mode blast $blast", blast < -1.5)
            assertTrue("$mode: whisper $whisper, blast $blast", whisper - blast > least + 3)
            least = whisper - blast
        }
        assertTrue("strong only $least", least > 15)
    }

    /** Films are mixed 10 dB apart: night turned a loud one down as a whole. */
    @Test fun aLoudFilmsTalkStaysWhereItIsToo() {
        for (usual in listOf(-30.0, -18.0)) {
            val (talk, whisper, blast) = night(NightMode.STRONG, usual)
            assertTrue("$usual: talk $talk", talk in 0.0..6.0)
            assertTrue("$usual: $whisper, $blast", whisper > 6 && blast < -1.5)
        }
    }

    @Test fun theBassGoesDownMoreThanTheRestAtNight() {
        val (_, whisper, blast) = night(NightMode.STRONG, -26.0, hz = 45.0)
        val (_, whisperVoice, blastVoice) = night(NightMode.STRONG, -26.0)
        assertTrue("$blast, $blastVoice", blast < blastVoice - 1)
        assertTrue("$whisper, $whisperVoice", whisper < whisperVoice - 3)
    }

    @Test fun hissStaysHiss() {
        val out = run(processor(NightMode.STRONG), 96_000, film = tone(3000.0, -74.0))
        assertEquals(-74.0, level(out, 1.5, 2.0), 0.2)
    }

    /** What is in [x] besides a clean tone of [hz], in its last second. */
    private fun dirt(x: FloatArray, hz: Double): Double {
        var a = 0.0; var b = 0.0; var all = 0.0
        for (i in x.size - 48_000 until x.size) {
            val w = 2 * Math.PI * hz * i / 48000
            a += x[i] * sin(w); b += x[i] * cos(w); all += x[i].toDouble() * x[i]
        }
        val clean = (a * a + b * b) * 2 / 48_000
        return sqrt(maxOf(0.0, all - clean) / clean)
    }

    /** The player's own "louder" cut a loud scene flat: a quarter of what came out was crackle. */
    @Test fun louderIsLouderAndNeverCut() {
        for (up in listOf(2, 6, 10)) {
            val quiet = run(processor(up = up), 96_000, film = tone(500.0, -35.0))
            assertEquals("quiet +$up", -35.0 + up, level(quiet, 1.5, 2.0), 0.2)
            for (hz in listOf(100.0, 500.0, 2000.0)) {
                val loud = run(processor(up = up), 96_000, film = tone(hz, -4.0))
                assertTrue(loud.all { it in -1f..1f })
                assertTrue("+$up $hz Hz: ${dirt(loud, hz)}", dirt(loud, hz) < 0.01)
                assertTrue("not quieter", level(loud, 1.5, 2.0) > -4.2)
            }
        }
        val old = GainAudioProcessor().apply { setGainDb(6) }
        assertTrue("the player's own", dirt(run(old, 96_000, film = tone(500.0, -4.0)), 500.0) > 0.1)
    }

    /** A blow out of silence: held before it comes, wherever the pieces are cut. */
    @Test fun aSuddenBlowIsHeld() {
        for (piece in listOf(100, 1024, 6000)) {
            val out = run(processor(up = 10), 48_000, piece = piece) { i -> if (i in 20_000 until 30_000) tone(200.0, -3.5)(i) else tone(200.0, -40.0)(i) }
            assertTrue("$piece: ${out.maxOf { abs(it) }}", out.all { abs(it) <= 0.9701f })
        }
    }

    @Test fun surroundAndOneSpeakerToo() {
        for (ch in listOf(1, 6)) {
            val out = run(processor(up = 6), 96_000, ch = ch, film = tone(500.0, -40.0))
            assertEquals(-34.0, level(out, 1.5, 2.0), 0.2)
        }
    }

    /** The loudness (dB, rms) of the tone of [hz] alone in [x], in seconds [from] to [to]. */
    private fun only(x: FloatArray, hz: Double, from: Double, to: Double): Double {
        var a = 0.0; var b = 0.0
        val first = (from * 48000).toInt(); val last = (to * 48000).toInt()
        for (i in first until last) { val w = 2 * Math.PI * hz * i / 48000; a += x[i] * sin(w); b += x[i] * cos(w) }
        return 20 * log10(sqrt(2 * (a * a + b * b)) / (last - first))
    }

    /** 1 Ocak: the speaker mode's 3 dB were taken back as soon as the bass was loud, and the voices over it went down with them. */
    @Test fun aLoudBassDoesNotTurnTheVoicesDown() {
        LeXiaSoundCharacter.speaker = true
        for (hz in listOf(50.0, 100.0, 150.0)) for (bass in listOf(-12.0, -8.0)) {
            val out = run(processor(), 48_000 * 9) { i -> tone(1500.0, -26.0)(i) + if (i in 48_000 * 4 until 48_000 * 7) tone(hz, bass)(i) else 0f }
            val alone = only(out, 1500.0, 3.0, 3.9)
            for ((from, to) in listOf(4.1 to 4.4, 5.5 to 6.5, 7.1 to 7.4)) {
                val moved = only(out, 1500.0, from, to) - alone
                assertTrue("$hz Hz at $bass dB, $from s: the voice moved $moved dB", moved in -1.0..0.5)
            }
            assertTrue("$hz Hz at $bass dB comes up by ${only(out, hz, 5.5, 6.5) - bass}", only(out, hz, 5.5, 6.5) - bass < 2.5)
            assertTrue(out.all { it in -0.9701f..0.9701f })
        }
    }

    /** What is loud itself is still squeezed, whatever it is. */
    @Test fun aLoudSceneIsNotMadeLouderStill() {
        LeXiaSoundCharacter.speaker = true
        for (hz in listOf(60.0, 500.0, 2000.0)) {
            val out = run(processor(), 96_000, film = tone(hz, -7.0))
            assertTrue("$hz Hz: ${level(out, 1.5, 2.0)}", level(out, 1.5, 2.0) < -5.5)
        }
    }

    @Test fun speakerModeIsFullerByItself() {
        LeXiaSoundCharacter.speaker = true
        val out = run(processor(), 96_000, film = tone(500.0, -30.0))
        assertEquals(-27.0, level(out, 1.5, 2.0), 0.2)
    }

    @Test fun nothingOnNothingDone() {
        val p = processor()
        p.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        assertFalse(p.isActive)
    }

    @Test fun asMixedIsTheFilmItself() {
        LeXiaSoundCharacter.asMixed = true
        val p = processor(NightMode.STRONG, 10)
        val film = tone(440.0, -20.0)
        val out = run(p, 48_000, film = film)
        for (i in 24_000 until 48_000) assertEquals(film(i), out[i], 0f)
    }
}
