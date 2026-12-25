package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The trailer add-on (Streailer) first, the film list's trailers when it has nothing that plays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class StreailerTrailersTest {
    private var asked = 0
    private var answer: String? = null
    private var clock = 1_000_000L

    private fun film(vararg trailers: Video, imdb: String = "tt1375666", main: String = trailers.firstOrNull()?.key ?: "") = Pick(
        title = "Başlangıç", meta = "", overview = "", backdrop = "", reason = "", trailer = main, logo = "",
        imdb = 8.8, year = "2010", genres = emptyList(), runtime = 148, id = 27205,
        trailers = trailers.toList(), imdbId = imdb
    )

    private fun stream(name: String, title: String, key: String) =
        """{"streams":[{"name":"$name","title":"$title","behaviorHints":{"notWebReady":true,"bingeGroup":"trailer"},"ytId":"$key"}]}"""

    @Before fun setUp() {
        StreailerTrailers.init(ApplicationProvider.getApplicationContext())
        StreailerTrailers.clearForTests()
        StreailerTrailers.now = { clock }
        StreailerTrailers.fetch = { asked++; answer }
        StreailerTrailers.complete = { null }
    }

    @After fun tearDown() {
        StreailerTrailers.clearForTests()
        // This test's answer is not left for the ones after it (TrailerLinesTest played its trailer, 25 Aralık).
        StreailerTrailers.fetch = { null }
        StreailerTrailers.now = System::currentTimeMillis
        StreailerTrailers.complete = { TmdbDiscover.complete(it) }
    }

    // 1. A Turkish trailer is found and opens first.
    @Test fun turkishDubFromTheAddonComesFirst() {
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Dublajlı Fragman", "AAAAAAAAAA1")
        val p = film(Video("BBBBBBBBBB2", "Türkçe altyazılı fragman"))
        val found = StreailerTrailers.lookup(p)
        assertNotNull(found)
        assertEquals("dub", found!!.language)
        assertEquals(StreailerTrailers.Origin.YOUTUBE_SEARCH, found.origin)
        assertEquals("AAAAAAAAAA1", StreailerTrailers.choose(p, found))
        assertEquals("AAAAAAAAAA1", TrailerActivity.bestTrailer(p))
        assertTrue(StreailerTrailers.address(p)!!.endsWith("/stream/movie/tt1375666.json"))
    }

    // Official trailers only (TV, 17 Aralık): a search answer plays only from a distributor's channel.
    @Test fun officialChannelsAreKnown() {
        assertTrue(StreailerTrailers.officialChannel("UIP Türkiye"))
        assertTrue(StreailerTrailers.officialChannel("Warner Bros. Türkiye"))
        assertTrue(StreailerTrailers.officialChannel("Netflix Türkiye"))
        assertTrue(StreailerTrailers.officialChannel("TME Films"))
        assertFalse(StreailerTrailers.officialChannel("Fragman Dünyası"))
        assertFalse(StreailerTrailers.officialChannel("Türkçe Dublaj Fragmanlar"))
        assertFalse(StreailerTrailers.officialChannel(""))
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Dublajlı Fragman", "AAAAAAAAAA1")
        StreailerTrailers.lookup(film(Video("CCCCCCCCCC3", "Orijinal fragman")))
        assertTrue(StreailerTrailers.fromSearch("AAAAAAAAAA1"))
        assertFalse(StreailerTrailers.fromSearch("CCCCCCCCCC3"))
    }

    // TV, 22 Aralık ("Ray Gunn"): its trailer on Netflix's main channel was turned down as a fan's.
    @Test fun studiosMainChannelsAreOfficialToo() {
        for (name in listOf("Netflix", "Netflix K-Content", "Apple TV", "Prime Video", "Disney Plus", "Warner Bros.",
            "Sony Pictures Entertainment", "Universal Pictures", "MUBI", "MUBI Türkiye", "BBC Trailers", "HBO Max", "A24",
            // Turkish distributors, platforms and channels as YouTube writes them, and the two the user asked for.
            "WarnerBrosTurkey", "Sony Filmleri Türkiye", "Özen Film", "CGV MARS DAĞITIM", "Beşiktaş Kültür Merkezi (BKM)",
            "tabii resmi", "EXXEN", "GAİN", "TODTR", "TRT 1", "atv", "KanalD", "Show TV", "STAR TV", "NOW", "TV8",
            "Box Office Türkiye", "Biletinial Fragman", "CJ ENM Turkiye", "Fabula Films", "CalinosFilms", "TAFF Pictures",
            "Avşar Film", "Poll Production", "NuLook Production", "Sugarworkz", "Böcek Films", "Ay Yapım", "Medyapım",
            "OGM Pictures", "MF Yapım", "Süreç Film", "TİMSBİ Productions", "TRT Sinema", "TRT 2", "TRT Belgesel", "TRT Çocuk",
            "Kanal 7", "FX Türkiye", "SinemaTV", "puhutv", "Digiturk", "tivibu", "United International Pictures",
            "Avşar Sinemaları", "Biletinial", "TMC FİLM", "Bozdağ Film", "Kanal D Arşiv", "TRT Nostalji", "Kanal 7 Dizileri",
            "Cartoon Network Türkiye", "TLC Turkiye", "Minika", "D-Smart", "LionsgateTV", "GKIDS Films",
            "Samuel Goldwyn Films", "Paramount Movies", "CBS", "ABC", "BritBox"))
            assertTrue(name, StreailerTrailers.officialChannel(name))
        // Only the channel's whole name: anyone can put a studio's name in theirs.
        for (name in listOf("Netflix Fragmanları", "Netflix Fan", "Apple TV Trailers TR", "Rotten Tomatoes Trailers",
            "KinoCheck.com", "Eski Fragman Evreni", "Dizi Treni", "İzle ya da Geç?", "Mars Film", "Netflix Brasil"))
            assertFalse(name, StreailerTrailers.officialChannel(name))
    }

    @Test fun theFilmsOwnListedTrailerIsNeverAFansUpload() {
        answer = stream("🎬▶️ Trailer", "Ray Gunn | Official Trailer", "AAAAAAAAAA1")
        val p = film(Video("CCCCCCCCCC3", "Orijinal fragman (1)"), Video("AAAAAAAAAA1", "Orijinal fragman (2)"))
        // Found by the search in the background, after the page chose the film's own trailer.
        StreailerTrailers.lookup(p)
        assertFalse(StreailerTrailers.unofficial("AAAAAAAAAA1", "Bilinmeyen Kanal"))
        assertFalse(StreailerTrailers.unofficial("CCCCCCCCCC3", "Bilinmeyen Kanal"))
    }

    @Test fun aSearchAnswerFromAnyoneIsStillAFansUpload() {
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Dublajlı Fragman", "AAAAAAAAAA1")
        StreailerTrailers.lookup(film(main = ""))
        assertTrue(StreailerTrailers.unofficial("AAAAAAAAAA1", "Dizi Treni"))
        assertTrue(StreailerTrailers.unofficial("AAAAAAAAAA1", ""))
        assertFalse(StreailerTrailers.unofficial("AAAAAAAAAA1", "Netflix"))
    }

    // A Turkish series' trailers are on its own page ("Uzak Şehir"), which bears its name.
    @Test fun aTurkishTitlesOwnPageIsOfficial() {
        fun title(name: String, country: String) = Pick(
            title = name, meta = "", overview = "", backdrop = "/$name.jpg", reason = "", trailer = "", logo = "",
            imdb = 0.0, year = "2026", genres = emptyList(), runtime = 0, id = 77, kind = "tv",
            imdbId = "tt7777777", countries = listOf(country)
        )
        answer = stream("🎬▶️ Trailer", "Uzak Şehir 79. Bölüm Fragmanı", "AAAAAAAAAA1")
        StreailerTrailers.lookup(title("Uzak Şehir", "TR"))
        assertFalse(StreailerTrailers.unofficial("AAAAAAAAAA1", "Uzak Şehir"))
        assertTrue(StreailerTrailers.unofficial("AAAAAAAAAA1", "Uzak Şehir Fan"))
        assertTrue(StreailerTrailers.unofficial("AAAAAAAAAA1", ""))
        // Not for foreign ones: there a page of the same name was a fan's ("Living The Dream").
        StreailerTrailers.clearForTests()
        StreailerTrailers.lookup(title("Living the Dream", "GB"))
        assertTrue(StreailerTrailers.unofficial("AAAAAAAAAA1", "Living The Dream"))
    }

    // Behind the pages (home, screensaver): the film's list from TMDB has the same video after all.
    @Test fun aTurnedDownTrailerThatTmdbListsPlays() {
        answer = stream("🎬▶️ Trailer", "Başlangıç | Trailer", "AAAAAAAAAA1")
        val bare = film(main = "")
        assertEquals("AAAAAAAAAA1", StreailerTrailers.choose(bare, StreailerTrailers.lookup(bare)))
        StreailerTrailers.complete = { film(Video("AAAAAAAAAA1", "Orijinal fragman")) }
        assertEquals("AAAAAAAAAA1", StreailerTrailers.officialInstead("AAAAAAAAAA1"))
        assertFalse(StreailerTrailers.unofficial("AAAAAAAAAA1", "Bilinmeyen Kanal"))
    }

    @Test fun aTurnedDownTrailerGivesWayToTmdbs() {
        answer = stream("🎬▶️ Trailer", "Başlangıç | Trailer", "AAAAAAAAAA1")
        val bare = film(main = "")
        StreailerTrailers.choose(bare, StreailerTrailers.lookup(bare))
        StreailerTrailers.complete = { film(Video("DDDDDDDDDD4", "Orijinal fragman")) }
        assertEquals("DDDDDDDDDD4", StreailerTrailers.officialInstead("AAAAAAAAAA1"))
        // Nothing there either: no trailer, never the fan's.
        StreailerTrailers.clearForTests()
        StreailerTrailers.choose(bare, StreailerTrailers.lookup(bare))
        StreailerTrailers.complete = { null }
        assertNull(StreailerTrailers.officialInstead("AAAAAAAAAA1"))
    }

    @Test fun theFilmListsDubBeatsTheAddonsSubtitledOne() {
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Altyazılı Fragman", "AAAAAAAAAA1")
        val p = film(Video("CCCCCCCCCC3", "Orijinal fragman"), Video("DDDDDDDDDD4", "Türkçe dublaj fragman"))
        val found = StreailerTrailers.lookup(p)
        assertEquals("sub", found!!.language)
        assertEquals("DDDDDDDDDD4", StreailerTrailers.choose(p, found))
    }

    @Test fun addonsTurkishBeatsTheListsOriginal() {
        answer = stream("🎬 Trailer", "Başlangıç", "AAAAAAAAAA1")
        val p = film(Video("CCCCCCCCCC3", "Orijinal fragman"))
        assertEquals("AAAAAAAAAA1", StreailerTrailers.choose(p, StreailerTrailers.lookup(p)))
    }

    @Test fun englishFromTheAddonOnlyWhenTheFilmHasNone() {
        answer = stream("🎬🇬🇧 Trailer", "Inception", "EEEEEEEEEE5")
        val withOwn = film(Video("CCCCCCCCCC3", "Fragman"))
        val found = StreailerTrailers.lookup(withOwn)
        assertEquals("orig", found!!.language)
        assertEquals("CCCCCCCCCC3", StreailerTrailers.choose(withOwn, found))
        assertEquals("EEEEEEEEEE5", StreailerTrailers.choose(film(main = ""), found))
    }

    // 2. No result: the film's own trailer.
    @Test fun emptyAnswerKeepsTheFilmsTrailer() {
        answer = """{"streams":[]}"""
        val p = film(Video("CCCCCCCCCC3", "Fragman"))
        assertNull(StreailerTrailers.lookup(p))
        assertEquals("CCCCCCCCCC3", TrailerActivity.bestTrailer(p))
        // Not asked again for a while.
        StreailerTrailers.lookup(p)
        assertEquals(1, asked)
    }

    // 3. Timeout / offline: null at once, the film's own trailer, not asked again straight away.
    @Test fun noAnswerFallsBackAndIsNotRetriedAtOnce() {
        answer = null
        val p = film(Video("CCCCCCCCCC3", "Fragman"))
        assertNull(StreailerTrailers.lookup(p))
        assertTrue(StreailerTrailers.known(p))
        StreailerTrailers.lookup(p)
        assertEquals(1, asked)
        clock += 11 * 60 * 1000L
        assertFalse(StreailerTrailers.known(p))
    }

    @Test fun aThrowingFetchIsAFailureNotACrash() {
        StreailerTrailers.fetch = { throw java.io.IOException("timeout") }
        assertNull(StreailerTrailers.lookup(film(Video("CCCCCCCCCC3", "Fragman"))))
    }

    // 4. Invalid answers are never used.
    @Test fun invalidAnswersAreIgnored() {
        assertNull(StreailerTrailers.parse("not json", 0))
        assertNull(StreailerTrailers.parse("""{"streams":"x"}""", 0))
        assertNull(StreailerTrailers.parse(stream("🎬 Trailer", "x", "bad id with spaces"), 0))
        assertNull(StreailerTrailers.parse(stream("🎬 Trailer", "x", "javascript:1"), 0))
        assertNull(StreailerTrailers.parse("""{"streams":[{"name":"🎬 Trailer","url":"http://evil/x.mp4"}]}""", 0))
        // A YouTube search hit that does not say it is a trailer.
        assertNull(StreailerTrailers.parse(stream("🎬▶️ Trailer", "Başlangıç inceleme", "AAAAAAAAAA1"), 0))
        assertNull(StreailerTrailers.parse(stream("Recap S1", "Özet fragman", "AAAAAAAAAA1"), 0))
    }

    @Test fun aFilmWithoutAnyIdIsNotAsked() {
        val p = film(Video("CCCCCCCCCC3", "Fragman"), imdb = "").let {
            Pick(it.title, "", "", "", "", it.trailer, "", 0.0, "", emptyList(), 0, trailers = it.trailers)
        }
        assertNull(StreailerTrailers.address(p))
        assertNull(StreailerTrailers.lookup(p))
        assertEquals(0, asked)
    }

    // 5 + 6. Found but would not play: the film's own trailer, and the bad key is forgotten.
    @Test fun unplayableAddonTrailerGivesWayToTheFilmsOwn() {
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Dublajlı Fragman", "AAAAAAAAAA1")
        val p = film(Video("CCCCCCCCCC3", "Türkçe altyazılı fragman"))
        assertEquals("AAAAAAAAAA1", StreailerTrailers.choose(p, StreailerTrailers.lookup(p)))
        StreailerTrailers.markBad(p, "AAAAAAAAAA1")
        assertEquals("CCCCCCCCCC3", TrailerActivity.bestTrailer(p))
        assertEquals("CCCCCCCCCC3", StreailerTrailers.choose(p, null, setOf("AAAAAAAAAA1")))
        // 9. The bad one is not used again, not even after a restart (disk).
        assertNull(StreailerTrailers.cached(p))
    }

    // 7. Nothing better anywhere: the film's own YouTube trailer stays (the page's YouTube fallback takes it).
    @Test fun withNothingFromTheAddonTheMainTrailerStays() {
        val p = film(Video("CCCCCCCCCC3", "Orijinal fragman"))
        assertEquals("CCCCCCCCCC3", StreailerTrailers.choose(p, null))
        assertEquals("CCCCCCCCCC3", StreailerTrailers.choose(p, null, setOf("ZZZZZZZZZZ9")))
    }

    // 8. A trailer found once is used again without asking.
    @Test fun foundTrailerIsCachedPerFilmAndLanguage() {
        answer = stream("🎬 Trailer", "Başlangıç", "AAAAAAAAAA1")
        val p = film(Video("CCCCCCCCCC3", "Fragman"))
        StreailerTrailers.lookup(p)
        StreailerTrailers.lookup(p)
        assertEquals(1, asked)
        assertEquals("AAAAAAAAAA1", StreailerTrailers.cached(p)?.key)
        // After a week it is asked again.
        clock += 8 * 24 * 60 * 60 * 1000L
        assertNull(StreailerTrailers.cached(p))
    }

    // 10. The home screen never waits: it answers at once from what is known (asking only in the background).
    @Test fun homeTrailerAnswersAtOnceAndUsesTheAddonOnceKnown() {
        val gate = java.util.concurrent.CountDownLatch(1)
        StreailerTrailers.fetch = { gate.await(5, java.util.concurrent.TimeUnit.SECONDS); null }
        val p = film(Video("CCCCCCCCCC3", "Fragman"))
        val t0 = System.nanoTime()
        assertEquals("CCCCCCCCCC3", p.homeTrailer)
        assertTrue(System.nanoTime() - t0 < 1_000_000_000L)
        gate.countDown()
        // The background question finishes (no answer) before the next part starts.
        val until = System.currentTimeMillis() + 3_000
        while (!StreailerTrailers.known(p) && System.currentTimeMillis() < until) Thread.sleep(20)
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { asked++; answer }
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Dublajlı Fragman", "AAAAAAAAAA1")
        StreailerTrailers.lookup(p)
        assertEquals("AAAAAAAAAA1", p.homeTrailer)
        // It would not play: the film's own trailer, and the add-on's is not offered again.
        assertEquals("CCCCCCCCCC3", StreailerTrailers.failed("AAAAAAAAAA1"))
        assertEquals("CCCCCCCCCC3", p.homeTrailer)
        assertNull(StreailerTrailers.failed("CCCCCCCCCC3"))
    }

    // 11 + 12. Subtitles: a dubbed one gets none, a subtitled/original one keeps the YouTube Turkish ones.
    @Test fun languageDecidesSubtitles() {
        val at = 0L
        assertEquals("dub", StreailerTrailers.Found("AAAAAAAAAA1", StreailerTrailers.Origin.YOUTUBE_SEARCH, "X Türkçe Dublaj Fragman", at).language)
        assertEquals("sub", StreailerTrailers.Found("AAAAAAAAAA1", StreailerTrailers.Origin.YOUTUBE_SEARCH, "X Türkçe Altyazılı Fragman", at).language)
        assertEquals("tr", StreailerTrailers.Found("AAAAAAAAAA1", StreailerTrailers.Origin.TMDB_TURKISH, "X", at).language)
        assertEquals("orig", StreailerTrailers.Found("AAAAAAAAAA1", StreailerTrailers.Origin.TMDB_ENGLISH, "X", at).language)
        assertEquals("", StreailerTrailers.Found("AAAAAAAAAA1", StreailerTrailers.Origin.YOUTUBE_SEARCH, "X Official Trailer", at).language)
    }

    @Test fun seriesAreAskedAsSeries() {
        val p = Pick("Breaking Bad", "", "", "", "", "", "", 9.5, "", emptyList(), 0, kind = "tv", imdbId = "tt0903747")
        assertTrue(StreailerTrailers.address(p)!!.endsWith("/stream/series/tt0903747.json"))
    }
}
