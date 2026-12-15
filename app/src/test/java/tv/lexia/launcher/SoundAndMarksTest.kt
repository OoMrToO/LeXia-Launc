package tv.lexia.launcher

import com.nuvio.tv.LeXiaSound
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Ses paneli names and the zaman çubuğu's giriş/jenerik marks ([LeXiaSound]). */
class SoundAndMarksTest {
    @Test fun soundsHavePlainNames() {
        assertEquals("Dolby Digital+ · 5.1", LeXiaSound.detail("audio/eac3", 6) { true })
        assertEquals("Dolby Atmos · 7.1", LeXiaSound.detail("audio/eac3-joc", 8) { true })
        assertEquals("DTS · 5.1", LeXiaSound.detail("audio/vnd.dts", 6) { true })
        assertEquals("AAC · Stereo", LeXiaSound.detail("audio/mp4a-latm", 2) { true })
        assertNull(LeXiaSound.detail(null, null) { true })
    }

    @Test fun soundThisTvCannotPlayIsMarkedOnlyWhenKnown() {
        assertTrue(LeXiaSound.detail("audio/vnd.dts", 6) { false }!!.endsWith("Bu TV'de sesi çıkmayabilir"))
        // Not read yet: nothing marked.
        assertEquals("DTS · 5.1", LeXiaSound.detail("audio/vnd.dts", 6) { null })
        // Plain AAC is never marked.
        assertEquals("AAC · Stereo", LeXiaSound.detail("audio/mp4a-latm", 2) { false })
    }

    @Test fun marksComeOnlyFromRealTimes() {
        val hour = 3_600_000L
        val m = LeXiaSound.marks(
            listOf(Triple(60.0, 150.0, "intro"), Triple(3300.0, 3600.0, "outro"), Triple(10.0, 11.0, "intro"), Triple(5000.0, 5100.0, "outro")),
            hour
        )
        assertEquals(2, m.size)
        assertEquals("Giriş", m[0].label)
        assertEquals("Jenerik", m[1].label)
        assertEquals(60f / 3600f, m[0].from, 0.0001f)
        assertEquals("Giriş", LeXiaSound.at(m, 100_000L, hour)?.label)
        assertNull(LeXiaSound.at(m, 1_000_000L, hour))
        assertTrue(LeXiaSound.marks(emptyList(), hour).isEmpty())
        assertTrue(LeXiaSound.marks(listOf(Triple(60.0, 150.0, "intro")), 0L).isEmpty())
    }
}
