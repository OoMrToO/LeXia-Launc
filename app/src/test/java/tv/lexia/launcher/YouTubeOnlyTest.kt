package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.webkit.WebView
import org.json.JSONArray
import org.json.JSONObject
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
 * 30 Aralık (336; kullanıcı: "Fragman yükleniyor da kalıyor filmlerde", "sadece youtubedeyken herşey açıyodu"): films' and
 * series' trailers come from YouTube again, in its page, which the trailer's own page alone makes.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class YouTubeOnlyTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }

    /** As on the TV: YouTube gives no direct streams. */
    @Before fun ready() {
        // A page tested before may have left the light looks on: nothing is made ready then.
        Fx.lite = false; Fx.slowOnly = false
        // Nor may what an earlier page was having looked for still be on its way: one thing is made ready at a time.
        val worker = ReadyTrailer::class.java.getDeclaredField("worker").apply { isAccessible = true }.get(ReadyTrailer) as java.util.concurrent.ThreadPoolExecutor
        val end = System.currentTimeMillis() + 60_000
        while (worker.activeCount > 0 && System.currentTimeMillis() < end) Thread.sleep(20)
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        EpisodeTrailers.load(JSONObject())
        ReadyTrailer.letGo()
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        ReadyTrailer.letGo()
        EpisodeTrailers.load(JSONObject())
        OwnTrailers.clearForTests()
    }

    /** As a film kept in Listem, or the list of the day before, still has them. */
    private fun json() = JSONObject()
        .put("title", "Saplantı").put("original_title", "Obsession").put("year", "2026").put("id", 744).put("type", "movie").put("trailer", "abcdefghijk")
        .put("countries", JSONArray(listOf("US")))
        .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")))
        .put("apple", JSONObject().put("u", "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=1&id=2").put("w", 1912))
        .put("dm", JSONArray().put(JSONObject().put("k", "xaaaaa1").put("n", OwnTrailers.SUB)))

    @Test fun whatIsStillWrittenOfTheOthersIsPassedOver() {
        val p = Pick.from(json())
        assertEquals(listOf("abcdefghijk"), p.trailers.map { it.key })
        assertEquals("abcdefghijk", p.homeTrailer)
        assertEquals("abcdefghijk", TrailerActivity.bestTrailer(p))
        assertFalse("not kept with the film any more", p.toJson().has("apple"))
    }

    @Test fun aComingEpisodesComesFromYouTubeOrItsChannel() {
        fun play(own: String): String {
            EpisodeTrailers.load(JSONObject().put("episode_trailers", JSONArray().put(JSONObject().put("id", 9).put("video", "abcdefghijk").put("episode", 3)
                .put("at", System.currentTimeMillis() / 1000).put("dm", "xaaaaa1").put("own", own))))
            @Suppress("UNCHECKED_CAST")
            val all = EpisodeTrailers::class.java.getDeclaredField("found").apply { isAccessible = true }.get(EpisodeTrailers) as Map<Int, EpisodeTrailers.Found>
            return all.getValue(9).play
        }
        assertEquals("abcdefghijk", play(""))
    }

    /** 29 Aralık ("FROM", "Lioness"): closed to Türkiye, tried again at every opening before the film's other one came. */
    @Test fun aYouTubeVideoThatIsClosedHereIsPassedOverTheNextTime() {
        val p = Pick.from(json().put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")).put(JSONObject().put("k", "lmnopqrstuv").put("n", OwnTrailers.SUB))))
        assertEquals("lmnopqrstuv", TrailerActivity.bestTrailer(p))
        assertEquals("abcdefghijk", p.homeTrailer)
        // Its player had a bad moment: nothing is held against it.
        OwnTrailers.refused("lmnopqrstuv", "5")
        assertEquals("lmnopqrstuv", TrailerActivity.bestTrailer(p))
        OwnTrailers.refused("lmnopqrstuv", "150")
        assertEquals("abcdefghijk", TrailerActivity.bestTrailer(p))
        // With nothing better it is tried all the same.
        OwnTrailers.refused("abcdefghijk", "100")
        assertEquals("abcdefghijk", TrailerActivity.bestTrailer(p))
        assertEquals("lmnopqrstuv", StreailerTrailers.spare(p, setOf("abcdefghijk")))
        OwnTrailers.clearForTests()
        OwnTrailers.refused("abcdefghijk", "101")
        assertEquals("lmnopqrstuv", p.homeTrailer)
    }

    // ---------- YouTube's page ----------

    private fun TrailerActivity.its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

    /** kullanıcı, 30 Aralık: "Uygulama donuyor film sayfalarına dönüşlerde": it was made behind the film's page and thrown away. */
    @Test fun theFilmsPageMakesNoneOfYouTubesAndFragmanLoadsItsOwn() {
        val p = Pick.from(json())
        ReadyTrailer.ready(Robolectric.buildActivity(Activity::class.java).setup().get(), p)
        val worker = ReadyTrailer::class.java.getDeclaredField("worker").apply { isAccessible = true }.get(ReadyTrailer) as java.util.concurrent.ThreadPoolExecutor
        val end = System.currentTimeMillis() + 8_000
        while (worker.completedTaskCount == 0L || worker.activeCount > 0) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(20) }
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(200))
        assertEquals("", ReadyTrailer.heldKey())
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val screen = Robolectric.buildActivity(TrailerActivity::class.java,
            android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
        try {
            val page = shadowOf(screen.get().its("web") as WebView).lastLoadDataWithBaseURL.data
            assertTrue("it begins by itself", "held=false" in page)
            assertTrue("at 1080p", "sharp('hd1080')" in page)
        } finally { screen.pause().stop().destroy() }
    }
}
