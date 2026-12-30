package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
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

    /** TMDB's answer for a title's English name (null: none came), and how often it was asked. */
    private var english: String? = null
    private var englishAsked = 0
    /** The day the rule came: what is a new film goes by the year. */
    private val day = 1_798_600_000_000L

    @Before fun setUp() {
        StreailerTrailers.init(ApplicationProvider.getApplicationContext())
        StreailerTrailers.clearForTests()
        StreailerTrailers.now = { clock }
        StreailerTrailers.fetch = { asked++; answer }
        StreailerTrailers.complete = { null }
        StreailerTrailers.english = { englishAsked++; english }
    }

    @After fun tearDown() {
        StreailerTrailers.clearForTests()
        // This test's answer is not left for the ones after it (TrailerLinesTest played its trailer, 25 Aralık).
        StreailerTrailers.fetch = { null }
        StreailerTrailers.now = System::currentTimeMillis
        StreailerTrailers.complete = { TmdbDiscover.complete(it) }
        StreailerTrailers.english = { TmdbDiscover.englishName(it) }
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
            "Box Office Türkiye", "Biletinial Fragman", "Beyazperde", "CJ ENM Turkiye", "Fabula Films", "CalinosFilms", "TAFF Pictures",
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
        answer = stream("🎬▶️ Trailer", "Başlangıç | Official Trailer", "AAAAAAAAAA1")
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
        answer = stream("🎬▶️ Trailer", "Living The Dream Official Trailer", "AAAAAAAAAA1")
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

    /**
     * "Evde Tek Başına" (30 Aralık): the add-on's Turkish one is deleted and the film's other says nothing that could be
     * translated; the day's list knows one with words for both. When that does not play, the film's own do as before.
     */
    @Test fun oneWithWordsPlaysInPlaceOfOneWithout() {
        val p = film(Video("dzdpqRGA1qc", "Orijinal fragman"))
        try {
            OwnTrailers.load(JSONObject("""{"better":{"dzdpqRGA1qc":"jEDaVHmw7r4","Wb9um_4j2tM":"jEDaVHmw7r4","kisa":"x"}}"""))
            assertEquals("jEDaVHmw7r4", StreailerTrailers.choose(p, null))
            answer = stream("🎬 Trailer", "Evde Tek Başına", "Wb9um_4j2tM")
            assertEquals("jEDaVHmw7r4", StreailerTrailers.choose(p, StreailerTrailers.lookup(p)))
            assertEquals("jEDaVHmw7r4", p.homeTrailer)
            assertEquals("dzdpqRGA1qc", StreailerTrailers.choose(p, null, setOf("jEDaVHmw7r4")))
            // A day's list that knows none any more.
            OwnTrailers.load(JSONObject("""{"better":{}}"""))
            assertEquals("Wb9um_4j2tM", StreailerTrailers.choose(p, StreailerTrailers.lookup(p)))
        } finally {
            OwnTrailers.clearForTests()
        }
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

    // 30 Aralık (fragman denetimi): the search brought another film's trailer from an official page, and it opened.
    @Test fun aSearchAnswerIsTheFilmsOwnOnlyWhenItSaysSo() {
        fun of(title: String, original: String = "", year: String = "2026", kind: String = "movie") = Pick(
            title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "", imdb = 0.0, year = year,
            genres = emptyList(), runtime = 0, id = 91, kind = kind, imdbId = "tt9100091", originalTitle = original
        )
        val dune = of("Dune: Çöl Gezegeni", "Dune", "2021")
        val hour = of("Uzak Şehir", kind = "tv", year = "2024")
        for ((p, name) in listOf(
            dune to "DUNE: ÇÖL GEZEGENİ | Türkçe Alt Yazılı Fragman", dune to "Dune - Official Trailer", dune to "DUNE OFFICIAL TRAILER", dune to "Dune (2021) Türkçe Dublajlı Fragman",
            of("Horizon: An American Saga - Chapter 1") to "HORIZON: AN AMERICAN SAGA - CHAPTER 1 (Türkçe Altyazılı Fragman-3) - 5 Temmuz'da Sinemalarda",
            of("Örümcek-Adam: Yepyeni Bir Gün") to "ÖRÜMCEK ADAM: YEPYENİ BİR GÜN - Türkçe Alt Yazılı Son Fragman",
            of("Ters Yüz 2") to "Disney ve Pixar'dan Ters Yüz 2 | Türkçe Dublajlı Fragman", of("Arıcı 2") to "Arıcı 2 Yeni Fragman",
            of("1917", year = "2019") to "1917 | Türkçe Altyazılı 2. Fragman", of("Gladyatör II") to "GLADYATÖR II | Alt Yazılı Yeni Fragman - Paul Mescal",
            hour to "Uzak Şehir 79. Bölüm Fragmanı", hour to "Uzak Şehir 2. Sezon Fragmanı", hour to "Uzak Şehir İlk Fragman | YAKINDA", hour to "Uzak Şehir Final Sezonu Fragmanı",
            // As they stand on YouTube (30 Aralık, of the day's list).
            of("İlgi Alanı", "The Zone of Interest", "2023") to "The Zone Of Interest I İlgi Alanı I Türkçe Altyazılı Fragman",
            of("Stajyer", "The Intern", "2015") to "Intern/ Stajyer Filminin Türkçe Altyazılı Yeni Fragmanı",
            of("Gelecek Günler", "L'Avenir", "2016") to "Things to Come / Gelecek Günler - Fragman",
            of("Kuruluş: Osman", kind = "tv", year = "2019") to "Kuruluş Osman 4.Sezon 1.Fragmanı",
            of("Açlık Oyunları: Hasatta Gündoğumu") to "Açlık Oyunları: Hasatta Gündoğumu Yeni Fragman Yayında!",
            of("Hope") to "HOPE Official English Trailer (2026) | Sci-fi Action Thriller Movie"
        )) assertTrue("${p.title}: $name", StreailerTrailers.names(p, name))
        for ((p, name) in listOf(
            of("Ray Gunn") to "Superman | Türkçe Altyazılı Resmi Fragman", dune to "Dune: Çöl Gezegeni Bölüm İki | Altyazılı Fragman",
            dune to "Dune: Part Two | Official Trailer", dune to "Dune (1984) Trailer", of("Arıcı") to "Arıcı 2 | Türkçe Dublajlı Fragman",
            of("Aşk") to "Aşk Tesadüfleri Sever Fragman", of("Her") to "Herkül Fragman", of("Gladyatör", year = "2000") to "GLADYATÖR II | Alt Yazılı Fragman"
        )) assertFalse("${p.title}: $name", StreailerTrailers.names(p, name))

        val p = of("Ray Gunn")
        answer = stream("🎬▶️ Trailer", "Superman | Türkçe Altyazılı Resmi Fragman", "SSSSSSSSSS1")
        assertNull(StreailerTrailers.lookup(p))
        assertEquals("", TrailerActivity.bestTrailer(p))
    }

    private fun named(title: String, original: String = "", year: String = "2026", kind: String = "movie") = Pick(
        title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "", imdb = 0.0, year = year,
        genres = emptyList(), runtime = 0, id = 92, kind = kind, imdbId = "tt9200092", originalTitle = original
    )

    /** LeXia opened anew: only what was written down is left. */
    private fun forget() {
        @Suppress("UNCHECKED_CAST")
        val memory = StreailerTrailers::class.java.getDeclaredField("memory").apply { isAccessible = true }.get(StreailerTrailers) as MutableMap<String, *>
        synchronized(memory) { memory.clear() }
    }

    // 30 Aralık (kullanıcı: "O kuralı biraz gevşet"): of 622 real names 107 of the title's own were turned down.
    @Test fun theFilmsNameIsKnownHoweverItIsWritten() {
        for ((p, name) in listOf(
            named("Günahkârlar", "Sinners", "2025") to "Günahkarlar | Türkçe Alt Yazılı Fragman | 7 Mart 2025",
            named("Rüzgârlı Pazar", kind = "tv") to "Rüzgarlı Pazar | Resmi Fragman #tabiiYeniSezon",
            named("Benim Hatam", "Culpa mía", "2023") to "Culpa Mia | Resmi Fragman | Prime Video Türkiye",
            named("The Batman", year = "2022") to "THE BATMAN- 'The Bat&The Cat'  Türkçe Altyazılı Fragman",
            named("Eddington", year = "2025") to "EDDINGTON Trailer 4K #2 (2025) | Joaquin Phoenix, Pedro Pascal",
            named("Americana", year = "2023") to "Americana (2025) Official Trailer - Sydney Sweeney, Paul Walter Hauser, Halsey",
            named("Arıcı", year = "2024") to "Arıcı Fragman 2", named("Arıcı", year = "2024") to "Arıcı International Trailer"
        )) assertTrue("${p.title}: $name", StreailerTrailers.names(p, name))
        for ((p, name) in listOf(
            named("Arıcı", year = "2024") to "Arıcı 2 Fragman 2", named("Arıcı", year = "2024") to "Arıcı 2 International Trailer",
            named("Americana", year = "2023") to "Americana (2020) Official Trailer", named("Dune", year = "2021") to "Dune (2024) Trailer"
        )) assertFalse("${p.title}: $name", StreailerTrailers.names(p, name))
    }

    /** "Kül" is "Ashes" on Netflix's own page: TMDB is asked what the film is called there. */
    @Test fun aTrailerWithOnlyTheFilmsEnglishNameIsItsOwn() {
        clock = day
        val p = named("Kül", year = "2024")
        answer = stream("🎬▶️ Trailer", "Ashes | Official Trailer | Netflix", "AAAAAAAAAA1")
        english = "Ashes"
        assertEquals("AAAAAAAAAA1", StreailerTrailers.lookup(p)?.key)
        assertEquals(1, englishAsked)
        forget()
        assertEquals("kept with the name it goes by", "AAAAAAAAAA1", StreailerTrailers.cached(p)?.key)
        assertEquals(1, englishAsked)
    }

    @Test fun theEnglishNameIsNotAskedForNothing() {
        clock = day
        answer = stream("🎬▶️ Trailer", "Kül | Resmi Fragman | Netflix", "AAAAAAAAAA1")
        assertEquals("AAAAAAAAAA1", StreailerTrailers.lookup(named("Kül", year = "2024"))?.key)
        assertEquals(0, englishAsked)
    }

    @Test fun anotherFilmsTrailerDoesNotComeByTheEnglishName() {
        clock = day
        val p = named("Kül", year = "2024")
        answer = stream("🎬▶️ Trailer", "Superman | Official Trailer", "SSSSSSSSSS1")
        english = "Ashes"
        assertNull(StreailerTrailers.lookup(p))
        // "Resident Evil" of 2026 is not "Ölümcül Deney" of 2002, whose English name is the same.
        StreailerTrailers.clearForTests()
        answer = stream("🎬▶️ Trailer", "Resident Evil - Resmi Fragman | 18 Eylül'de Sinemalarda", "RRRRRRRRRR1")
        english = "Resident Evil"
        assertNull(StreailerTrailers.lookup(named("Ölümcül Deney", year = "2002")))
        // With its own year beside it, it is.
        StreailerTrailers.clearForTests()
        answer = stream("🎬▶️ Trailer", "Resident Evil (2002) Official Trailer", "RRRRRRRRRR2")
        assertEquals("RRRRRRRRRR2", StreailerTrailers.lookup(named("Ölümcül Deney", year = "2002"))?.key)
    }

    @Test fun anEnglishNameThatDidNotComeIsAskedAgainSoon() {
        clock = day
        val p = named("Kül", year = "2024")
        answer = stream("🎬▶️ Trailer", "Ashes | Official Trailer | Netflix", "AAAAAAAAAA1")
        assertNull(StreailerTrailers.lookup(p))
        english = "Ashes"
        clock += 11 * 60_000L
        assertEquals("AAAAAAAAAA1", StreailerTrailers.lookup(p)?.key)
    }

    /** "Fragman" may be waiting for this answer. */
    @Test fun aLateEnglishNameIsNotWaitedFor() {
        clock = day
        val gate = java.util.concurrent.CountDownLatch(1)
        StreailerTrailers.english = { gate.await(20, java.util.concurrent.TimeUnit.SECONDS); "Ashes" }
        answer = stream("🎬▶️ Trailer", "Ashes | Official Trailer | Netflix", "AAAAAAAAAA1")
        val t0 = System.nanoTime()
        try { assertNull(StreailerTrailers.lookup(named("Kül", year = "2024"))) } finally { gate.countDown() }
        assertTrue((System.nanoTime() - t0) / 1_000_000 < StreailerTrailers.WAIT_MS + 1_500)
    }

    @Test fun anotherFilmsTrailerKeptFromBeforeIsLetGo() {
        val p = film(Video("BBBBBBBBBB2", "Orijinal fragman"))
        answer = stream("🎬▶️ Trailer", "Başlangıç Türkçe Dublajlı Fragman", "AAAAAAAAAA1")
        StreailerTrailers.lookup(p)
        val disk = StreailerTrailers::class.java.getDeclaredField("disk").apply { isAccessible = true }.get(StreailerTrailers) as android.content.SharedPreferences
        val (slot, saved) = disk.all.entries.single()
        disk.edit().putString(slot, saved.toString().replace("Başlangıç", "Superman |")).commit()
        // LeXia opened anew: only what was written down is left.
        @Suppress("UNCHECKED_CAST")
        val memory = StreailerTrailers::class.java.getDeclaredField("memory").apply { isAccessible = true }.get(StreailerTrailers) as MutableMap<String, *>
        synchronized(memory) { memory.clear() }
        assertNull(StreailerTrailers.cached(p))
        assertEquals("BBBBBBBBBB2", TrailerActivity.bestTrailer(p))
    }

    // 30 Aralık: 39 of the day's 171 "Türkçe" trailers were subtitled ones; the distributors write it in two words.
    @Test fun altYaziliInTwoWordsIsSubtitledToo() {
        for (name in listOf("BAŞLANGIÇ | TÜRKÇE ALT YAZILI FRAGMAN", "Başlangıç | Türkçe Altyazılı Fragman")) {
            StreailerTrailers.clearForTests()
            answer = stream("🎬▶️ Trailer", name, "AAAAAAAAAA1")
            assertEquals(name, "sub", StreailerTrailers.lookup(film())!!.language)
        }
    }
}
