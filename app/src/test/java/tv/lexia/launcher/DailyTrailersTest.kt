package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.webkit.WebView
import androidx.media3.common.Player
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * kullanıcı, 29 Aralık: YouTube'un ağır sayfası TV'yi kasıyor; Dailymotion'daki önce, YouTube en son, 720p hiç, ve
 * "Fragman"a basınca hazır: "ben bişey anlamayayım açarken".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class DailyTrailersTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val key = "LXD_xaaaaa1"

    @Before fun ready() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        AppleTrailers.clearForTests()
        DailyTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        ReadyTrailer.letGo()
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        DailyTrailers.clearForTests()
        AppleTrailers.clearForTests()
        ReadyTrailer.letGo()
    }

    private fun json(id: Int = 744, dm: List<Pair<String, String>>? = listOf("xaaaaa1" to DailyTrailers.SUB), apple: Boolean = false) = JSONObject()
        .put("title", "Saplantı").put("original_title", "Obsession").put("year", "2026").put("id", id).put("type", "movie").put("trailer", "abcdefghijk")
        .put("countries", JSONArray(listOf("US")))
        .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")).put(JSONObject().put("k", "lmnopqrstuv").put("n", DailyTrailers.SUB)))
        .also { o ->
            dm?.let { all -> o.put("dm", JSONArray(all.map { JSONObject().put("k", it.first).put("n", it.second) })) }
            if (apple) o.put("apple", JSONObject().put("u", "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=1&id=2").put("w", 1912))
        }

    private fun page(vararg sizes: Int, heard: String = "en", url: String = "https://cdndirector.dailymotion.com/cdn/manifest/video/xaaaaa1.m3u8?sec=1") = JSONObject()
        .put("qualities", JSONObject().put("auto", JSONArray().put(JSONObject().put("type", "application/x-mpegURL").put("url", url))))
        .put("stream_formats", JSONObject().also { o -> sizes.forEach { o.put("$it", "h264") } })
        .put("detected_language", heard)
        .put("subtitles", JSONObject().put("data", JSONObject().put("tr-auto", JSONObject().put("urls", JSONArray(listOf("https://static2.dmcdn.net/static/video/1/2.srt"))))))
        .toString()

    private fun video(id: String, title: String, year: Int = 2026, sizes: List<String> = listOf("hd720", "hd1080"), more: JSONObject.() -> Unit = {}) = JSONObject()
        .put("id", id).put("title", title).put("width", 1920).put("height", 1080).put("duration", 120)
        .put("created_time", java.time.LocalDate.of(year, 6, 1).toEpochDay() * 86_400).put("available_formats", JSONArray(sizes))
        .put("tags", JSONArray(listOf("English"))).put("detected_language", "en").apply(more)

    // ---------- Whose comes first ----------

    @Test fun appleThenDailymotionThenYouTube() {
        val p = Pick.from(json(apple = true))
        assertEquals(listOf("LXA00000744", key, "abcdefghijk", "lmnopqrstuv"), p.trailers.map { it.key })
        assertEquals("LXA00000744", p.homeTrailer)
        AppleTrailers.failed("LXA00000744")
        assertEquals(key, p.homeTrailer)
        assertEquals(key, TrailerActivity.bestTrailer(p))
        DailyTrailers.failed(key)
        assertEquals("abcdefghijk", p.trailer)
        assertFalse(OwnTrailers.mine(p.homeTrailer))
    }

    @Test fun nobodyIsToldWhereItComesFrom() {
        val all = Pick.from(json(apple = true)).trailers.map { it.label }
        assertEquals(listOf("Türkçe dublaj fragman", "Türkçe altyazılı fragman (1)", "Orijinal fragman", "Türkçe altyazılı fragman (2)"), all)
        assertTrue(all.none { "Apple" in it || "Daily" in it || "YouTube" in it })
    }

    @Test fun itIsNotWrittenWithTheFilmAndTheListsNewWordIsTaken() {
        val p = Pick.from(json())
        val kept = p.toJson().toString()
        assertFalse("LXD" in kept || "\"dm\"" in kept)
        // The next day's list has another one: a film kept from before shows it too.
        Pick.from(json(dm = listOf("xbbbbb2" to DailyTrailers.DUB)))
        assertEquals("LXD_xbbbbb2", p.homeTrailer)
        assertEquals("LXD_xbbbbb2", Pick.from(JSONObject(kept)).homeTrailer)
    }

    @Test fun onlyItsOwnKeysAreTaken() {
        assertTrue(DailyTrailers.mine("LXDxabcdefg") && DailyTrailers.mine(DailyTrailers.key("xabcd")))
        assertFalse(DailyTrailers.mine("LXD_abcdefg") || DailyTrailers.mine("abcdefghijk") || DailyTrailers.mine("LXA00000744"))
        assertTrue(Pick.from(json(dm = listOf("xa'+x()" to DailyTrailers.SUB))).trailers.none { DailyTrailers.mine(it.key) })
    }

    // ---------- Its picture ----------

    @Test fun neverUnder1080p() {
        Pick.from(json())
        assertNull(DailyTrailers.read(key, page(380, 480, 720)))
        assertNotNull(DailyTrailers.read(key, page(720, 1080)))
        assertNull(DailyTrailers.read(key, page(1080, url = "http://example.com/a.m3u8")))
    }

    /** 29 Aralık: to an app that called itself a browser the list had 288p alone. */
    @Test fun aListWithoutASharpSizeIsNotPlayed() {
        Pick.from(json())
        assertEquals("LeXia", DailyTrailers.read(key, page(1080))!!.userAgent)
        fun list(vararg s: String) = s.joinToString("\n", "#EXTM3U\n") { "#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=$it\nhttps://a/$it" }
        DailyTrailers.look(list("1280x720", "1920x804"))
        DailyTrailers.look(list("512x384", "1440x1080"))
        DailyTrailers.look("#EXTM3U\n#EXTINF:6.0,\na.ts")
        try {
            DailyTrailers.look(list("512x288", "1280x720"))
            org.junit.Assert.fail("720p is not played")
        } catch (_: androidx.media3.common.ParserException) {
        }
    }

    @Test fun lexiaWritesTurkishOnlyUnderAnOriginalOne() {
        Pick.from(json(dm = listOf("xaaaaa1" to DailyTrailers.SUB, "xaaaaa2" to DailyTrailers.ORIGINAL, "xaaaaa3" to DailyTrailers.DUB)))
        assertTrue(DailyTrailers.read(key, page(1080))!!.texts.isEmpty())
        assertFalse(DailyTrailers.read(key, page(1080))!!.turkishAudio)
        // Whatever language the page says was heard: the translator finds it out.
        for (heard in listOf("en", "fr", "und")) {
            val s = DailyTrailers.read("LXD_xaaaaa2", page(1080, heard = heard))!!
            assertTrue(heard, s.texts.single().let { it.srt && it.heard && it.language.isEmpty() })
            assertNotNull(TrailerWords.pick(TrailerFacts(s, DailyTrailers.ORIGINAL)))
        }
        assertTrue(DailyTrailers.read("LXD_xaaaaa3", page(1080))!!.turkishAudio)
    }

    /** kullanıcı, 29 Aralık: the "ABONE OL" card at the end of Netflix's is not shown. */
    @Test fun itEndsBeforeTheStudiosCard() {
        val o = json()
        o.getJSONArray("dm").getJSONObject(0).put("e", 89.0)
        Pick.from(o)
        val s = DailyTrailers.read(key, page(1080))!!
        assertEquals(89_000L, s.end(103_000L))
        assertEquals("not known of a shorter one", 0L, s.end(80_000L))
        // Without it, whole.
        Pick.from(json())
        assertEquals(0L, DailyTrailers.read(key, page(1080))!!.end(103_000L))
    }

    @Test fun aSubtitleFileIsReadWithoutWhatNobodySaid() {
        val o = JSONObject(TrailerWords.fromSrt("1\r\n00:00:01,500 --> 00:00:03,000\r\nHello there.\r\nFriend.\r\n\r\n2\n00:00:04,000 --> 00:00:05,000\n...\n\n3\n00:01:00,000 --> 00:01:02,000\nİzlediğiniz için teşekkür ederim.\n"))
        val e = o.getJSONArray("events")
        assertEquals(1, e.length())
        assertEquals(1_500L, e.getJSONObject(0).getLong("tStartMs"))
        assertEquals(1_500L, e.getJSONObject(0).getLong("dDurationMs"))
        assertTrue("Hello there." in e.toString())
    }

    // ---------- A film the day's list does not have ----------

    @Test fun oneOutsideTheListIsAskedForOnce() {
        DailyTrailers.clearForTests(asking = true)
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        DailyTrailers.fetch = { asked.add(it); JSONObject().put("list", JSONArray(listOf(video("xaaaaa1", "Saplantı Altyazılı Fragman")))).toString() }
        val p = Pick.from(json(dm = null))
        assertFalse(DailyTrailers.known(p))
        DailyTrailers.lookup(p)
        DailyTrailers.lookup(p)
        assertEquals("by both its names, once", 2, asked.count { "owners=beyazperde" in it })
        assertEquals(key, p.homeTrailer)
        // No answer: asked again only after a while, and nothing is lost.
        DailyTrailers.fetch = { null }
        val q = Pick.from(json(5, dm = null))
        DailyTrailers.lookup(q)
        assertTrue(DailyTrailers.known(q))
        assertFalse(OwnTrailers.mine(q.homeTrailer))
    }

    @Test fun onlyThisVeryFilms() {
        val p = Pick.from(json(dm = null))
        fun of(vararg v: JSONObject) = DailyTrailers.choose(p, v.toList()).map { it.key }
        assertEquals(listOf("LXD_xaaaaa3", "LXD_xaaaaa2"), of(video("xaaaaa2", "Saplantı Altyazılı Fragman (2)"), video("xaaaaa3", "SAPLANTI Dublajlı Fragman")))
        assertTrue(of(video("xaaaaa1", "Saplantı Altyazılı Fragman", 2014)).isEmpty())
        assertTrue(of(video("xaaaaa1", "Saplantı Altyazılı Fragman", sizes = listOf("hd720"))).isEmpty())
        for (n in listOf("Saplantı 2 Altyazılı Fragman", "Saplantılar Altyazılı Fragman", "Büyük Saplantı Altyazılı Fragman", "Saplantı Kamera Arkası"))
            assertTrue(n, of(video("xaaaaa1", n)).isEmpty())
        // YouTube has it with Turkish words: an original one goes before it only when LeXia can write them.
        val its = listOf(video("xaaaaa1", "Obsession Fragman"))
        assertEquals(1, DailyTrailers.choose(p, its) { true }.size)
        assertTrue(DailyTrailers.choose(p, its) { false }.isEmpty())
        assertTrue(DailyTrailers.choose(p, its) { null }.isEmpty())
    }

    /** kullanıcı, 29 Aralık (TV fotoğrafı, MobLand): "çok bekliyor bak". */
    @Test fun aTitleOutsideTheListIsLookedForAllAtOnce() {
        DailyTrailers.clearForTests(asking = true)
        val said = (1..8).joinToString("\n\n") { "$it\n00:00:0$it,000 --> 00:00:0$it,900\nLine number $it here" }
        val asked = java.util.concurrent.atomic.AtomicInteger()
        DailyTrailers.fetch = { a ->
            asked.incrementAndGet()
            Thread.sleep(300)
            when {
                "owners=beyazperde" in a -> JSONObject().put("list", JSONArray(listOf(video("xaaaaa1", "Obsession Fragman"), video("xaaaaa2", "Obsession Fragman (2)")))).toString()
                "owners=" in a -> JSONObject().put("list", JSONArray(listOf(vo("Obsession Teaser VO").put("id", "xaaaaa3")))).toString()
                ".m3u8" in a -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1920x1080\nhttps://a/1"
                ".srt" in a -> said
                else -> page(1080)
            }
        }
        val p = Pick.from(json(11, dm = null))
        val from = System.currentTimeMillis()
        // The film's page asks, and "Fragman" is pressed meanwhile: the same answer is waited for.
        val page = Thread { DailyTrailers.lookup(p) }.also { it.start() }
        Thread.sleep(100)
        DailyTrailers.lookup(p)
        val took = System.currentTimeMillis() - from
        assertTrue("pressed too early, it had nothing", OwnTrailers.of(p) != null)
        assertTrue("one after the other: $took ms for ${asked.get()}", took < 1_800)
        page.join()
        assertTrue("${asked.get()}", asked.get() <= 12)
    }

    /** MobLand: only in the calendar's list, with no page of its own there; the TV asked for it each time. */
    @Test fun aSeriesOfTheCalendarIsKnownWithoutAsking() {
        DailyTrailers.clearForTests(asking = true)
        val asked = java.util.concurrent.atomic.AtomicInteger()
        DailyTrailers.fetch = { asked.incrementAndGet(); null }
        Episodes.load(JSONObject().put("episodes", JSONArray().put(JSONObject().put("id", 247718).put("title", "MobLand").put("next", JSONObject())
            .put("last", JSONObject().put("date", "2026-11-20").put("season", 2).put("episode", 10))
            .put("dm", JSONArray().put(JSONObject().put("k", "xaaaaa1").put("n", DailyTrailers.ORIGINAL))))))
        val p = Pick.from(json(247718, dm = null).put("type", "tv").put("title", "MobLand").put("original_title", "MobLand"))
        assertTrue(DailyTrailers.known(p))
        DailyTrailers.lookup(p)
        assertEquals(0, asked.get())
        assertEquals(key, TrailerActivity.bestTrailer(p))
    }

    @Test fun whileATitleOutsideTheListIsLookedForYouTubesIsMadeReadyAtOnce() {
        DailyTrailers.clearForTests(asking = true)
        val gate = CountDownLatch(1)
        val t0 = android.os.SystemClock.uptimeMillis()
        DailyTrailers.fetch = { gate.await(20, TimeUnit.SECONDS); null }
        val screen = open(Pick.from(json(12, dm = null)))
        val a = screen.get()
        try {
            fun at(ms: Long) = pass(maxOf(1L, t0 + ms - android.os.SystemClock.uptimeMillis()))
            at(1_000)
            val web = a.its("web") as WebView
            assertEquals("made ready, not playing", true, a.its("webHeld"))
            at(3_800)
            assertSame(web, a.its("web"))
            assertEquals("not waited for any longer", false, a.its("webHeld"))
            assertTrue("play('" in shadowOf(web).lastEvaluatedJavascript)
        } finally {
            gate.countDown()
            screen.pause().stop().destroy()
        }
    }

    private fun vo(name: String, year: Int = 2026) = video("xaaaaa1", name, year) { put("owner.username", "allocine") }

    @Test fun theFrenchSisterPageGivesTheOriginalSound() {
        val p = Pick.from(json(dm = null))
        fun of(v: JSONObject, called: String = "") = DailyTrailers.choose(p, listOf(v), called).map { it.label }
        for (n in listOf("Obsession Bande-annonce VO", "Obsession Bande-annonce (2) VO", "Obsession Teaser VO"))
            assertEquals(n, listOf(DailyTrailers.ORIGINAL), of(vo(n)))
        for (n in listOf("Obsession Bande-annonce VF", "Obsession Bande-annonce VO STFR", "Obsession 2 Bande-annonce VO", "Obsession EXTRAIT VO"))
            assertTrue(n, of(vo(n)).isEmpty())
        assertTrue(of(vo("Obsession Bande-annonce VO", 2016)).isEmpty())
        assertTrue(of(vo("Hantise Bande-annonce VO")).isEmpty())
        assertEquals(1, of(vo("Hantise Bande-annonce VO"), "Hantise").size)
    }

    /** kullanıcı, 29 Aralık: "bulunmayan fragman kalmasın": a film YouTube has nothing of. */
    @Test fun aFilmWithoutAnyTrailerGetsItsOwn() {
        DailyTrailers.clearForTests(asking = true)
        val said = (1..8).joinToString("\n\n") { "$it\n00:00:0$it,000 --> 00:00:0$it,900\nLine number $it here" }
        DailyTrailers.fetch = { a ->
            when {
                "owners=allocine" in a -> JSONObject().put("list", JSONArray(listOf(vo("Obsession Bande-annonce VO")))).toString()
                "owners=" in a -> JSONObject().put("list", JSONArray()).toString()
                ".m3u8" in a -> "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1,RESOLUTION=1920x1080\nhttps://a/1"
                ".srt" in a -> said
                else -> page(1080)
            }
        }
        fun bare(id: Int) = Pick.from(json(id, dm = null).apply { remove("trailer"); remove("trailers") })
        val p = bare(9)
        assertFalse(p.hasTrailer)
        DailyTrailers.lookup(p)
        assertTrue(p.hasTrailer)
        assertEquals(key, TrailerActivity.bestTrailer(p))
        // A page whose picture Dailymotion gives to no app is not promised.
        val open = DailyTrailers.fetch
        DailyTrailers.fetch = { a -> if (".m3u8" in a) null else open(a) }
        val q = bare(10)
        DailyTrailers.lookup(q)
        assertFalse(q.hasTrailer)
        assertTrue(DailyTrailers.known(q))
    }

    // ---------- The trailer page ----------

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle() = repeat(20) { Thread.sleep(10); pass(20) }
    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!ok()) { assertTrue(what, System.currentTimeMillis() < end); Thread.sleep(20); pass(20) }
    }

    private fun open(p: Pick): org.robolectric.android.controller.ActivityController<TrailerActivity> {
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        return Robolectric.buildActivity(TrailerActivity::class.java, android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
    }

    private fun TrailerActivity.its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this)

    @Test fun thePlayerMadeReadyOnTheFilmsPageIsTheOneThatPlays() {
        DailyTrailers.fetch = { page(1080) }
        val p = Pick.from(json())
        val from = Robolectric.buildActivity(Activity::class.java).setup().get()
        ReadyTrailer.ready(from, p)
        until("made ready") { ReadyTrailer.heldKey() == key }
        val held = ReadyTrailer::class.java.getDeclaredField("held").apply { isAccessible = true }.get(ReadyTrailer) as ReadyTrailer.Held
        assertFalse("it waits, silent", held.exo.playWhenReady)
        // Asked for again by the same page: not made twice.
        ReadyTrailer.ready(from, p, web = true)
        settle()
        assertSame(held, ReadyTrailer::class.java.getDeclaredField("held").apply { isAccessible = true }.get(ReadyTrailer))
        val screen = open(p)
        assertSame(held.exo, screen.get().its("exo"))
        assertTrue(held.exo.playWhenReady)
        assertEquals("", ReadyTrailer.heldKey())
        screen.pause().stop().destroy()
    }

    @Test fun leavingTheFilmsPageLetsItGo() {
        DailyTrailers.fetch = { page(1080) }
        val from = Robolectric.buildActivity(Activity::class.java).setup().get()
        ReadyTrailer.ready(from, Pick.from(json()))
        until("made ready") { ReadyTrailer.heldKey() == key }
        ReadyTrailer.leaving()
        pass(3_100)
        assertEquals("", ReadyTrailer.heldKey())
    }

    /** Kendi oynatıcımız gecikirse öteki o sırada hazır bekler. */
    @Test fun whileLeXiasPlayerIsLateYouTubesStandsReadyAndThenTakesOver() {
        val gate = CountDownLatch(1)
        val t0 = android.os.SystemClock.uptimeMillis()
        DailyTrailers.fetch = { gate.await(20, TimeUnit.SECONDS); null }
        val screen = open(Pick.from(json()))
        val a = screen.get()
        try {
            assertEquals(key, a.its("id"))
            // Opening the page has moved the test's clock already.
            fun at(ms: Long) = pass(maxOf(1L, t0 + ms - android.os.SystemClock.uptimeMillis()))
            at(2_300)
            assertNull(a.its("web"))
            at(2_700)
            val web = a.its("web") as WebView
            assertEquals("made ready, not playing", true, a.its("webHeld"))
            assertTrue("held=true" in shadowOf(web).lastLoadDataWithBaseURL.data)
            at(5_300)
            assertFalse(OwnTrailers.mine(a.its("id") as String))
            assertEquals(false, a.its("webHeld"))
            assertSame("the very same page", web, a.its("web"))
            assertTrue("play('${a.its("id")}'" in shadowOf(web).lastEvaluatedJavascript)
        } finally {
            gate.countDown()
            screen.pause().stop().destroy()
        }
    }

    /** The page moves on with the film's picture while the trailer waits for the rest of itself. */
    @Test fun aTrailerThatSticksShowsTheFilmsPictureAndThePauseKeyIsHeard() {
        DailyTrailers.fetch = { page(1080) }
        val screen = open(Pick.from(json()))
        val a = screen.get()
        until("LeXia's player") { a.its("nativeMode") == true }
        val listener = a.its("nativeListener") as Player.Listener
        listener.onIsPlayingChanged(true)
        pass(2_000)
        assertEquals(false, a.its("waiting"))
        listener.onPlaybackStateChanged(Player.STATE_BUFFERING)
        pass(1_600)
        assertEquals(true, a.its("waiting"))
        listener.onPlaybackStateChanged(Player.STATE_READY)
        listener.onIsPlayingChanged(true)
        pass(500)
        assertEquals(false, a.its("waiting"))
        screen.pause().stop().destroy()
    }

    @Test fun anEpisodesOwnCopyGivesWayOnlyToTheSameEpisodesOnYouTube() {
        DailyTrailers.fetch = { null }
        val p = Pick.from(json(dm = emptyList()))
        val from = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true).get()
        val t = EpisodeTrailers.Found("OWN3aaaaaaa", 3, 1, System.currentTimeMillis(), sharp = "LXD_xc9del6")
        TrailerActivity.openEpisode(from, p, t)
        until("the trailer page opens") { shadowOf(from).peekNextStartedActivity() != null }
        val intent = shadowOf(from).nextStartedActivity
        assertEquals("LXD_xc9del6", intent.getStringExtra("id"))
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        until("the same episode's on YouTube") { screen.get().its("id") == "OWN3aaaaaaa" }
        settle()
        assertEquals("OWN3aaaaaaa", screen.get().its("id"))
        screen.pause().stop().destroy()
    }
}
