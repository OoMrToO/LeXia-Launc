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
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertSame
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
 * series' trailers come from YouTube again, and its page made ready is never spoken to before it can hear.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class YouTubeOnlyTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }

    /** As on the TV: YouTube gives no direct streams. */
    @Before fun ready() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        AppleTrailers.clearForTests()
        DailyTrailers.clearForTests(asking = true)
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        EpisodeTrailers.load(JSONObject())
        ReadyTrailer.letGo()
        OwnTrailers.youTubeOnly = true
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        ReadyTrailer.letGo()
        EpisodeTrailers.load(JSONObject())
        DailyTrailers.clearForTests()
        AppleTrailers.clearForTests()
    }

    /** As a film kept in Listem, or the list of the day before, still has them. */
    private fun json(dm: Boolean = true) = JSONObject()
        .put("title", "Saplantı").put("original_title", "Obsession").put("year", "2026").put("id", 744).put("type", "movie").put("trailer", "abcdefghijk")
        .put("countries", JSONArray(listOf("US")))
        .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")))
        .put("apple", JSONObject().put("u", "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=1&id=2").put("w", 1912))
        .also { if (dm) it.put("dm", JSONArray().put(JSONObject().put("k", "xaaaaa1").put("n", DailyTrailers.SUB))) }

    @Test fun whatIsStillWrittenOfTheOthersIsPassedOver() {
        val p = Pick.from(json())
        assertEquals(listOf("abcdefghijk"), p.trailers.map { it.key })
        assertEquals("abcdefghijk", p.homeTrailer)
        assertEquals("abcdefghijk", TrailerActivity.bestTrailer(p))
        assertFalse("not kept with the film any more", p.toJson().has("apple"))
    }

    @Test fun nobodyElseIsAskedForAFilmOutsideTheList() {
        val asked = ArrayList<String>()
        DailyTrailers.fetch = { asked.add(it); null }
        val p = Pick.from(json(dm = false))
        assertTrue(DailyTrailers.known(p))
        DailyTrailers.lookup(p)
        assertEquals(emptyList<String>(), asked)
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

    // ---------- YouTube's page made ready ----------

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun held(): ReadyTrailer.HeldWeb? =
        ReadyTrailer::class.java.getDeclaredField("heldWeb").apply { isAccessible = true }.get(ReadyTrailer) as ReadyTrailer.HeldWeb?

    private fun TrailerActivity.its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

    /** The film's page made it ready; "Fragman" is pressed once [first] was done with it. */
    private fun pressed(first: (WebView) -> Unit, then: (WebView, TrailerActivity) -> Unit) {
        val p = Pick.from(json())
        ReadyTrailer.ready(Robolectric.buildActivity(Activity::class.java).setup().get(), p, web = true)
        val end = System.currentTimeMillis() + 8_000
        while (held() == null) { assertTrue("made ready", System.currentTimeMillis() < end); Thread.sleep(20); pass(20) }
        val made = held()!!.view
        first(made)
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val screen = Robolectric.buildActivity(TrailerActivity::class.java,
            android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
        try { then(made, screen.get()) } finally { screen.pause().stop().destroy() }
    }

    @Test fun pressedBeforeThePageCanHearItLoadsAsItAlwaysDid() = pressed({}) { made, a ->
        val web = a.its("web") as WebView
        assertNotSame("what it was told would be lost", made, web)
        assertTrue("it begins by itself", "held=false" in shadowOf(web).lastLoadDataWithBaseURL.data)
        assertEquals(false, a.its("webHeld"))
    }

    @Test fun pressedOnceItCanHearItPlaysAtOnce() = pressed({ shadowOf(it).webChromeClient.onReceivedTitle(it, "l") }) { made, a ->
        assertSame(made, a.its("web"))
        assertTrue("play('abcdefghijk'" in shadowOf(made).lastEvaluatedJavascript)
    }
}
