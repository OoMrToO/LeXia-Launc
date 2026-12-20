package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * 20 Aralık denetimi: when the web engine's own process dies (a crash, or the TV takes its memory
 * back), an app that does not say it handled it is ended with it. The embedded trailer players
 * handle it: the player goes, LeXia stays.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class WebEngineGoneTest {
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun idle(s: Long = 1) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(s))

    @Test
    fun theTrailerBehindAPageSurvivesItsEngine() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val web = HeroWeb(activity, stage)
        var failed = 0
        assertTrue(web.play("AAAAAAAAAA1", 0, false))
        web.onError = { failed++ }
        val view = web.view!!
        assertEquals(1, stage.childCount)

        val handled = shadowOf(view).webViewClient.onRenderProcessGone(view, null)

        assertTrue("LeXia must say it handled it, or Android ends it", handled)
        assertNull(web.view)
        assertEquals(0, stage.childCount)
        assertEquals("the trailer counts as failed (the page goes on with its picture)", 1, failed)
        // The next trailer makes a new player.
        assertTrue(web.play("AAAAAAAAAA2", 0, false))
        assertNotSame(view, web.view)
        assertFalse(activity.isFinishing)
    }

    @Test
    fun theTrailerPageMakesANewPlayerOnceThenCloses() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Prefs(app).trailerNative = false
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", "AAAAAAAAAA1").putExtra("title", "Deneme")
        ActivityScenario.launch<TrailerActivity>(intent).use { scenario ->
            idle(3)
            var first: WebView? = null
            scenario.onActivity { a ->
                first = views(a.window.decorView).filterIsInstance<WebView>().single()
                assertTrue(shadowOf(first!!).webViewClient.onRenderProcessGone(first!!, null))
            }
            idle()
            scenario.onActivity { a ->
                val again = views(a.window.decorView).filterIsInstance<WebView>()
                assertEquals("the dead player is gone, a new one took its place", 1, again.size)
                assertNotSame(first, again.single())
                assertFalse(a.isFinishing)
                // A second death in a row: the page closes instead of making players forever.
                assertTrue(shadowOf(again.single()).webViewClient.onRenderProcessGone(again.single(), null))
                assertTrue(a.isFinishing)
            }
        }
    }

    @Test
    fun aPauseAfterTheEndIsNotTheViewers() {
        // Netflix's end card is cut by pausing the trailer: YouTube then reports the pause too, which
        // drew the pause look over the end (or, coming alone, left the trailer stuck paused).
        val app = ApplicationProvider.getApplicationContext<Application>()
        Prefs(app).trailerNative = false
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", "AAAAAAAAAA1").putExtra("title", "Deneme")
        ActivityScenario.launch<TrailerActivity>(intent).use { scenario ->
            idle(3)
            scenario.onActivity { a ->
                val web = views(a.window.decorView).filterIsInstance<WebView>().single()
                val chrome = shadowOf(web).webChromeClient
                chrome.onReceivedTitle(web, "end")
                chrome.onReceivedTitle(web, "pause")
                val paused = TrailerActivity::class.java.getDeclaredField("paused").apply { isAccessible = true }
                val endCard = TrailerActivity::class.java.getDeclaredField("endCard").apply { isAccessible = true }
                assertNotNull("the end card is up", endCard.get(a))
                assertFalse("the end's pause is not taken as the viewer's", paused.getBoolean(a))
            }
        }
    }
}
