package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.net.Uri
import android.os.Looper
import android.widget.FrameLayout
import androidx.media3.exoplayer.hls.playlist.HlsMultivariantPlaylist
import androidx.media3.exoplayer.hls.playlist.HlsPlaylistParser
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
import java.time.Duration

/** 28 Aralık: a film's Turkish trailer from Apple TV, sharper than YouTube's; YouTube's stay behind it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class AppleTrailersTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val address = "https://play-edge.itunes.apple.com/WebObjects/MZPlayLocal.woa/hls/playlist.m3u8?cc=TR&a=651376673&id=48139251&l=en-GB&aec=HD"

    /** As on the TV: YouTube gives no direct streams. */
    @Before fun ready() {
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        AppleTrailers.clearForTests()
        DailyTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
    }

    @After fun restore() {
        blocked.setLong(YouTubeStreams, 0L)
        AppleTrailers.clearForTests()
        silent.close()
    }

    private fun json(id: Int = 744, u: String? = address, country: String = "US") = JSONObject()
        .put("title", "Top Gun").put("id", id).put("type", "movie").put("trailer", "abcdefghijk").put("countries", JSONArray(listOf(country)))
        .put("trailers", JSONArray().put(JSONObject().put("k", "abcdefghijk").put("n", "Orijinal fragman")).put(JSONObject().put("k", "lmnopqrstuv").put("n", "Türkçe dublaj fragman")))
        .also { o -> u?.let { o.put("apple", JSONObject().put("u", it).put("w", 1912)) } }

    @Test fun itIsTheFilmsFirstTrailerAndYouTubesStayBehind() {
        val p = Pick.from(json())
        assertEquals(listOf("LXA00000744", "abcdefghijk", "lmnopqrstuv"), p.trailers.map { it.key })
        assertEquals("abcdefghijk", p.trailer)
        assertEquals("LXA00000744", p.homeTrailer)
        assertEquals("LXA00000744", TrailerActivity.bestTrailer(p))
        // Not even a dubbed one of the add-on goes before it.
        assertEquals("LXA00000744", StreailerTrailers.choose(p, StreailerTrailers.Found("wxyzwxyzwxy", StreailerTrailers.Origin.TMDB_TURKISH, "Türkçe Dublajlı Fragman", 0L)))
    }

    @Test fun aTurkishFilmsIsNotCalledDubbed() {
        val p = Pick.from(json(country = "TR"))
        assertEquals("Fragman", p.trailers[0].label)
        assertEquals("LXA00000744", p.homeTrailer)
    }

    private fun sub(language: String) = JSONObject().put("u", address).put("w", 3840).put("s", 1).put("l", language)

    /** 29 Aralık ("orijinal dil olanlar için kendi altyazı sistemimi"): written down beforehand, LeXia's Turkish lines over it. */
    @Test fun oneInItsOwnLanguageBringsItsWords() {
        for ((language, heard) in listOf("tr" to false, "en" to true)) {
            AppleTrailers.clearForTests()
            val p = Pick.from(json(u = null).put("type", "tv").put("apple_sub", sub(language)))
            assertEquals("LXA90000744", p.trailers[0].key)
            assertEquals("Türkçe altyazılı fragman", p.trailers[0].label)
            val s = OwnTrailers.source(p.trailers[0].key)!!
            assertFalse(s.turkishAudio)
            val facts = TrailerFacts(s, p.trailers[0].label)
            assertFalse(facts.spoken || facts.subtitled || facts.wordless || facts.foreignWords)
            val text = TrailerWords.pick(facts)!!
            assertTrue(text.own && text.srt && text.heard == heard && text.address.endsWith("#651376673"))
            // A film with the same number is another title.
            assertEquals("LXA00000744", Pick.from(json()).trailers[0].key)
            val kept = p.toJson().toString()
            AppleTrailers.clearForTests()
            assertEquals("LXA90000744", Pick.from(JSONObject(kept)).trailers[0].key)
        }
    }

    @Test fun itsWordsAreReadFromTheFileOnceADay() {
        val folder = java.nio.file.Files.createTempDirectory("lexia").toFile()
        val before = Net.diskCache
        Net.diskCache = java.io.File(folder, "img")
        val asked = ArrayList<Boolean>()
        val srt = "00:00:01,000 --> 00:00:02,000\nMerhaba dostum."
        OwnWords.fetch = { _, whole -> asked += whole; Net.Fresh(JSONObject().put("7", JSONObject().put("l", "tr").put("s", srt)).toString(), "x", null) }
        try {
            assertEquals(srt, OwnWords.of(OwnWords.ADDRESS + "7"))
            assertEquals(srt, OwnWords.of(OwnWords.ADDRESS + "7"))
            assertEquals(listOf(false), asked)
            // One that is not in the kept file: it came since.
            assertNull(OwnWords.of(OwnWords.ADDRESS + "8"))
            assertEquals(listOf(false, true), asked)
            OwnWords.fetch = { _, _ -> null }
            assertEquals(srt, OwnWords.of(OwnWords.ADDRESS + "7"))
            val facts = TrailerFacts("", "", listOf(TrailerText("tr", false, OwnWords.ADDRESS + "7")), "Türkçe altyazılı fragman")
            assertEquals(listOf("Merhaba dostum."), TrailerWords.load("LXA00000744", facts, "")!!.lines.map { it.text })
        } finally {
            OwnWords.fetch = { kept, whole -> Net.fresh("/trailer_words.json", kept, whole) }
            Net.diskCache = before
            folder.deleteRecursively()
        }
    }

    @Test fun whatSpeaksTurkishGoesFirst() {
        fun of(language: String, name: String): List<String> {
            AppleTrailers.clearForTests()
            DailyTrailers.clearForTests()
            return Pick.from(json(u = null).put("apple_sub", sub(language)).put("dm", JSONArray().put(JSONObject().put("k", "xaaaaa1").put("n", name))))
                .trailers.map { it.key.take(3) }.take(2)
        }
        assertEquals(listOf("LXD", "LXA"), of("tr", DailyTrailers.DUB))
        assertEquals(listOf("LXA", "LXD"), of("tr", DailyTrailers.SUB))
        // Somebody's Turkish before LeXia's own.
        assertEquals(listOf("LXD", "LXA"), of("en", DailyTrailers.SUB))
    }

    /** 29 Aralık: there was nothing to read in it, while the film's YouTube trailer had words LeXia puts into Turkish. */
    @Test fun oneInItsOwnLanguageWithNothingToReadIsNotTaken() {
        val p = Pick.from(json(u = null).put("apple_sub", sub("")))
        assertEquals(listOf("abcdefghijk", "lmnopqrstuv"), p.trailers.map { it.key })
    }

    @Test fun withoutTurkishSoundTheOneItWasMadeInIsKept() {
        fun sound(l: String, first: String) = "#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID=\"a\",LANGUAGE=\"$l\",NAME=\"$l\",DEFAULT=$first,URI=\"https://vod-fa-aoc.tv.apple.com/$l.m3u8\""
        val list = listOf("#EXTM3U", sound("en", "NO"), sound("de", "YES"), "#EXT-X-STREAM-INF:BANDWIDTH=9,RESOLUTION=1920x1080,CODECS=\"avc1.640028,mp4a.40.2\",AUDIO=\"a\"",
            "https://vod-fa-aoc.tv.apple.com/v.m3u8").joinToString("\n")
        val left = AppleTrailers.trim(list, 1080, false, false) { _, _, _ -> true }
        assertTrue("LANGUAGE=\"de\"" in left && "LANGUAGE=\"en\"" !in left)
    }

    @Test fun onlyApplesOwnAddressIsTaken() {
        for (u in listOf(null, "", "http://play-edge.itunes.apple.com/x", "https://example.com/hls/playlist.m3u8?a=1", "$address\"onload=1"))
            assertEquals("abcdefghijk", Pick.from(json(u = u)).trailers[0].key)
    }

    @Test fun keptWithTheFilmWithoutLeXiasOwnKey() {
        val kept = Pick.from(json()).toJson()
        assertEquals(address, kept.getJSONObject("apple").getString("u"))
        assertFalse("LXA" in kept.getJSONArray("trailers").toString())
        AppleTrailers.clearForTests()
        assertEquals("LXA00000744", Pick.from(JSONObject(kept.toString())).homeTrailer)
    }

    @Test fun itsSourceIsThereWhileYouTubeRefuses() {
        val p = Pick.from(json())
        val s = YouTubeStreams.find(p.homeTrailer, 1440, { true })!!
        assertEquals(address, s.video)
        assertTrue(s.hls && s.turkishAudio)
        assertTrue(TrailerFacts(s, p.trailers[0].label).spoken)
        assertNull(YouTubeStreams.find("abcdefghijk", 1440, { true }))
    }

    @Test fun oneThatDoesNotOpenGivesWayAndTwoShutThemAll() {
        val a = Pick.from(json(1))
        val b = Pick.from(json(2))
        val c = Pick.from(json(3))
        AppleTrailers.failed(a.homeTrailer)
        assertEquals("lmnopqrstuv", a.homeTrailer)
        assertEquals("lmnopqrstuv", TrailerActivity.bestTrailer(a))
        assertEquals("lmnopqrstuv", TrailerActivity.turkishTrailer(a))
        assertEquals("LXA00000002", b.homeTrailer)
        // One that played in between: it is not Apple that is away.
        AppleTrailers.played(b.homeTrailer)
        AppleTrailers.failed(b.homeTrailer)
        assertEquals("LXA00000003", c.homeTrailer)
        AppleTrailers.failed(Pick.from(json(4)).homeTrailer)
        assertEquals("lmnopqrstuv", c.homeTrailer)
    }

    /** Takes every call and never answers. */
    private val silent = java.net.ServerSocket(0)

    /**
     * The film, its trailer at [silent] instead of Apple's own server: on a fast line Apple answered before the test
     * was done and the trailer really began, and one that broke off half way is rightly gone on with, not left
     * (29 Aralık: the PR check went red by chance).
     */
    private fun unanswered(): Pick {
        val p = Pick.from(json())
        @Suppress("UNCHECKED_CAST")
        val known = AppleTrailers::class.java.getDeclaredField("known").apply { isAccessible = true }.get(AppleTrailers) as MutableMap<String, AppleTrailers.Told>
        known["LXA00000744"] = AppleTrailers.Told("http://127.0.0.1:${silent.localPort}/playlist.m3u8", 1912)
        return p
    }

    private fun settle() = repeat(20) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }

    @Test fun behindThePagesItPlaysInLeXiasPlayerAndYouTubesTakesOverWhenItFails() {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val t = HeroTrailer(activity, stage)
        fun <T> HeroTrailer.its(name: String): T = HeroTrailer::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
        val p = unanswered()
        t.start(p.homeTrailer, p)
        settle()
        assertEquals("LXA00000744", t.its<String>("current"))
        assertNotNull(t.its<Any?>("player"))
        assertFalse(t.its<Boolean>("onWeb"))
        // Gone from memory between two pages (or refused): YouTube's page is never asked for LeXia's own key.
        t.stop()
        AppleTrailers.failed("LXA00000744")
        t.start("LXA00000744", p)
        settle()
        assertEquals("lmnopqrstuv", t.its<String>("current"))
        t.release()
    }

    @Test fun theTrailerPageOpensWithItAndGoesOnWithYouTubes() {
        val p = unanswered()
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = androidx.test.core.app.ApplicationProvider.getApplicationContext<Application>()
        val intent = android.content.Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        val page = screen.get()
        fun its(name: String): Any? = TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(page)
        settle()
        assertEquals("LXA00000744", its("id"))
        assertEquals("in LeXia's player though YouTube refuses", true, its("nativeMode"))
        assertEquals("nothing came yet", false, its("nativeStarted"))
        // It would not open: the film's dubbed YouTube trailer, in YouTube's player as ever; this one is not asked again.
        TrailerActivity::class.java.getDeclaredMethod("giveUpOnNative").apply { isAccessible = true }.invoke(page)
        settle()
        assertEquals("lmnopqrstuv", its("id"))
        assertEquals(false, its("nativeMode"))
        assertFalse(AppleTrailers.open("LXA00000744"))
        screen.pause().stop().destroy()
    }

    // ---------- The list the player is given ----------

    private fun media(group: String, lang: String, more: String = "") =
        "#EXT-X-MEDIA:TYPE=AUDIO,NAME=\"$lang$more\",GROUP-ID=\"$group\",LANGUAGE=\"$lang\",CHANNELS=\"2\"$more,URI=\"https://vod-ap-amt.tv.apple.com/$group-$lang.m3u8\""

    private fun size(w: Int, h: Int, codecs: String, weight: Int, group: String, range: String = "SDR", carrier: String = "ap") =
        "#EXT-X-STREAM-INF:BANDWIDTH=${weight}00000,AVERAGE-BANDWIDTH=1,CODECS=\"$codecs\",RESOLUTION=${w}x$h,VIDEO-RANGE=$range,AUDIO=\"$group\"\nhttps://vod-$carrier-amt.tv.apple.com/$w-$weight-$range-$group.m3u8"

    private val list = listOf(
        "#EXTM3U", "#EXT-X-VERSION:6", "#EXT-X-INDEPENDENT-SEGMENTS",
        media("aac", "en"), media("aac", "tr"), media("aac", "tr", ",CHARACTERISTICS=\"public.accessibility.describes-video\""), media("ac3", "en"), media("ac3", "tr"),
        "#EXT-X-MEDIA:TYPE=SUBTITLES,GROUP-ID=\"subs\",LANGUAGE=\"tr\",NAME=\"Türkçe\",URI=\"https://vod-ap-amt.tv.apple.com/s.m3u8\"",
        size(3840, 1600, "hvc1.2.4.H150,mp4a.40.2", 280, "aac"), size(3840, 1600, "ac-3,hvc1.2.4.H150", 285, "ac3"),
        size(3840, 1600, "hvc1.2.4.H150,mp4a.40.2", 300, "aac", "PQ"), size(3840, 1600, "dvh1.05.06,mp4a.40.2", 301, "aac", "PQ"),
        size(2560, 1066, "hvc1.2.4.H150,mp4a.40.2", 180, "aac"),
        size(1912, 796, "avc1.640028,mp4a.40.2", 135, "aac"), size(1912, 796, "avc1.640028,mp4a.40.2", 72, "aac"), size(1912, 796, "ac-3,avc1.640028", 138, "ac3"),
        size(1912, 796, "avc1.640028,mp4a.40.2", 135, "aac", carrier = "ak"), size(1004, 418, "avc1.64001f,mp4a.40.2", 20, "aac"),
        "#EXT-X-I-FRAME-STREAM-INF:BANDWIDTH=1,RESOLUTION=1912x796,URI=\"https://vod-ap-amt.tv.apple.com/i.m3u8\""
    ).joinToString("\n")

    private fun read(height: Int, hdr: Boolean = false, quiet: Boolean = false, fits: (String, Int, Int) -> Boolean = { _, _, _ -> true }) =
        HlsPlaylistParser().parse(Uri.parse(address), AppleTrailers.trim(list, height, hdr, quiet, fits).byteInputStream()) as HlsMultivariantPlaylist

    private fun HlsMultivariantPlaylist.sizes() = variants.map { it.url.lastPathSegment!!.removeSuffix(".m3u8") }
    private fun HlsMultivariantPlaylist.sounds() = audios.map { it.url!!.lastPathSegment!!.removeSuffix(".m3u8") }

    @Test fun theSharpestWantedInAllItsWeightsFromOneCarrierInTurkish() {
        val l = read(1080)
        assertEquals(listOf("1912-135-SDR-aac", "1912-72-SDR-aac", "1912-138-SDR-ac3"), l.sizes())
        assertEquals(listOf("aac-tr", "ac3-tr"), l.sounds())
        assertTrue(l.subtitles.isEmpty())
        assertEquals(listOf("2560-180-SDR-aac"), read(1440).sizes())
        assertEquals(listOf("3840-280-SDR-aac", "3840-285-SDR-ac3"), read(2160).sizes())
    }

    @Test fun hdrOnlyWhereItIsWanted() = assertEquals(listOf("3840-300-PQ-aac"), read(2160, hdr = true).sizes())

    @Test fun aSizeTheTvDoesNotPlayIsPassedOver() =
        assertEquals("1912-135-SDR-aac", read(2160, fits = { codec, _, _ -> codec == "avc1" }).sizes()[0])

    @Test fun behindThePagesOnlyASoundWhoseVolumeLeXiaHolds() {
        val l = read(1080, quiet = true)
        assertEquals(listOf("1912-135-SDR-aac", "1912-72-SDR-aac"), l.sizes())
        assertEquals(listOf("aac-tr"), l.sounds())
    }

    @Test fun anotherListIsLeftAsItIs() {
        val media = "#EXTM3U\n#EXTINF:6.0,\na.ts"
        assertEquals(media, AppleTrailers.trim(media, 1080, false, false) { _, _, _ -> true })
    }
}
