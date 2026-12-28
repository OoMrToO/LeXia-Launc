package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.PowerManager
import android.os.Looper
import android.view.KeyEvent
import android.view.WindowManager
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** A page left alone lets the screen go after a while, and holds it again once somebody is there ([PageSaver]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class QuietScreenTest {
    private fun pass(min: Int) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(min.toLong()))

    @After fun back() {
        Net.onlyHosts = null
        PageSaver.films = emptyList()
        HomeButtonService.instance = null
        Sleep.cancel()
    }

    private val film = Pick("Dune", "", "", "/b.jpg", "", "", "", 8.0, "2021", listOf("Bilim Kurgu"), 155)

    private fun Activity.held() = window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    /** What was opened over [a] since the last look: LeXia's screensaver, or nothing. */
    private fun opened(a: Activity): Intent? = shadowOf(a).nextStartedActivity

    @Test fun aPageLeftAloneLetsTheScreenGoAndTakesItBack() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        PageSaver.films = emptyList()
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        val p = Prefs(a)
        p.saverMin = 5
        p.saverHoldMin = 30
        fun held() = a.window.attributes.flags and WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0
        fun key() = a.window.callback.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        PageSaver.resumed(a)
        assertTrue(held())
        // Somebody comes just before it is let go: the time starts again.
        pass(34)
        key()
        pass(3)
        assertTrue(held())
        pass(33)
        assertFalse(held())
        key()
        assertTrue(held())
        PageSaver.paused(a)
        a.finish()
    }

    /** Nobody chose a time: LeXia's screensaver stays until a key, Google's does not come after an hour. */
    @Test fun byDefaultTheScreensaverStaysUntilAKey() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        PageSaver.films = listOf(film)
        val a = Robolectric.buildActivity(SaverActivity::class.java).setup().get()
        assertEquals(-1, Prefs(a).saverHoldMin)
        pass(6 * 60)
        assertTrue(a.held())
        a.finish()
    }

    /** With no film to show, one still page is not held on all night. */
    @Test fun withoutFilmsAPageIsNotHeldForEver() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        PageSaver.resumed(a)
        pass(64)
        assertTrue(a.held())
        pass(3)
        assertFalse(a.held())
        assertNull(opened(a))
        PageSaver.paused(a)
        a.finish()
    }

    /** A trailer that plays is left alone; paused, LeXia's screensaver comes over it, pictures only. */
    @Test fun aPausedTrailerGetsLeXiasScreensaver() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        PageSaver.films = listOf(film)
        val a = Robolectric.buildActivity(TrailerActivity::class.java, Intent()).get()
        val awake = TrailerActivity::class.java.getDeclaredMethod("keepAwake", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        PageSaver.resumed(a)
        awake.invoke(a, true)
        pass(40)
        assertTrue(a.held())
        assertNull(opened(a))
        awake.invoke(a, false)
        // The TV's own does not come first.
        assertTrue(a.held())
        // This page has no window focus here, as under a list left open: that is given half an hour.
        pass(28)
        assertNull(opened(a))
        pass(6)
        val saver = opened(a)
        assertEquals(SaverActivity::class.java.name, saver?.component?.className)
        assertTrue(saver!!.getBooleanExtra(SaverActivity.STILL, false))
        PageSaver.paused(a)
    }

    /** LeXia's screensaver turned off: a paused trailer leaves the screen to the TV, as before. */
    @Test fun withTheScreensaverOffTheTvHasItsSay() {
        PageSaver.films = listOf(film)
        val a = Robolectric.buildActivity(TrailerActivity::class.java, Intent()).get()
        Prefs(a).saverMin = 0
        val awake = TrailerActivity::class.java.getDeclaredMethod("keepAwake", Boolean::class.javaPrimitiveType).apply { isAccessible = true }
        PageSaver.resumed(a)
        awake.invoke(a, true)
        assertTrue(a.held())
        awake.invoke(a, false)
        assertFalse(a.held())
        PageSaver.paused(a)
    }

    // ---------- Sleep ----------

    private fun sleepNow(offAtOnce: Boolean): Pair<HomeButtonService, Intent?> {
        val s = Robolectric.buildService(HomeButtonService::class.java).create().get()
        HomeButtonService.instance = s
        val power = shadowOf(s.getSystemService(PowerManager::class.java))
        power.turnScreenOn(true)
        val app = s.applicationContext as Application
        Sleep.start(app, 1)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(61))
        if (offAtOnce) power.turnScreenOn(false)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        // Switched on again later: nothing left over puts it to sleep.
        power.turnScreenOn(true)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(20))
        return s to shadowOf(app).nextStartedActivity
    }

    @Test fun theSleepTimerTurnsTheTvOffWithoutGooglesScreensaver() {
        val (s, open) = sleepNow(offAtOnce = true)
        assertEquals(listOf(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN), shadowOf(s).globalActionsPerformed)
        assertNull(open)
    }

    @Test fun aTvThatStaysOnGetsItsOwnScreensaverAsBefore() {
        val (_, open) = sleepNow(offAtOnce = false)
        assertEquals("com.android.systemui.Somnambulator", open?.component?.className)
    }

    /** Nothing puts the TV to sleep, and nothing says it will. */
    private fun leftAlone(meanwhile: (Application) -> Unit) {
        val s = Robolectric.buildService(HomeButtonService::class.java).create().get()
        HomeButtonService.instance = s
        val app = s.applicationContext as Application
        shadowOf(s.getSystemService(PowerManager::class.java)).turnScreenOn(true)
        Sleep.start(app, 30)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(10))
        meanwhile(app)
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMinutes(25))
        assertFalse(Sleep.warning)
        assertEquals(0, Sleep.minutesLeft)
        assertTrue(shadowOf(s).globalActionsPerformed.isEmpty())
        assertNull(shadowOf(app).nextStartedActivity)
    }

    /** 28 Aralık: the timer stood still with the TV off and went on the next day. */
    @Test fun aTvSwitchedOffByHandForgetsTheTimer() = leftAlone { Sleep.screenOff() }

    @Test fun aTimerLongPastByTheClockIsForgotten() = leftAlone {
        val f = Sleep::class.java.getDeclaredField("endsAt").apply { isAccessible = true }
        f.setLong(Sleep, System.currentTimeMillis() - 8 * 3_600_000L)
    }
}
