package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.webkit.WebView
import android.widget.FrameLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

/**
 * 31 Aralık ("Çok kasıyor"): a web view that is only hidden goes on working, a tenth to a fifth of the main thread
 * on every frame for the 45 seconds it waits for the next trailer (measured on Android's own emulator). It is told to
 * rest when nothing plays in it, and to go on before it is asked for anything.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HeroWebRestTest {
    private lateinit var web: HeroWeb

    /** Frames come only as the clock goes on, as on the TV (else a fade is over at once here). */
    private fun moving(on: Boolean) {
        ShadowChoreographer.setPaused(on)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(if (on) 16 else 1))
    }

    @After fun close() = moving(false)

    @Before fun open() {
        moving(true)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        web = HeroWeb(activity, FrameLayout(activity).also { activity.setContentView(it) })
    }

    private val view: WebView get() = web.view!!
    private val rested get() = shadowOf(view).wasOnPauseCalled()
    private val wentOn get() = shadowOf(view).wasOnResumeCalled()
    private fun idle(ms: Long) = repeat((ms / 20).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }
    private fun says(what: String) = shadowOf(view).webChromeClient.onReceivedTitle(view, "$what#1")

    @Test fun theHiddenPlayerRestsAndGoesOnForTheNextTrailer() {
        assertTrue(web.play("AAAAAAAAAA1", 0, false, 1080))
        says("r")
        view.alpha = 1f
        idle(5_000)
        assertFalse("a trailer plays in it", rested)
        web.stop()
        assertFalse("it still fades out", rested)
        idle(1_000)
        assertEquals(View.INVISIBLE, view.visibility)
        assertTrue(rested)
        assertFalse(wentOn)
        val same = view
        assertTrue(web.play("AAAAAAAAAA2", 0, false, 1080))
        assertTrue(same === view)
        assertTrue(wentOn)
        assertEquals(View.VISIBLE, view.visibility)
        // The going on comes before the asking: the last word it was given is the new trailer's.
        assertTrue(shadowOf(view).lastEvaluatedJavascript.contains("go('AAAAAAAAAA2',0)"))
    }

    @Test fun aPageMadeReadyRestsOnceItIsReady() {
        web.prepare()
        idle(2_000)
        assertFalse("YouTube's player is still on its way", rested)
        says("r")
        assertTrue(rested)
        assertTrue(web.play("AAAAAAAAAA1", 0, false, 1080))
        assertTrue(wentOn)
    }

    @Test fun oneStoppedWhileItLoadsRestsOnceItIsReady() {
        assertTrue(web.play("AAAAAAAAAA1", 0, false, 1080))
        web.stop()
        idle(2_000)
        assertFalse(rested)
        says("r")
        assertTrue(rested)
    }

    @Test fun oneAskedForAgainWhileItFadesDoesNotRest() {
        assertTrue(web.play("AAAAAAAAAA1", 0, false, 1080))
        says("r")
        view.alpha = 1f
        web.stop()
        idle(200)
        assertTrue(web.play("AAAAAAAAAA2", 0, false, 1080))
        idle(3_000)
        assertFalse(rested)
        assertEquals(View.VISIBLE, view.visibility)
    }
}
