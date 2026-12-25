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

/** The home screen's top while the remote is on a platform's tile: its newest four stand whole, side by side. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PeekTest {
    @Before fun setUp() { Net.onlyHosts = listOf("http://127.0.0.1:9") }
    @After fun tearDown() { Net.onlyHosts = null }

    /** 25 Aralık: the fourth card was cut off at the panel's right edge ("Kung Fu Panda 2" ended in the middle). */
    @Test fun aPlatformsNewestFourFit() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val frame = FrameLayout(a)
        val peek = HomePeek(a, Ui(a), FrameLayout(a).also { frame.addView(it) }, FrameLayout(a).also { frame.addView(it) }, frame)
        a.setContentView(frame)
        peek.platform("Netflix", (1..6).map {
            Pick(title = "Film $it", meta = "", overview = "", backdrop = "/s$it.jpg", reason = "", trailer = "", logo = "", imdb = 7.0, year = "2026",
                genres = listOf("Dram"), runtime = 100, poster = "", id = 930_000 + it)
        })
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
        val strip = HomePeek::class.java.getDeclaredField("strip").apply { isAccessible = true }.get(peek) as ViewGroup
        val panel = strip.parent as View
        assertEquals(4, strip.childCount)
        val cards = (0 until 4).map(strip::getChildAt)
        val left = strip.left + cards.first().left
        val right = strip.left + cards.last().right
        assertTrue("$left..$right in ${panel.width}", left >= 0 && right <= panel.width)
        assertTrue("all as wide as each other", cards.map { it.width }.distinct().size == 1)
        assertTrue("in the middle, under the name", kotlin.math.abs((left + right) / 2 - panel.width / 2) <= 2)
        // The line over a short name in one piece: "YENİ" had fallen under the name.
        val kicker = HomePeek::class.java.getDeclaredField("kicker").apply { isAccessible = true }.get(peek) as android.widget.TextView
        for (name in listOf("TV+", "Exxen", "Netflix", "Prime Video")) {
            peek.platform(name, emptyList())
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(1_000))
            assertEquals("${kicker.text}, ${kicker.width} wide in ${(kicker.parent as View).width}", 1, kicker.lineCount)
        }
    }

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
            val row = held(held(a, "peek")!!, "trailer") as HeroTrailer
            top.start("OYNAR000001"); pass(600)
            val one = players().single()
            top.stop(); pass(700)
            row.start("OYNAR000002"); pass(600)
            assertEquals("one web player on the page", 1, players().size)
            assertTrue("the one with YouTube's page loaded", players().single() === one)
            assertTrue("over the row's picture", one.parent === held(held(a, "peek")!!, "trailerStage"))
            row.stop(); pass(700)
            top.start("OYNAR000003"); pass(600)
            assertTrue("back at the top", players().single() === one && one.parent === held(a, "stage"))
            top.stop()
        } finally {
            blocked.setLong(YouTubeStreams, 0L)
        }
    }
}
