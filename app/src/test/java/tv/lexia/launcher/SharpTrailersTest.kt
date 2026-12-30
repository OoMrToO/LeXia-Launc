package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.webkit.WebView
import android.widget.FrameLayout
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.time.Duration

/** 30 Aralık: the open 1080p files in LeXia's player; "bir fragman açılamadı ya da altyazısız kaldı sorunu istemiyorum". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SharpTrailersTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val address = "https://video.fandango.com/MPX/video/NBCU_Fandango/2026/11/3/Some_Film_(2026)-H-1080p.mp4"
    private fun imdb(ends: Long, video: String = "vi3890792985") = "https://imdb-video.media-imdb.com/mc/$video/${video}_1080p.mp4?Expires=$ends&Signature=a~B-c_&Key-Pair-Id=K1"
    private fun inHours(h: Long) = System.currentTimeMillis() / 1000 + h * 3600
    /** Takes every call and never answers. */
    private val silent = java.net.ServerSocket(0)
    private val folder = java.nio.file.Files.createTempDirectory("lexia").toFile()
    private val disk = Net.diskCache
    private val fetch = OwnWords.fetch

    @Before fun ready() {
        Fx.lite = false; Fx.slowOnly = false
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        Net.diskCache = File(folder, "img")
        OwnWords.fetch = { _, _ -> null }
        clear()
        StreailerTrailers.fetch = { null }
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        clear()
        OwnWords.fetch = fetch
        Net.diskCache = disk
        folder.deleteRecursively()
        silent.close()
    }

    private fun clear() {
        SharpTrailers.clearForTests()
        OwnWords.clearForTests()
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        ReadyTrailer.letGo()
    }

    private fun json(id: Int = 744, net: JSONObject? = turkish()) = JSONObject()
        .put("title", "Top Gun").put("id", id).put("type", "movie").put("imdb_id", "tt0092099").put("trailer", "abcdefghijk")
        .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")).put(JSONObject().put("k", "lmnopqrstuv").put("n", "Türkçe dublaj fragman")))
        .also { o -> net?.let { o.put("net", it) } }

    private fun turkish(u: String = address, k: String = "r0123456789ab") = JSONObject().put("u", u).put("k", k).put("d", 1).put("lu", -22.0)
    private fun sub() = JSONObject().put("u", address).put("k", "r0123456789ab").put("l", "tr")

    private fun words() {
        val lines = JSONArray().put(JSONArray(listOf(1000, 2500, "Merhaba dostum."))).put(JSONArray(listOf(9000, 9400, "Koş!")))
        OwnWords.fetch = { _, _ -> Net.Fresh(JSONObject().put("r0123456789ab", JSONObject().put("e", lines)).toString(), "x", null) }
        OwnWords.load()
    }

    @Test fun oneInTurkishIsTheFilmsFirstAndYouTubesStayBehind() {
        val p = Pick.from(json())
        assertEquals(listOf("LXS00000744", "abcdefghijk", "lmnopqrstuv"), p.trailers.map { it.key })
        assertEquals("LXS00000744", p.homeTrailer)
        assertEquals("LXS00000744", TrailerActivity.bestTrailer(p))
        assertEquals("Fragman", p.trailers[0].label)
        val s = YouTubeStreams.find(p.homeTrailer, 1080, { true })!!
        assertEquals(address, s.video)
        assertFalse("one whole file", s.hls)
        assertEquals("quieter than the others: lifted", 6, s.lift)
        assertTrue(TrailerFacts(s, p.trailers[0].label).spoken)
    }

    /** An address is good for the day's list alone. */
    @Test fun nothingOfItIsKeptWithTheFilm() {
        val kept = Pick.from(json()).toJson().toString()
        assertFalse("LXS" in kept || "fandango" in kept)
    }

    @Test fun whatIsNotSureIsNotTaken() {
        val not = listOf(
            turkish(u = "https://example.com/MPX/a.mp4"), turkish(u = "http://video.fandango.com/MPX/a.mp4"), turkish(k = "../a"),
            // Another language, and nothing to read.
            JSONObject().put("u", address).put("k", "r0123456789ab")
        )
        for (o in not) assertEquals("abcdefghijk", Pick.from(json(net = o)).trailers[0].key)
    }

    @Test fun aSubtitledOnePlaysOnlyOnceItsWordsAreOnTheTv() {
        val p = Pick.from(json(net = sub()))
        assertEquals("lmnopqrstuv", TrailerActivity.bestTrailer(p))
        assertNull(OwnTrailers.source("LXS00000744"))
        words()
        assertEquals("LXS00000744", TrailerActivity.bestTrailer(p))
        assertEquals("LXS00000744", p.homeTrailer)
        val facts = TrailerFacts(OwnTrailers.source("LXS00000744")!!, "Türkçe altyazılı fragman")
        assertFalse("seen with the sound on too", facts.spoken)
        assertFalse(facts.wordless || facts.subtitled || facts.foreignWords)
        val lines = TrailerWords.load("LXS00000744", facts, "")!!
        // A quick one stands long enough to be read.
        assertEquals(listOf(TrailerLine(1000, 2500, "Merhaba dostum."), TrailerLine(9000, 10_200, "Koş!")), lines.lines)
        assertFalse(lines.spoken || lines.high)
        // Put right in the next list: nothing of the old lines is shown again. This one has English lines in its picture.
        OwnWords.fetch = { _, _ -> Net.Fresh(JSONObject().put("r0123456789ab", JSONObject().put("e", JSONArray().put(JSONArray(listOf(1000, 2500, "Selam dostum.")))).put("h", 1)).toString(), "x", null) }
        OwnWords.load()
        val now = TrailerWords.load("LXS00000744", facts, "")!!
        assertEquals(listOf("Selam dostum."), now.lines.map { it.text })
        assertTrue(now.high)
        // The file stays for the next start, with no line to the internet.
        OwnWords.clearForTests()
        OwnWords.fetch = { _, _ -> null }
        OwnWords.load()
        assertTrue(SharpTrailers.open("LXS00000744"))
    }

    @Test fun aLongSentenceIsCutWhereItIsSaid() {
        val said = "Bu şehirde herkesin bir sırrı var ve ben o sırların hepsini tek tek öğrenmeden buradan hiçbir yere gitmeyeceğim, bunu bil."
        OwnWords.fetch = { _, _ -> Net.Fresh(JSONObject().put("r0123456789ab", JSONObject().put("e", JSONArray().put(JSONArray(listOf(0, 8000, said))))).toString(), "x", null) }
        OwnWords.load()
        Pick.from(json(net = sub()))
        val lines = TrailerWords.load("LXS00000744", TrailerFacts(OwnTrailers.source("LXS00000744")!!, OwnTrailers.SUB), "")!!.lines
        assertTrue(lines.size > 1 && lines.all { l -> l.text.split('\n').size <= 2 })
        assertEquals(said, lines.joinToString(" ") { it.text.replace('\n', ' ') })
        assertTrue(lines.zipWithNext().all { (a, b) -> a.to <= b.from && b.from in 2000..7000 })
    }

    /** IMDb's address is good for a day: asked for anew, and only the very same video's. */
    @Test fun anAddressAboutToEndIsAskedForAnew() {
        val asked = ArrayList<String>()
        fun says(vararg all: String) { SharpTrailers.fetch = { asked += it; JSONObject().put("meta", JSONObject().put("links", JSONArray(all.map { JSONObject().put("trailers", it) }))).toString() } }
        val good = imdb(inHours(9))
        says(good)
        Pick.from(json(net = turkish(good, "vi3890792985")))
        assertEquals(good, SharpTrailers.source("LXS00000744")!!.video)
        assertEquals("nothing to ask", 0, asked.size)
        val fresh = imdb(inHours(20))
        says(address, imdb(inHours(20), "vi1111111111"), fresh)
        Pick.from(json(net = turkish(imdb(inHours(-1)), "vi3890792985")))
        assertEquals(fresh, SharpTrailers.source("LXS00000744")!!.video)
        assertEquals(fresh, SharpTrailers.source("LXS00000744")!!.video)
        assertEquals("once", listOf("https://trailerio.cc/meta/movie/tt0092099.json"), asked)
        // Another video has other words: not taken in its place.
        SharpTrailers.clearForTests()
        says(address, imdb(inHours(20), "vi1111111111"))
        Pick.from(json(net = turkish(imdb(inHours(-1)), "vi3890792985")))
        assertNull(SharpTrailers.source("LXS00000744"))
        assertFalse("YouTube's meanwhile, with no waiting", SharpTrailers.open("LXS00000744"))
        SharpTrailers.clearForTests()
        SharpTrailers.fetch = { throw java.io.IOException("no line") }
        Pick.from(json(net = turkish(imdb(inHours(-1)), "vi3890792985")))
        assertNull(SharpTrailers.source("LXS00000744"))
    }

    @Test fun oneThatDoesNotOpenGivesWayAndTwoInARowShutThemAll() {
        val (a, b, c) = listOf(1, 2, 3).map { Pick.from(json(it)) }
        SharpTrailers.failed(a.homeTrailer)
        assertEquals("lmnopqrstuv", a.homeTrailer)
        SharpTrailers.played(b.homeTrailer)
        SharpTrailers.failed(b.homeTrailer)
        assertEquals("LXS00000003", c.homeTrailer)
        SharpTrailers.failed(Pick.from(json(4)).homeTrailer)
        assertEquals("lmnopqrstuv", c.homeTrailer)
    }

    private fun unanswered(): Pick {
        val p = Pick.from(json())
        @Suppress("UNCHECKED_CAST")
        val known = SharpTrailers::class.java.getDeclaredField("known").apply { isAccessible = true }.get(SharpTrailers) as MutableMap<String, SharpTrailers.Told>
        known["LXS00000744"] = SharpTrailers.Told("http://127.0.0.1:${silent.localPort}/a.mp4", "r0123456789ab", true, false, -22.0, "Fragman", "")
        return p
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle() = repeat(20) { Thread.sleep(10); pass(10) }

    @Test fun onTheTrailersPageYouTubesIsReadyBehindItAndTakesOverAfterThreeSeconds() {
        val p = unanswered()
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val t0 = android.os.SystemClock.uptimeMillis()
        // Opening the page moves the test's clock already.
        fun at(ms: Long) = pass(maxOf(1L, t0 + ms - android.os.SystemClock.uptimeMillis()))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
        val page = screen.get()
        fun its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(page)
        assertEquals("LXS00000744", its("id"))
        at(1_200)
        val web = its("web") as WebView
        assertEquals("made ready, not playing", true, its("webHeld"))
        assertEquals("LXS00000744", its("id"))
        at(4_000)
        settle()
        assertEquals("lmnopqrstuv", its("id"))
        assertEquals(false, its("nativeMode"))
        assertEquals(web, its("web"))
        assertTrue("play('lmnopqrstuv'" in shadowOf(web).lastEvaluatedJavascript)
        screen.pause().stop().destroy()
    }

    @Test fun behindThePagesTooYouTubesTakesOver() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val t = HeroTrailer(activity, stage)
        fun current() = HeroTrailer::class.java.getDeclaredField("current").apply { isAccessible = true }.get(t)
        val p = unanswered()
        t.start(p.homeTrailer, p)
        settle()
        assertEquals("LXS00000744", current())
        pass(4_500)
        settle()
        assertEquals("lmnopqrstuv", current())
        t.release()
    }
}
