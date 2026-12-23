package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.text.Layout
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The bell opened on the home screen: "DİZİLERİN", a card for each series, every word on it whole. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class BellCardTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = MediaPlaybackStore(app)
    private val day = 24 * 60 * 60_000L

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun next(inDays: Int, season: Int, episode: Int) = Episodes.Next(SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(System.currentTimeMillis() + inDays * day)), season, episode)

    private fun series(n: Int, name: String) = Pick(
        title = name, meta = "", overview = "", backdrop = "/zil$n.jpg", reason = "", trailer = "", logo = "", imdb = 0.0, year = "2025",
        genres = emptyList(), runtime = 0, kind = "tv", id = 550_000 + n, imdbId = "tt5500$n"
    ).also { p -> for (e in 11..12) { store.finish("tt5500$n:10:$e"); store.saveLast(p.key, "tt5500$n:10:$e") } }

    @After fun tearDown() {
        Net.onlyHosts = null
        Prefs(app).watchlist = emptyList()
        EpisodeTrailers.load(JSONObject())
    }

    @Test fun aCardForEachSeriesWithEveryWordWhole() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val out = series(1, "Çıkan Dizi").also { Episodes.own(it.id, next(-1, 10, 13), next(6, 10, 14)) }
        val piled = series(2, "Biriken Dizi").also { Episodes.own(it.id, next(-1, 10, 14), next(6, 10, 15)) }
        val tonight = series(3, "Bugünkü Dizi").also { Episodes.own(it.id, next(-7, 10, 12), next(0, 10, 13)) }
        val trailer = series(4, "Fragmanlı Dizi").also { Episodes.own(it.id, next(-2, 10, 12), next(5, 10, 13)) }
        val season = series(5, "Yeni Sezonlu").also {
            store.saveSeasons(it.key, mapOf(10 to 12, 11 to 1))
            Episodes.own(it.id, next(-1, 11, 1), next(6, 11, 2))
        }
        Prefs(app).watchlist = listOf(out, piled, tonight, trailer, season)

        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val home = Robolectric.buildActivity(MainActivity::class.java)
        home.create().start().postCreate(null).resume()
        val a = home.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        // The home screen's own film list is read by now, and no other comes: then this test's trailer.
        for (i in 1..30) { Thread.sleep(50); idle(50) }
        EpisodeTrailers.load(JSONObject().put("episode_trailers", JSONArray().put(JSONObject().put("id", trailer.id).put("video", "OWN79aaaaaa")
            .put("season", 10).put("episode", 13).put("part", 1).put("at", System.currentTimeMillis() - day))))
        MainActivity::class.java.getDeclaredMethod("openNotices").apply { isAccessible = true }.invoke(a)
        idle(1_500)
        val bell = MainActivity::class.java.getDeclaredField("menu").apply { isAccessible = true }.get(a) as View
        val texts = views(bell).filterIsInstance<TextView>().filter { it.isShown }
        val said = texts.map { it.text.toString() }
        assertEquals(1, said.count { it == "DİZİLERİN" })
        for (p in listOf(out, piled, tonight, trailer, season)) assertEquals(p.title, 1, said.count { it == p.title })
        for (word in listOf("YENİ", "2", "BÖLÜM", "BUGÜN", "FRAGMAN", "YENİ BÖLÜM  ·  10. sezon 13. bölüm",
            "YENİ SEZON  ·  11. sezon 1. bölüm")) assertTrue("$word: $said", word in said)
        // Which episode is always said, whole; the kind goes when both do not fit (the corner says it).
        assertTrue("$said", said.any { it.endsWith("10. sezon 13. bölümden devam") })
        assertTrue("$said", said.any { "10. sezon 13. bölüm  ·  " in it })
        val cut = texts.filter { t -> t.layout?.let { l -> (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 } } == true }.map { it.text.toString() }
        assertEquals(emptyList<String>(), cut.filter { "bölüm" in it })
        // Whichever day of the week it is.
        val kicker = texts.first { "10. sezon 13. bölüm  ·  " in it.text }
        val room = (kicker.parent as View).width
        for (d in listOf("Pazartesi", "Çarşamba", "Perşembe", "Cumartesi", "28 Haz"))
            assertTrue(d, Layout.getDesiredWidth("10. sezon 13. bölüm  ·  $d", kicker.paint) <= room)
        a.finish()
        home.pause().stop().destroy()
    }
}
