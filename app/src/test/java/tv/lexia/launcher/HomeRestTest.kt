package tv.lexia.launcher

import android.animation.Animator
import android.animation.ObjectAnimator
import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/** The home screen does nothing for nobody: not behind another page, nor over a picture that is covered. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HomeRestTest {
    private lateinit var c: ActivityController<MainActivity>
    private val a get() = c.get()

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
    private fun call(name: String, vararg args: Any?) = MainActivity::class.java.declaredMethods
        .first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(a, *args)
    private fun waits(name: String) = (field("handler").get(a) as Handler).hasCallbacks(field(name).get(a) as Runnable)
    private fun zoom() = field("kenBurns").get(a) as Animator

    private fun film(i: Int, backdrop: String = "") = Pick(
        title = "Film $i", meta = "", overview = "", backdrop = backdrop, reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2024", genres = listOf("Dram"), runtime = 100, poster = ""
    )

    private fun home() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        // As many frames as the TV draws; the test framework's own is a thousand a second.
        // They come as the clock goes: by themselves, "until all is quiet" never ended (the film's bar always runs).
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // No update left over from another test: one that waits is looked for at every return.
        Updater::class.java.getDeclaredField("latest").apply { isAccessible = true }.set(Updater, 0)
        c = Robolectric.buildActivity(MainActivity::class.java)
        c.create().start().postCreate(null).resume()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        for (i in 1..30) { Thread.sleep(30); pass(50) }
        c.windowFocusChanged(true)
        field("picks").set(a, listOf(film(1), film(2), film(3)))
        field("pickIndex").set(a, 0)
        call("showPick")
    }

    @After fun back() {
        try { c.pause().stop().destroy() } catch (_: Throwable) { }
        ShadowChoreographer.setPaused(false); ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
    }

    @Test fun theFilmsDoNotTurnBehindAnotherApp() {
        home()
        assertTrue(waits("rotate"))
        // The screensaver was on as another app was opened.
        call("enterIdle", true)
        c.pause()
        assertFalse(waits("rotate"))
        // The day's list comes after the page was left.
        call("showPick")
        pass(3_000)
        assertFalse(waits("rotate"))
        c.resume()
        assertTrue(waits("rotate"))
    }

    @Test fun theSlowZoomRestsWhileNobodySeesIt() {
        home()
        call("reveal", Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888), true, false)
        assertFalse(zoom().isPaused)
        call("shiftTo", 1)
        assertTrue(zoom().isPaused)
        call("shiftTo", 0)
        assertFalse(zoom().isPaused)
        c.pause()
        assertTrue(zoom().isPaused)
        c.resume()
        assertFalse(zoom().isPaused)
    }

    @Test fun theSlowZoomRestsBehindATrailer() {
        home()
        call("reveal", Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888), true, false)
        val trailer = field("heroTrailer").get(a) as HeroTrailer
        val picture = field("front").get(a) as View
        trailer.onCovering!!(true)
        assertTrue(zoom().isPaused)
        assertEquals(View.INVISIBLE, picture.visibility)
        c.pause(); c.resume()
        assertTrue("still behind it after a trip away", zoom().isPaused)
        trailer.onCovering!!(false)
        assertFalse(zoom().isPaused)
        assertEquals(View.VISIBLE, picture.visibility)
    }

    @Test fun theRightKeyOnTheScreensaverGoesPastTheFilmWithoutWakingIt() {
        home()
        val list = (1..3).map { film(it, "/b$it.jpg") }
        val pictures = field("backdrops").get(a) as BitmapCache
        for (p in list) pictures[p.backdrop] = Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888)
        field("idle").setBoolean(a, true)
        field("savedPicks").set(a, listOf(film(9)))
        field("picks").set(a, list)
        field("pickIndex").set(a, 1)
        SaverWords::class.java.getDeclaredField("film").apply { isAccessible = true }.set(field("saverWords").get(a), list[1])
        for (act in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) assertTrue(a.dispatchKeyEvent(KeyEvent(act, KeyEvent.KEYCODE_DPAD_RIGHT)))
        assertTrue("still on", field("idle").getBoolean(a))
        assertEquals(listOf("Film 1", "Film 3"), (field("picks").get(a) as List<*>).map { (it as Pick).title })
        assertEquals("the one after it", 1, field("pickIndex").getInt(a))
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        assertFalse("another key wakes it", field("idle").getBoolean(a))
        assertEquals("the home screen's own films are untouched", listOf("Film 9"), (field("picks").get(a) as List<*>).map { (it as Pick).title })
        Prefs(a).saverSeen = ""
    }

    @Test fun aShortTripAwayDoesNotAskForTheVersionAgain() {
        home()
        pass(1_000)
        val looked = field("lastUpdateLook").getLong(a)
        assertTrue(looked > 0)
        c.pause(); pass(2_000); c.resume(); pass(1_000)
        assertTrue(field("lastUpdateLook").getLong(a) == looked)
        // As if three minutes had gone by.
        field("lastUpdateLook").setLong(a, looked - 180_000)
        c.pause(); pass(500); c.resume(); pass(1_000)
        assertTrue(field("lastUpdateLook").getLong(a) > looked)
    }

    /** What still moves by itself: each such thing has every frame worked out. */
    private fun moving(): List<String> {
        val h = Class.forName("android.animation.AnimationHandler")
        val all = h.getDeclaredField("mAnimationCallbacks").apply { isAccessible = true }
            .get(h.getDeclaredMethod("getInstance").apply { isAccessible = true }.invoke(null)) as List<*>
        return all.filterNotNull().map { m -> (m as? ObjectAnimator)?.let { "${it.target?.javaClass?.simpleName}.${it.propertyName} ${it.duration} ms" } ?: "$m" }
    }

    @Test fun nothingMovesBehindAnotherPage() {
        home()
        call("reveal", Bitmap.createBitmap(192, 108, Bitmap.Config.ARGB_8888), true, false)
        c.pause()
        // The film's coming in (its colour, its words: at most four seconds) ends by itself; the zoom and the bar take a minute.
        for (i in 1..8) pass(1_000)
        assertTrue("${moving()}", moving().isEmpty())
    }
}
