package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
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
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/**
 * The film page's "Detaylar" (kullanıcı, 26 Aralık: "film sayfasında detaylara giriyoruz ya"). A film opened from
 * "Benzerleri", a long row of Keşfet or an actor's page comes with little: its actors, similar films, director, length,
 * age and platform were asked for, came, and were not put on the page.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class DetailFactsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    /** Numbers no film has: the build machine can ask the real TMDB. */
    private fun title(n: Int, kind: String = "movie") = Pick(
        title = "Eksik $n", meta = "", overview = "Konu.", backdrop = "/eksik$n.jpg", reason = "", trailer = "", logo = "", imdb = 0.0,
        year = "2020", genres = listOf("Bilim-Kurgu"), runtime = 0, id = 1_999_965_000 + n, poster = "/eksikafis$n.jpg", kind = kind
    )

    private fun JSONObject.whole(similar: List<Pick>) = put("director", "Anthony Russo, Joe Russo").put("runtime", 120).put("cert", "13+")
        .put("where", JSONArray(listOf("Netflix"))).put("similar", JSONArray(similar.map { it.toJson() }))
        .put("cast", JSONArray(listOf(JSONObject().put("name", "Ada Oyuncu").put("role", "Self"))))

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
    }

    private fun settle(times: Int = 20) = repeat(times) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40)) }
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun said(a: Activity) = views(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotEmpty() }.map { it.text.toString() }
    private fun after(all: List<String>, name: String) = all.getOrNull(all.indexOf(name) + 1).takeIf { name in all }

    private fun page(p: Pick, test: (DetailActivity) -> Unit) {
        val c = Robolectric.buildActivity(DetailActivity::class.java,
            Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true))
        c.create().start().postCreate(null).resume()
        val a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        try { test(a) } finally { a.finish(); c.pause().stop().destroy() }
    }

    private fun DetailActivity.answered(before: Pick, full: Pick) =
        DetailActivity::class.java.getDeclaredMethod("completed", Pick::class.java, Pick::class.java).apply { isAccessible = true }.invoke(this, before, full)
    private fun DetailActivity.film() = DetailActivity::class.java.getDeclaredField("film").apply { isAccessible = true }.get(this) as Pick

    @Test fun whatComesLaterIsPutOnThePage() = page(title(1)) { a ->
        var all = said(a)
        assertFalse("no empty rows, no tabs to them", all.any { it in setOf("Oyuncular", "OYUNCULAR", "Benzerleri", "BENZER FİLMLER", "Platformda var") })
        a.answered(a.film(), Pick.from(a.film().toJson().whole(listOf(title(8), title(9)))))
        settle()
        all = said(a)
        for (w in listOf("Oyuncular", "YÖNETMEN VE OYUNCULAR", "Anthony Russo", "Joe Russo", "Kendisi", "Benzerleri", "BENZER FİLMLER", "Eksik 8", "Eksik 9", "Platformda var"))
            assertEquals("$w: $all", 1, all.count { it == w })
        assertEquals("NETFLIX", after(all, "Platformda var"))
        assertEquals("Bilim Kurgu", after(all, "TÜR"))
        assertEquals("Anthony Russo, Joe Russo", after(all, "YÖNETMENLER"))
        assertEquals("2 sa", after(all, "SÜRE"))
        assertEquals("13+", after(all, "YAŞ SINIRI"))
        assertEquals("Ada Oyuncu", after(all, "BAŞROLLER"))
        assertEquals("beside the facts and under Hakkında", 2, all.count { it == "13+" })
        // The tabs in the page's own order.
        assertEquals(listOf("Oyuncular", "Benzerleri", "Hakkında"), all.filter { it in setOf("Oyuncular", "Benzerleri", "Hakkında") })
    }

    @Test fun aWholeFilmStandsOnceFromTheStart() = page(Pick.from(title(2).toJson().whole(listOf(title(8))))) { a ->
        val before = said(a)
        a.answered(a.film(), Pick.from(a.film().toJson().put("tagline", "Slogan")))
        settle()
        for (w in listOf("YÖNETMEN VE OYUNCULAR", "BENZER FİLMLER", "Platformda var", "SÜRE")) {
            assertEquals(w, 1, before.count { it == w })
            assertEquals(w, 1, said(a).count { it == w })
        }
    }

    /** TMDB gives no length for a series any more: none of the list's 94 had one. Its last episode's is known. */
    @Test fun aSeriesSaysHowLongAnEpisodeIs() = page(Pick.from(title(3, "tv").toJson().put("director", "Vince Gilligan"))) { a ->
        assertTrue(said(a).toString(), "YARATICI VE OYUNCULAR" in said(a))
        assertEquals("Vince Gilligan", after(said(a), "YARATICI"))
        DetailActivity::class.java.getDeclaredMethod("factsCame", SeriesRhythm.Facts::class.java).apply { isAccessible = true }.invoke(a, SeriesRhythm.Facts(episodeMinutes = 47))
        settle(3)
        assertEquals("47 dk", after(said(a), "BÖLÜM SÜRESİ"))
        assertFalse("SÜRE" in said(a))
    }

    @Test fun whatTmdbSaysOfATitle() {
        val o = JSONObject("""{"runtime":0,"credits":{"cast":[{"name":"A","character":"B","profile_path":null}],
            "crew":[{"job":"Director","name":"Anthony Russo"},{"job":"Writer","name":"X"},{"job":"Director","name":"Joe Russo"},{"job":"Director","name":"Üçüncü"}]},
            "recommendations":{"results":[{"id":5,"title":"Benzer","media_type":"movie","poster_path":"/p.jpg","backdrop_path":"/b.jpg","overview":"Konu","release_date":"2020-01-01"},
              {"id":6,"title":"Özetsiz","media_type":"movie","poster_path":"/p.jpg","backdrop_path":"/b.jpg","overview":""}]},
            "release_dates":{"results":[{"iso_3166_1":"US","release_dates":[{"certification":"PG-13"}]}]}}""")
        val p = TmdbDiscover.filled(title(5), o)!!
        assertEquals("Anthony Russo, Joe Russo", p.director)
        assertEquals(listOf("Benzer"), p.similar.map { it.title })
        assertEquals("13+", p.cert)
        val s = TmdbDiscover.filled(title(6, "tv"), JSONObject("""{"created_by":[{"name":"A"},{"name":"B"}],"episode_run_time":[],"last_episode_to_air":{"season_number":1,"runtime":52},
            "content_ratings":{"results":[{"iso_3166_1":"TR","rating":"15+"}]}}"""))!!
        assertEquals("A, B", s.director)
        assertEquals("16+", s.cert)
        assertEquals(52, s.runtime)
        // What the title has already stays.
        val own = Pick.from(title(7).toJson().whole(listOf(title(8))))
        assertEquals(listOf("Eksik 8"), TmdbDiscover.filled(own, o)!!.similar.map { it.title })
    }

    @Test fun theBooksAuthorIsNotCalledTheBook() {
        val crew = TmdbDiscover.crewOf(listOf("Novel" to "Frank Herbert", "Screenplay" to "Jon Spaihts").map { (job, name) -> JSONObject().put("job", job).put("name", name) })
        assertEquals(listOf("Senaryo" to "Jon Spaihts", "Eserin yazarı" to "Frank Herbert"), crew)
    }

    /** Two directors are two people ("Senin için" took "A, B" for one, and nothing was like it). */
    @Test fun twoDirectorsAreTwoPeople() {
        fun film(n: Int, directors: String) = Pick.from(title(20 + n).toJson().put("director", directors))
        val liked = ForYou.favorites(listOf(film(1, "Anthony Russo, Joe Russo"), film(2, "Joe Russo")), emptyList())
        assertEquals(listOf("Joe Russo"), liked.map { it.name })
    }
}
