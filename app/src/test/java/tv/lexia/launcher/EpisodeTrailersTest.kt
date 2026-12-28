package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * TV, 22 Aralık ("Takip ettiğim dizilerin yeni fragmanı düşünce göremiyorum, bölüm bölüm fragman veriyorlar"):
 * a Turkish series' newest episode trailer, found by the daily job (scripts/episode_trailers.py) and read from
 * the day's list. The TV asks nothing itself ("sürekli sorgulayacak, yoracak şekilde yapmamalı").
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class EpisodeTrailersTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = MediaPlaybackStore(app)
    private val hour = 60 * 60 * 1000L
    private val day = 24 * hour

    /** An id of its own for each test: episode dates ([Episodes]) stay for the run. */
    private val number = ++count

    private companion object { var count = 0 }

    private fun series(name: String, vararg countries: String = arrayOf("TR"), trailer: String = "", kind: String = "tv") = Pick(
        title = name, meta = "", overview = "", backdrop = "/s$number${name.length}.jpg", reason = "", trailer = trailer, logo = "",
        imdb = 0.0, year = "2025", genres = emptyList(), runtime = 0, id = 880_000 + number * 100 + name.length, kind = kind,
        imdbId = "tt88${number}00${name.length}", countries = countries.toList()
    )

    /** The day's list with [t], "79. bölüm" [ago] old. */
    private fun list(p: Pick, video: String = "OWN79aaaaaa", episode: Int = 79, part: Int = 1, ago: Long = 22 * hour) =
        JSONObject().put("episode_trailers", JSONArray().put(JSONObject().put("id", p.id).put("title", p.title)
            .put("video", video).put("episode", episode).put("part", part).put("at", System.currentTimeMillis() - ago)))

    @Before fun setUp() {
        Prefs(app).trailerNative = false
        Prefs(app).watchlist = emptyList()
        EpisodeTrailers.load(JSONObject())
        StreailerTrailers.init(app)
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        StreailerTrailers.complete = { null }
    }

    @After fun tearDown() {
        EpisodeTrailers.load(JSONObject())
        StreailerTrailers.clearForTests()
        StreailerTrailers.complete = { TmdbDiscover.complete(it) }
    }

    // ---------- The day's list ----------

    private fun date(daysAgo: Int): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(System.currentTimeMillis() - daysAgo * day))

    private fun shown(p: Pick, out: Episodes.Next? = null) = EpisodeTrailers.coming(p, out)

    /** [list] with the series' season (a foreign one's), or the same episode as TMDB counts it. */
    private fun JSONObject.with(name: String, value: Any) = also { it.getJSONArray("episode_trailers").getJSONObject(0).put(name, value) }

    @Test fun theDaysListTellsASeriesTrailer() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p))
        assertEquals("OWN79aaaaaa", shown(p)?.video)
        assertEquals("79. bölüm fragmanı", shown(p)?.label)
        assertNull(shown(series("Yeraltı")))
        EpisodeTrailers.load(list(p, part = 2))
        assertEquals("79. bölüm 2. fragmanı", shown(p)?.label)
        EpisodeTrailers.load(list(p, "DEXTER209aa", 9).with("season", 3))
        assertEquals("3. sezon 9. bölüm fragmanı", shown(p)?.label)
    }

    @Test fun aFilmWithTheSameNumberHasNone() {
        EpisodeTrailers.load(list(series("Uzak Şehir")))
        assertNull(shown(series("Uzak Şehir", kind = "movie")))
    }

    @Test fun anOldListsTrailerIsNoNews() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p, ago = 12 * day))
        assertNull(shown(p))
    }

    @Test fun anUnexpectedListIsNothing() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p, video = "javascript:x"))
        assertNull(shown(p))
        EpisodeTrailers.load(list(p, episode = 0))
        assertNull(shown(p))
        EpisodeTrailers.load(JSONObject().put("episode_trailers", "yok"))
        assertNull(shown(p))
    }

    @Test fun theTrailerGoesOnceItsEpisodeIsOut() {
        val p = series("Yeraltı")
        // By the days alone: posted five days ago, an episode out since.
        EpisodeTrailers.load(list(p, "OWN28_1aaaa", 28, ago = 5 * day))
        assertNotNull(shown(p, Episodes.Next(date(7), 2, 7)))
        assertNull(shown(p, Episodes.Next(date(1), 2, 8)))
        // By the season it says.
        EpisodeTrailers.load(list(p, "DEXTER209aa", 9).with("season", 3))
        assertNotNull(shown(p, Episodes.Next(date(1), 3, 8)))
        assertNull(shown(p, Episodes.Next(date(0), 3, 9)))
        // As TMDB counts the channel's 79th: still coming, out by the list, and its day passed.
        fun of(daysAgo: Int) = JSONObject().put("season", 3).put("episode", 16).put("date", date(daysAgo))
        EpisodeTrailers.load(list(p).with("of", of(-3)))
        assertNotNull(shown(p, Episodes.Next(date(4), 3, 15)))
        assertNull(shown(p, Episodes.Next(date(0), 3, 16)))
        EpisodeTrailers.load(list(p).with("of", of(1)))
        assertNull(shown(p, Episodes.Next(date(8), 3, 15)))
    }

    /** [p] watched in LeXia to the end of its last episode out. */
    private fun caughtUp(p: Pick) = p.also {
        store.finish("${p.imdbId}:3:8")
        store.saveLast(p.key, "${p.imdbId}:3:8")
        Episodes.own(p.id, Episodes.Next(date(2), 3, 8), null)
    }

    // ---------- The pages ----------

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun idle(ms: Long = 50) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(20)
            idle()
        }
    }

    private fun says(a: Activity, text: String) = views(a.window.decorView).any { it is TextView && it.text.toString() == text }

    @Test fun theTrailerPageOpensWithTheEpisodesTrailerAndKeepsTheSeriesOwnInItsMenu() {
        val p = series("Uzak Şehir", trailer = "GENERALaaaa")
        val from = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true).get()
        Prefs(app).noticeSeenAt = ""
        TrailerActivity.openEpisode(from, p, EpisodeTrailers.Found("OWN79aaaaaa", 79, 1, System.currentTimeMillis()))
        until("the trailer page opens") { shadowOf(from).peekNextStartedActivity() != null }
        val intent: Intent = shadowOf(from).nextStartedActivity
        assertEquals("OWN79aaaaaa", intent.getStringExtra("id"))
        ActivityScenario.launch<TrailerActivity>(intent).use { scenario ->
            idle(1_000)
            scenario.onActivity { a ->
                assertFalse(a.isFinishing)
                assertTrue("both trailers to choose from", says(a, "Fragmanlar"))
            }
        }
        // Watched: the bell does not tell it any more.
        val told = JSONObject(Prefs(app).noticeSeenAt).optLong("eptrailer:OWN79aaaaaa")
        assertTrue(told > 0 && System.currentTimeMillis() - told > 3 * day)
    }

    /** 28 Aralık: the episode's trailer plays only on YouTube, and the series' very first one came up in its place. */
    @Test fun anotherTrailerNeverTakesTheEpisodesPlace() {
        val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        try {
            val p = series("Eşref Tek", trailer = "GENERALaaaa")
            val from = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true).get()
            TrailerActivity.openEpisode(from, p, EpisodeTrailers.Found("OWN3aaaaaaa", 3, 1, System.currentTimeMillis()))
            until("the trailer page opens") { shadowOf(from).peekNextStartedActivity() != null }
            ActivityScenario.launch<TrailerActivity>(shadowOf(from).nextStartedActivity).use { scenario ->
                var page: TrailerActivity? = null
                scenario.onActivity { page = it }
                val a = page!!
                fun field(name: String) = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(a)
                until("YouTube's player is there") { field("web") != null }
                val web = field("web") as android.webkit.WebView
                shadowOf(web).webChromeClient.onReceivedTitle(web, "e:150")
                assertEquals("OWN3aaaaaaa", field("id"))
                // The YouTube app gets this very video.
                assertTrue(a.isFinishing)
                val next = shadowOf(a).nextStartedActivity
                assertTrue("${next?.data}", next?.data.toString().contains("OWN3aaaaaaa"))
            }
        } finally {
            blocked.setLong(YouTubeStreams, 0L)
        }
    }

    /** What "Fragman" on [p]'s page opens. */
    private fun fragmanOpens(p: Pick): String? {
        EpisodeTrailers.load(list(p))
        val intent = Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true)
        ActivityScenario.launch<DetailActivity>(intent).use { scenario ->
            idle(1_000)
            var page: DetailActivity? = null
            scenario.onActivity { page = it }
            page!!.onWindowFocusChanged(true)
            views(page!!.window.decorView).first { v ->
                v.hasOnClickListeners() && views(v).any { it is TextView && it.text.toString() == "Fragman" }
            }.performClick()
            until("the trailer page opens") { shadowOf(page).peekNextStartedActivity() != null }
            return shadowOf(page).nextStartedActivity.getStringExtra("id")
        }
    }

    @Test fun onAFollowedSeriesPageFragmanOpensTheNewestEpisodesTrailer() {
        val p = caughtUp(series("Uzak Şehir", trailer = "GENERALaaaa"))
        Prefs(app).watchlist = listOf(p)
        assertEquals("OWN79aaaaaa", fragmanOpens(p))
    }

    /** "Dizileri açmadan fragman vermesi mantıklı değil" (kullanıcı, 23 Aralık). */
    @Test fun onAListemSeriesNeverOpenedFragmanOpensTheSeriesOwnTrailer() {
        val p = series("Uzak Şehir", trailer = "GENERALaaaa")
        Prefs(app).watchlist = listOf(p)
        assertEquals("GENERALaaaa", fragmanOpens(p))
    }

    @Test fun onAnotherSeriesPageFragmanOpensTheSeriesOwnTrailer() {
        assertEquals("GENERALaaaa", fragmanOpens(series("Uzak Şehir", trailer = "GENERALaaaa")))
    }
}
