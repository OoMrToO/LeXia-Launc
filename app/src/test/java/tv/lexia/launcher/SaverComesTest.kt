package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** Left alone, LeXia's own screensaver comes, never the TV's (kullanıcı, 25 Aralık: "ekran koruyucu bile devreye girmiyor, Google'ınki giriyor"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SaverComesTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private fun film(n: Int) = Pick(title = "Film $n", meta = "", overview = "Konu", backdrop = "/s$n.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2026", genres = listOf("Dram"), runtime = 100, poster = "", id = 960_000 + n)

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).run { setupDone = true; heroTrailer = false; weather = false; liteAsked = true; saverMin = 5; saverHoldMin = 60 }
    }

    @After fun back() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
        PageSaver.films = emptyList()
    }

    /** The page on the screen, in front. Minutes pass here: four frames a second are enough. */
    private fun <T : android.app.Activity> front(c: org.robolectric.android.controller.ActivityController<T>): T {
        c.create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(250))
        c.start().postCreate(null).resume().visible()
        seconds(2)
        c.topActivityResumed(true).windowFocusChanged(true)
        return c.get()
    }

    private fun seconds(n: Int) = repeat(n) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1)); Thread.sleep(2) }
    private fun held(a: android.app.Activity) = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    @Test fun onTheHomeScreen() {
        val o = JSONObject().put("date", "2026-12-25").put("picks", JSONArray((1..6).map { film(it).toJson() }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        val c = Robolectric.buildActivity(MainActivity::class.java)
        val home = front(c)
        val idle = MainActivity::class.java.getDeclaredField("idle").apply { isAccessible = true }
        seconds(290)
        assertTrue("held on while it waits", held(home))
        seconds(20)
        assertTrue("LeXia's screensaver", idle.getBoolean(home))
        seconds(600)
        assertTrue("it goes on", idle.getBoolean(home))
        assertTrue("the TV's stays away", held(home))
        // Away to another page and back: it comes again.
        c.pause(); c.resume()
        assertTrue(held(home))
        seconds(310)
        assertTrue("again after coming back", idle.getBoolean(home))
        home.finish()
    }

    /** What stands on the screen when a page was left alone: the saver opened over it, or not. */
    private fun opened() = generateSequence { shadowOf(app).nextStartedActivity }.any { it.component?.className == SaverActivity::class.java.name }

    /** A trailer stopped (or over) and the remote put down. */
    @Test fun onATrailerThatWasStopped() {
        PageSaver.films = (1..4).map { film(it) }
        val a = front(Robolectric.buildActivity(TrailerActivity::class.java, android.content.Intent(app, TrailerActivity::class.java).putExtra("id", "dQw4w9WgXcQ").putExtra("title", "Film")))
        opened()
        PageSaver.resumed(a)
        TrailerActivity::class.java.getDeclaredMethod("onPlaying").apply { isAccessible = true }.invoke(a)
        seconds(400)
        assertEquals("not over a trailer that plays", false, opened())
        TrailerActivity::class.java.getDeclaredMethod("onPaused").apply { isAccessible = true }.invoke(a)
        assertTrue("held on while it waits", held(a))
        seconds(310)
        assertTrue("LeXia's screensaver", opened())
        // Away behind another page it does not come up by itself.
        PageSaver.paused(a)
        seconds(310)
        assertEquals("not while the page is away", false, opened())
        a.finish()
    }
}
