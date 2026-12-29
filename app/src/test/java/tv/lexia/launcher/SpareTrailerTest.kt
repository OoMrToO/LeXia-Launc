package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.widget.FrameLayout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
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
 * 24 Aralık: of 258 titles in the day's list 15 had a main trailer YouTube would not play (closed to
 * other pages, or deleted); 7 of them had another one that plays. The silent trailer behind the pages
 * stayed a picture: only the trailer page tried the next one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SpareTrailerTest {
    private fun film(vararg keys: String) = Pick(
        title = "Piyanist", meta = "", overview = "", backdrop = "", reason = "", trailer = keys.firstOrNull().orEmpty(), logo = "", imdb = 0.0, year = "2002",
        genres = emptyList(), runtime = 0, id = 423, trailers = keys.map { Video(it, "Fragman") }
    )

    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }

    /** YouTube gives no direct streams (as on the TV): its embedded player is used. */
    @Before fun embedded() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        OwnTrailers.clearForTests()
    }
    @After fun tearDown() = blocked.setLong(YouTubeStreams, 0L)

    private fun settle() = repeat(20) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }

    private fun HeroTrailer.now() = HeroTrailer::class.java.getDeclaredField("current").apply { isAccessible = true }.get(this) as String
    private fun HeroTrailer.web() = HeroTrailer::class.java.getDeclaredField("web").apply { isAccessible = true }.get(this) as HeroWeb
    private var said = 0
    /** YouTube's player says something, as the page does through its title. */
    private fun HeroTrailer.says(what: String) {
        val v = web().view!!
        shadowOf(v).webChromeClient.onReceivedTitle(v, "$what#${++said}")
        settle()
    }

    private fun trailer(): HeroTrailer {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        return HeroTrailer(activity, stage)
    }

    @Test fun aClosedTrailerGivesWayToTheFilmsNextOne() {
        val t = trailer()
        val p = film("KAPALI00001", "KAPALI00002", "OYNAR000003")
        t.start(p.trailer, film = p)
        settle()
        assertEquals("KAPALI00001", t.now())
        t.says("e:150")
        assertEquals("KAPALI00002", t.now())
        t.says("e:100")
        assertEquals("OYNAR000003", t.now())
        assertTrue(t.active)
        t.says("p|Kanal|Ad")
        assertEquals("OYNAR000003", t.now())
        assertTrue(t.active)
    }

    /** 29 Aralık: only the first trailer listened for the headphones; the one in its place stayed aloud. */
    @Test fun theOneInItsPlaceGoesSilentWithoutTheHeadphonesToo() {
        val t = trailer().apply { sound = true }
        val p = film("KAPALI00001", "OYNAR000002")
        t.start(p.trailer, film = p)
        settle()
        t.says("e:150")
        assertEquals("OYNAR000002", t.now())
        t.says("p|Kanal|Ad")
        t.setHeard(true)
        assertTrue(t.heard)
        Unplugged.gone()
        assertFalse(t.heard)
        Unplugged.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        t.stop()
    }

    @Test fun whenNoneOfThemPlaysThePictureStays() {
        val t = trailer()
        val p = film("KAPALI00001", "KAPALI00002")
        t.start(p.trailer, film = p)
        settle()
        t.says("e:150")
        t.says("e:150")
        assertFalse("no trailer is tried twice", t.active)
        // The next time the film is chosen its trailers are asked again (a refusal can pass).
        t.start(p.trailer, film = p)
        settle()
        assertTrue(t.active)
        t.says("e:150")
        assertEquals("KAPALI00002", t.now())
    }

    /** One that already plays and then breaks off is not replaced by another trailer of the film. */
    @Test fun oneThatShowedIsNotReplaced() {
        val t = trailer()
        val p = film("OYNAR000001", "OYNAR000002")
        t.start(p.trailer, film = p)
        settle()
        t.says("p|Kanal|Ad")
        repeat(30) { settle() }
        t.says("e:5")
        assertEquals("OYNAR000001", t.now())
    }

    @Test fun onlyTheFilmsOwnTrailersAreSpares() {
        val p = film("AAAAAAAAAA1", "BBBBBBBBBB2", "CCCCCCCCCC3")
        assertEquals("BBBBBBBBBB2", StreailerTrailers.spare(p, setOf("AAAAAAAAAA1")))
        assertEquals("CCCCCCCCCC3", StreailerTrailers.spare(p, setOf("AAAAAAAAAA1", "BBBBBBBBBB2")))
        assertNull(StreailerTrailers.spare(p, setOf("AAAAAAAAAA1", "BBBBBBBBBB2", "CCCCCCCCCC3")))
        assertNull(StreailerTrailers.spare(film("AAAAAAAAAA1"), setOf("AAAAAAAAAA1")))
        assertNull(StreailerTrailers.spare(film(), setOf("AAAAAAAAAA1")))
        assertNull(StreailerTrailers.spare(null, setOf("AAAAAAAAAA1")))
        // Not one after another without end: the TV is not kept busy with a film whose trailers are all closed.
        val many = film(*(1..9).map { "KAPALI0000$it" }.toTypedArray())
        assertNull(StreailerTrailers.spare(many, (1..3).map { "KAPALI0000$it" }.toSet()))
    }
}
