package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import java.time.Duration
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** While a film plays, the pages behind it give their kept pictures back (28 Aralık). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class FilmRoomTest {
    private var asked = ArrayList<Float>()
    private val cache = Perf.Trimmable { asked.add(it) }

    @After fun after() { Guard.page = "" }

    private fun play(stays: Boolean): List<Float> {
        Perf.register(cache)
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        Guard.page = "Activity"
        FilmRoom.opened(a)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(FilmRoom.AFTER_MS - 500))
        assertEquals("not while it opens", emptyList<Float>(), asked)
        if (!stays) Guard.page = "MediaSourcePickerActivity"
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(2))
        return asked
    }

    @Test fun thePicturesGoOnceTheFilmIsOpen() = assertEquals(listOf(0f), play(stays = true))

    @Test fun aSourceThatDoesNotOpenKeepsThem() = assertEquals(emptyList<Float>(), play(stays = false))

    @Test fun theOwnersWordsForThePage() {
        assertEquals("Film oynuyordu", ExitReason.said("LeXiaPlayerActivity"))
        assertEquals("Sayfa: Calendar", ExitReason.said("CalendarActivity"))
        assertEquals("", ExitReason.said(""))
    }
}
