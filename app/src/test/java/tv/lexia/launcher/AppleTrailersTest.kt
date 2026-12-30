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

/** 30 Aralık: Apple's Turkish trailers in LeXia's player; "bir fragman açılamadı ya da altyazısız kaldı sorunu istemiyorum". */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class AppleTrailersTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val address = "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=651376673&id=48139251&l=en-GB&aec=HD"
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
        AppleTrailers.clearForTests()
        OwnWords.clearForTests()
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        ReadyTrailer.letGo()
    }

    private fun json(id: Int = 744, atv: JSONObject? = dub(), country: String = "US") = JSONObject()
        .put("title", "Top Gun").put("id", id).put("type", "movie").put("trailer", "abcdefghijk").put("countries", JSONArray(listOf(country)))
        .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")).put(JSONObject().put("k", "lmnopqrstuv").put("n", "Türkçe dublaj fragman")))
        .also { o -> atv?.let { o.put("atv", it) } }

    private fun dub(u: String = address, w: Int = 1912) = JSONObject().put("u", u).put("w", w).put("d", 1)
    private fun sub() = JSONObject().put("u", address).put("w", 3840).put("l", "tr")

    private fun words() {
        val line = JSONObject().put("tStartMs", 1000).put("dDurationMs", 1500).put("segs", JSONArray().put(JSONObject().put("utf8", "Merhaba dostum.")))
        OwnWords.fetch = { _, _ -> Net.Fresh(JSONObject().put("651376673", JSONObject().put("events", JSONArray().put(line))).toString(), "x", null) }
        OwnWords.load()
    }

    @Test fun aDubbedOneIsTheFilmsFirstAndYouTubesStayBehind() {
        val p = Pick.from(json())
        assertEquals(listOf("LXA00000744", "abcdefghijk", "lmnopqrstuv"), p.trailers.map { it.key })
        assertEquals("LXA00000744", p.homeTrailer)
        assertEquals("LXA00000744", TrailerActivity.bestTrailer(p))
        assertEquals("Fragman", Pick.from(json(5, country = "TR")).trailers[0].label)
        val s = YouTubeStreams.find(p.homeTrailer, 1080, { true })!!
        assertEquals(address, s.video)
        assertTrue(TrailerFacts(s, p.trailers[0].label).spoken)
    }

    /** An address is good for the day's list alone. */
    @Test fun nothingOfItIsKeptWithTheFilm() {
        val kept = Pick.from(json()).toJson().toString()
        assertFalse("LXA" in kept || "play-edge" in kept)
    }

    @Test fun whatIsNotSureIsNotTaken() {
        val not = listOf(dub(u = "https://example.com/hls/playlist.m3u8?a=1"), dub(w = 1280), JSONObject().put("u", address).put("w", 1912))
        for (o in not) assertEquals("abcdefghijk", Pick.from(json(atv = o)).trailers[0].key)
    }

    @Test fun aSubtitledOnePlaysOnlyOnceItsWordsAreOnTheTv() {
        val p = Pick.from(json(atv = sub()))
        assertEquals("lmnopqrstuv", TrailerActivity.bestTrailer(p))
        assertNull(OwnTrailers.source("LXA00000744"))
        words()
        assertEquals("LXA00000744", TrailerActivity.bestTrailer(p))
        assertEquals("LXA00000744", p.homeTrailer)
        val facts = TrailerFacts(OwnTrailers.source("LXA00000744")!!, "Türkçe altyazılı fragman")
        assertFalse("seen with the sound on too", facts.spoken)
        assertFalse(facts.wordless || facts.subtitled || facts.foreignWords)
        val lines = TrailerWords.load("LXA00000744", facts, "")!!
        assertEquals(listOf(TrailerLine(1000, 2500, "Merhaba dostum.")), lines.lines)
        assertFalse(lines.spoken)
        // The file stays for the next start, with no line to the internet.
        OwnWords.clearForTests()
        OwnWords.fetch = { _, _ -> null }
        OwnWords.load()
        assertTrue(AppleTrailers.open("LXA00000744"))
    }

    @Test fun oneThatDoesNotOpenGivesWayAndTwoInARowShutThemAll() {
        val (a, b, c) = listOf(1, 2, 3).map { Pick.from(json(it)) }
        AppleTrailers.failed(a.homeTrailer)
        assertEquals("lmnopqrstuv", a.homeTrailer)
        AppleTrailers.played(b.homeTrailer)
        AppleTrailers.failed(b.homeTrailer)
        assertEquals("LXA00000003", c.homeTrailer)
        AppleTrailers.failed(Pick.from(json(4)).homeTrailer)
        assertEquals("lmnopqrstuv", c.homeTrailer)
    }

    private fun unanswered(): Pick {
        val p = Pick.from(json())
        @Suppress("UNCHECKED_CAST")
        val known = AppleTrailers::class.java.getDeclaredField("known").apply { isAccessible = true }.get(AppleTrailers) as MutableMap<String, AppleTrailers.Told>
        known["LXA00000744"] = AppleTrailers.Told("http://127.0.0.1:${silent.localPort}/playlist.m3u8", true, false, OwnTrailers.DUB)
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
        assertEquals("LXA00000744", its("id"))
        at(1_200)
        val web = its("web") as WebView
        assertEquals("made ready, not playing", true, its("webHeld"))
        assertEquals("LXA00000744", its("id"))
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
        assertEquals("LXA00000744", current())
        pass(4_500)
        settle()
        assertEquals("lmnopqrstuv", current())
        t.release()
    }
}
