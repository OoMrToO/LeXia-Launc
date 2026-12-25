package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** A film of exactly two hours was "2 sa 0 dk" on every card and "2 sa" in the player (25 Aralık). */
class LengthTextTest {
    @Test fun wholeHoursHaveNoMinutes() {
        assertEquals(listOf("0 dk", "59 dk", "1 sa", "1 sa 1 dk", "2 sa", "2 sa 25 dk"), listOf(0, 59, 60, 61, 120, 145).map { lengthText(it) })
    }

    /** Written in one place only: ten pages each had their own. */
    @Test fun everyPageAsksTheSame() {
        val own = File("src/main/java/tv/lexia/launcher").listFiles()!!.filter { it.name != "Pick.kt" && "% 60} dk" in it.readText() }
        assertTrue("$own", own.isEmpty())
    }
}
