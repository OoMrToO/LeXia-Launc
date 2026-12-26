package com.nuvio.tv

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.sin

/** "Salon hissi": the music and the effects sound on as in a cinema, the voices do not. */
class LeXiaHallTest {
    @Before fun worked() { LeXiaSoundCharacter.ownMix = true }

    @After fun reset() = LeXiaSoundCharacter.run { mode = ""; hall = ""; voiceDb = 0; stereoSource = false; asMixed = false; ownMix = false }

    private val none = { _: Int -> 0f }
    /** A clap, once. */
    private val clap = { i: Int -> if (i in 4800 until 4900) 0.5f * sin(2 * Math.PI * 1200 * i / 48000).toFloat() else 0f }
    private fun music(hz: Double) = { i: Int -> (0.1 * sin(2 * Math.PI * hz * i / 48000) + 0.05 * sin(2 * Math.PI * hz * 2.7 * i / 48000)).toFloat() }

    private fun play(hall: String, vararg channels: (Int) -> Float, frames: Int = 96_000, pieces: List<Int> = emptyList(), at: (Int) -> Unit = {}): FloatArray {
        LeXiaSoundCharacter.hall = hall
        val c = channels.size
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(AudioProcessor.AudioFormat(48000, c, C.ENCODING_PCM_FLOAT))
        p.flush()
        val out = FloatArray(frames * 2)
        var done = 0
        var piece = 0
        while (done < frames) {
            val n = minOf(pieces.getOrElse(piece++) { 1024 }, frames - done)
            at(done)
            val input = ByteBuffer.allocateDirect(n * c * 4).order(ByteOrder.nativeOrder())
            for (i in done until done + n) for (f in channels) input.putFloat(f(i))
            input.flip()
            p.queueInput(input)
            p.output.order(ByteOrder.nativeOrder()).asFloatBuffer().get(out, 2 * done, 2 * n)
            done += n
        }
        return out
    }

    /** dB, between two moments (ms). */
    private fun loud(x: FloatArray, from: Int, to: Int) = 10 * log10((from * 96 until to * 96).sumOf { x[it].toDouble() * x[it] } / ((to - from) * 96) + 1e-14)

    @Test fun aClapSoundsOnAsTheFilmsKindSays() {
        fun of(hall: String) = play(hall, clap, none, none, none, none, none)
        val dry = of("")
        val large = of("wide")
        val small = of("dialogue")
        assertTrue("without a hall it is over at once: ${loud(dry, 110, 400)}", loud(dry, 110, 400) < -120)
        // As loud at first, or nearly; then a large hall is heard long after a small one is still.
        assertEquals(loud(dry, 100, 103), loud(large, 100, 103), 0.1)
        assertTrue("${loud(large, 150, 300)}", loud(large, 150, 300) > -65)
        val later = loud(large, 500, 700) - loud(small, 500, 700)
        assertTrue("large ${loud(large, 500, 700)}, small ${loud(small, 500, 700)}", later > 20)
        // And both are still in the end.
        assertTrue("${loud(large, 1700, 1990)}", loud(large, 1700, 1990) < -100)
    }

    @Test fun aVoiceInItsOwnChannelStaysDry() {
        val talk = { i: Int -> LikeSpeech.at(i) }
        assertArrayEquals(play("", none, none, talk, none, none, none), play("wide", none, none, talk, none, none, none), 1e-6f)
    }

    /** In stereo it is in the middle among the rest: hardly anything of it may come back from the walls. */
    @Test fun aVoiceInAStereoFilmStaysNear() {
        val talk = { i: Int -> LikeSpeech.at(i) }
        for (hall in listOf("wide", "dialogue")) {
            val out = play(hall, talk, talk, frames = 240_000)
            val walls = FloatArray(out.size) { out[it] - talk(it / 2) }
            val far = loud(out, 1000, 5000) - loud(walls, 1000, 5000)
            assertTrue("$hall: $far dB", far > 20)
        }
    }

    @Test fun howeverTheSoundIsCutItIsTheSame() {
        val film = arrayOf(music(440.0), music(610.0), none, none, music(700.0), music(330.0))
        val whole = play("wide", *film, frames = 24_000)
        val cut = play("wide", *film, frames = 24_000, pieces = listOf(1024) + List(40) { listOf(1, 1023, 7, 511, 2048, 333)[it % 6] })
        // (The first piece alike: the hall opens over it.)
        assertArrayEquals(whole.copyOfRange(9600, 48_000), cut.copyOfRange(9600, 48_000), 2e-3f)
    }

    /** Turned on, off, and "Farkı dinle" while the film plays. */
    @Test fun nothingJumps() {
        val film = arrayOf(music(300.0), music(410.0))
        fun step(x: FloatArray) = (2 until x.size).maxOf { abs(x[it] - x[it - 2]) }
        val steady = step(play("wide", *film))
        val out = play("wide", *film) { when (it) {
            20_480 -> LeXiaSoundCharacter.hall = ""
            40_960 -> LeXiaSoundCharacter.hall = "wide"
            61_440 -> LeXiaSoundCharacter.asMixed = true
            71_680 -> LeXiaSoundCharacter.asMixed = false
        } }
        assertTrue("${step(out)} for $steady", step(out) < steady * 1.15f)
        assertTrue(out.all { abs(it) <= 0.971f })
    }

    @Test fun itIsHeardWithNothingElseOn() {
        val p = LeXiaSoundCharacter.newProcessor()
        p.configure(AudioProcessor.AudioFormat(48000, 2, C.ENCODING_PCM_16BIT)); p.flush()
        assertTrue(!p.isActive)
        LeXiaSoundCharacter.hall = "dialogue"
        assertTrue(p.isActive)
    }
}
