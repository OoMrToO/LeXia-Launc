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

    @Test fun theDaysListTellsASeriesTrailer() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p))
        assertEquals("OWN79aaaaaa", EpisodeTrailers.shown(p, store, listed = true)?.video)
        assertEquals("79. bölüm fragmanı", EpisodeTrailers.shown(p, store, listed = true)?.label)
        assertNull(EpisodeTrailers.shown(series("Yeraltı"), store, listed = true))
        EpisodeTrailers.load(list(p, part = 2))
        assertEquals("79. bölüm 2. fragmanı", EpisodeTrailers.shown(p, store, listed = true)?.label)
    }

    /** The day's list with a foreign series' trailer, "2x09" (it says its season). */
    private fun foreign(p: Pick) = list(p, "DEXTER209aa", 9).also {
        it.getJSONArray("episode_trailers").getJSONObject(0).put("season", 3)
    }

    @Test fun aForeignSeriesTrailerSaysItsSeasonAndComesOnceCaughtUp() {
        val p = series("Dexter: Diriliş", "US")
        EpisodeTrailers.load(foreign(p))
        // In Listem to be watched one day: its new episode's trailer would give it away.
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
        watched(p, 7)
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
        watched(p, 8)
        assertEquals("3. sezon 9. bölüm fragmanı", EpisodeTrailers.shown(p, store, listed = true)?.label)
        assertEquals("DEXTER209aa", EpisodeTrailers.shown(p, store, listed = false)?.video)
    }

    @Test fun aFilmWithTheSameNumberHasNone() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p))
        assertNull(EpisodeTrailers.shown(series("Uzak Şehir", kind = "movie"), store, listed = true))
    }

    @Test fun anOldListsTrailerIsNoNews() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p, ago = 12 * day))
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
    }

    @Test fun anUnexpectedListIsNothing() {
        val p = series("Uzak Şehir")
        EpisodeTrailers.load(list(p, video = "javascript:x"))
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
        EpisodeTrailers.load(list(p, episode = 0))
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
        EpisodeTrailers.load(JSONObject().put("episode_trailers", "yok"))
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
    }

    // ---------- No spoilers ----------

    private fun date(daysAgo: Int): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(System.currentTimeMillis() - daysAgo * day))

    @Test fun aSeriesNotWatchedHereShowsItsTrailer() {
        val p = series("Uzak Şehir")
        Episodes.own(p.id, Episodes.Next(date(2), 3, 8), null)
        EpisodeTrailers.load(list(p))
        assertEquals("OWN79aaaaaa", EpisodeTrailers.shown(p, store, listed = true)?.video)
    }

    @Test fun oneWatchedFromBehindShowsItOnlyOnceCaughtUp() {
        val p = series("Uzak Şehir")
        Episodes.own(p.id, Episodes.Next(date(2), 3, 8), null)
        EpisodeTrailers.load(list(p))
        store.saveLast(p.key, "${p.imdbId}:3:7")
        store.markFinished("${p.imdbId}:3:7")
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
        store.markFinished("${p.imdbId}:3:8")
        assertEquals("OWN79aaaaaa", EpisodeTrailers.shown(p, store, listed = true)?.video)
    }

    @Test fun theTrailerGoesOnceItsEpisodeIsOut() {
        val p = series("Yeraltı")
        EpisodeTrailers.load(list(p, "OWN28_1aaaa", 28, ago = 5 * day))
        Episodes.own(p.id, Episodes.Next(date(7), 2, 7), null)
        assertNotNull(EpisodeTrailers.shown(p, store, listed = true))
        Episodes.own(p.id, Episodes.Next(date(1), 2, 8), null)
        assertNull(EpisodeTrailers.shown(p, store, listed = true))
    }

    // ---------- The bell ----------

    private fun lists(vararg o: JSONObject) = JSONObject().put("episode_trailers", JSONArray().apply {
        o.forEach { put(it.getJSONArray("episode_trailers").getJSONObject(0)) }
    })

    /** [p] watched in LeXia up to its [episode]th; its last one out is the 8th. */
    private fun watched(p: Pick, episode: Int) = p.also {
        WatchHistory(app).played(p)
        store.saveLast(p.key, "${p.imdbId}:3:$episode")
        store.markFinished("${p.imdbId}:3:$episode")
        Episodes.own(p.id, Episodes.Next(date(2), 3, 8), null)
    }

    @Test fun theBellTellsOnlyOfSeriesFollowed() {
        val listed = series("Uzak Şehir")
        val upToDate = watched(series("Yeraltı"), 8)
        val stranger = series("Teşkilat Dizisi")
        Prefs(app).watchlist = listOf(listed)
        EpisodeTrailers.load(lists(list(listed), list(upToDate, "OWN28_2aaaa", 28, 2), list(stranger, "TRT199aaaaa", 199)))
        assertEquals(setOf(listed.key to "OWN79aaaaaa", upToDate.key to "OWN28_2aaaa"),
            EpisodeTrailers.news(app).map { it.first.key to it.second.video }.toSet())
    }

    // The owner, 22 Aralık: "takip etmediğim dizinin niye fragmanını göreyim".
    @Test fun aSeriesTriedAndLeftIsNotTold() {
        val left = watched(series("Yeraltı"), 1)
        val unknown = series("Kızılcık Şerbeti").also { WatchHistory(app).played(it) }
        EpisodeTrailers.load(lists(list(left), list(unknown)))
        assertEquals(emptyList<String>(), EpisodeTrailers.news(app).map { it.first.title })
    }

    @Test fun aSeriesBothInListemAndWatchedIsToldOnce() {
        val p = series("Uzak Şehir")
        Prefs(app).watchlist = listOf(p)
        WatchHistory(app).played(p)
        EpisodeTrailers.load(list(p))
        assertEquals(1, EpisodeTrailers.news(app).size)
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
        val p = series("Uzak Şehir", trailer = "GENERALaaaa")
        Prefs(app).watchlist = listOf(p)
        assertEquals("OWN79aaaaaa", fragmanOpens(p))
    }

    @Test fun onAnotherSeriesPageFragmanOpensTheSeriesOwnTrailer() {
        assertEquals("GENERALaaaa", fragmanOpens(series("Uzak Şehir", trailer = "GENERALaaaa")))
    }
}
