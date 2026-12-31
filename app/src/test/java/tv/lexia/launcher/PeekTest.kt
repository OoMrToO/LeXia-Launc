package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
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
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** The home screen's two places for a trailer, the film of the day and the poster under the remote, share one player. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PeekTest {
    @Before fun setUp() { Net.onlyHosts = listOf("http://127.0.0.1:9") }
    @After fun tearDown() { Net.onlyHosts = null }

    /** The film of the day and the posters under it each had a web player of their own: tens of megabytes twice, YouTube's page loaded twice. */
    @Test fun theHomeScreenHasOneWebPlayer() {
        val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        try {
            val a = Robolectric.buildActivity(MainActivity::class.java).create().get()
            fun held(of: Any, name: String): Any? = of.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(of)
            fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
            fun players() = views(a.window.decorView).filterIsInstance<android.webkit.WebView>()
            fun pass(ms: Long) = repeat((ms / 20).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(4) }
            val top = held(a, "heroTrailer") as HeroTrailer
            // (The poster that opens wide under the remote, OpenPoster.)
            val opener = held(a, "opener")!!
            val row = OpenPoster::class.java.getDeclaredMethod("player").apply { isAccessible = true }.invoke(opener) as HeroTrailer
            top.start("OYNAR000001"); pass(600)
            val one = players().single()
            top.stop(); pass(700)
            row.start("OYNAR000002"); pass(600)
            assertEquals("one web player on the page", 1, players().size)
            assertTrue("the one with YouTube's page loaded", players().single() === one)
            assertTrue("in the open poster", one.parent === held(opener, "filmStage"))
            row.stop(); pass(700)
            top.start("OYNAR000003"); pass(600)
            assertTrue("back at the top", players().single() === one && one.parent === held(a, "stage"))
            top.stop()
        } finally {
            blocked.setLong(YouTubeStreams, 0L)
        }
    }
}
