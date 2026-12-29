package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.webkit.WebView
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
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
import java.time.Duration

/**
 * Kullanıcı, 29 Aralık: "uygulama çok pis donuyor, kasıyor". Since 326 the trailers behind the pages were held at 2K
 * and nothing made them lighter on a TV that could not keep up.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PageTrailerWeightTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** As on the TV: YouTube gives no direct streams; "Fragman kalitesi" 2K. */
    @Before fun ready() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        HeroWeb.restedForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        Prefs(app).trailerRes = 1440
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        HeroWeb.restedForTests()
    }

    private fun told(prepare: (HeroTrailer) -> Unit = {}): String {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val t = HeroTrailer(activity, stage).also(prepare)
        t.start("AAAAAAAAAA1")
        repeat(20) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }
        val web = t.web.view as WebView
        val html = shadowOf(web).lastLoadDataWithBaseURL?.data.orEmpty()
        t.release()
        return Regex("sharp\\('([a-z0-9]*)'\\)").findAll(html).map { it.groupValues[1] }.last()
    }

    @Test fun behindAPageYouTubeChoosesAPictureTheTvCanCarry() = assertEquals("auto", told())

    /** YouTube's embedded player is drawn into LeXia's 1080p page: never held at more, whatever is chosen. */
    @Test fun aloneOnTheScreenItIsHeldAt1080() {
        assertEquals("hd1080", told { it.alone = true })
        Prefs(app).trailerRes = 2160
        assertEquals("hd1080", told { it.alone = true })
        assertEquals(2160, HeroWeb.carried(2160))
    }

    /** The TV could not carry it alone on the screen: YouTube chooses from then on; what is behind a page is not touched by it. */
    @Test fun aTvThatDrawsLateGetsLighterOnes() {
        HeroWeb.heavy(behindPage = false)
        assertEquals("auto", told { it.alone = true })
        assertEquals(1080, HeroWeb.carried(1440))
        assertEquals(1f, HeroWeb.shrink)
        assertEquals("auto", told())
        // Behind a page: drawn smaller and enlarged, so YouTube sends less.
        HeroWeb.heavy(behindPage = true)
        assertEquals(1.5f, HeroWeb.shrink)
        HeroWeb.heavy(behindPage = true)
        HeroWeb.heavy(behindPage = true)
        assertEquals(2f, HeroWeb.shrink)
    }

    @Test fun theSmallerPictureStillFillsItsPlaceAndComesBackWhole() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        shadowOf(Looper.getMainLooper()).idle()
        val web = HeroWeb(activity, stage)
        fun size() = web.view!!.let { w ->
            val p = w.layoutParams
            fun of(side: Int, whole: Int) = if (side == -1) whole else side
            listOf(Math.round(of(p.width, stage.width) * w.scaleX / 10), Math.round(of(p.height, stage.height) * w.scaleY / 10), of(p.width, stage.width))
        }
        assertTrue(stage.width > 0)
        HeroWeb.heavy(behindPage = true)
        web.play("AAAAAAAAAA1", 0, false, 0)
        assertEquals(listOf(Math.round(stage.width / 10f), Math.round(stage.height / 10f), (stage.width / 1.5f).toInt()), size())
        // The screensaver after it: whole again.
        web.play("AAAAAAAAAA2", 0, false, 1440)
        assertEquals(listOf(Math.round(stage.width / 10f), Math.round(stage.height / 10f), stage.width), size())
        assertFalse(HeroWeb.tired)
        web.release()
    }

    /** "Dondukça donuyor": it does not wait for the next trailer, the one playing goes lighter too. */
    @Test fun theOnePlayingGoesLighterAtOnce() {
        assertFalse(HeroWeb.tooLate(29, 2_900_000_000L))
        assertTrue(HeroWeb.tooLate(30, 1_600_000_000L))
        assertTrue("a few long freezes", HeroWeb.tooLate(4, 3_000_000_000L))
        var said = 0
        HeroWeb.watch(behindPage = false) { said++ }
        HeroWeb.heavy(behindPage = false)
        HeroWeb.heavy(behindPage = false)
        assertEquals("told once", 1, said)
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val web = HeroWeb(activity, FrameLayout(activity).also { activity.setContentView(it) })
        web.play("AAAAAAAAAA1", 0, false, 1080)
        web.lighter(alone = true)
        assertEquals("sharp('auto')", shadowOf(web.view).lastEvaluatedJavascript)
        web.release()
    }
}
