package tv.lexia.launcher

import android.app.Application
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
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Dizi hafızası (kullanıcı, 23 Aralık: "açılır açılmaz takip ettiğim diziden bildirim aldım da o bölümü zaten dün
 * akşam izlemeye başlamıştım", "uygulamayı kullananı takip etmeli"): one thing told for each series, by where the
 * owner is in it.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SeriesMemoryTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = MediaPlaybackStore(app)
    private val memory get() = SeriesMemory(store)
    private val prefs get() = Prefs(app)
    private val min = 60_000L
    private val day = 24 * 60 * min

    /** Ids of its own for each test: the episode dates ([Episodes]) stay for the run. */
    private val number = ++count

    private companion object { var count = 0 }

    private fun series(name: String = "Uzak Şehir") = Pick(
        title = name, meta = "", overview = "", backdrop = "/hafiza$number-${name.length}.jpg", reason = "", trailer = "", logo = "",
        imdb = 0.0, year = "2025", genres = emptyList(), runtime = 0, kind = "tv", id = 660_000 + number * 100 + name.length,
        imdbId = "tt66${number}00${name.length}", countries = listOf("TR")
    )

    private fun date(inDays: Int): String = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        .apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(System.currentTimeMillis() + inDays * day))

    private fun next(inDays: Int, season: Int, episode: Int, kind: String = "") = Episodes.Next(date(inDays), season, episode, kind)

    private fun watched(p: Pick, vararg episodes: Pair<Int, Int>) {
        for ((s, e) in episodes) {
            store.finish("${p.imdbId}:$s:$e")
            store.saveLast(p.key, "${p.imdbId}:$s:$e")
        }
        WatchHistory(app).played(p)
    }

    private fun started(p: Pick, season: Int, episode: Int, at: Long = 10 * min) {
        store.save("${p.imdbId}:$season:$episode", at, 45 * min)
        store.saveLastPlayed(p.key, "${p.imdbId}:$season:$episode", at)
    }

    /** The day's list with the channel's "79. bölüm" trailer, [of] as TMDB counts it. */
    private fun trailer(p: Pick, of: Episodes.Next?, video: String = "OWN79aaaaaa", hoursAgo: Int = 20) = EpisodeTrailers.load(
        JSONObject().put("episode_trailers", JSONArray().put(JSONObject().put("id", p.id).put("title", p.title).put("video", video)
            .put("episode", 79).put("part", 1).put("at", System.currentTimeMillis() - hoursAgo * 60 * min)
            .also { o -> of?.let { o.put("of", JSONObject().put("season", it.season).put("episode", it.episode).put("date", it.date)) } })))

    private fun facts(p: Pick, past: List<String> = emptyList(), sizes: Map<Int, Int> = emptyMap(), since: String = "") =
        SeasonWatch.remember(JSONObject().put(p.id.toString(), JSONObject().put("past", JSONArray(past))
            .put("sizes", JSONObject(sizes.mapKeys { it.key.toString() })).put("since", since)))

    private fun told(p: Pick, listed: Boolean = true) = memory.news(p, listed).map { it.kind }
    private fun first(p: Pick, listed: Boolean = true) = memory.news(p, listed).firstOrNull()

    @Before fun setUp() {
        EpisodeTrailers.load(JSONObject())
        Episodes.load(JSONObject().put("episodes", JSONArray()))
        SeasonWatch.remember(JSONObject())
        prefs.watchlist = emptyList()
        prefs.reminders = emptyList()
    }

    @After fun tearDown() = setUp()

    // ---------- The owner's case ----------

    /** The night's list still calls last evening's episode "coming"; it was started last evening. */
    @Test fun anEpisodeStartedLastEveningIsNotToldInTheMorning() {
        val p = series()
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-8, 3, 15), next(-1, 3, 16))
        trailer(p, next(-1, 3, 16))
        started(p, 3, 16)
        assertEquals(emptyList<String>(), told(p))
        assertNull(memory.trailer(p, true))
        // Its trailer with no TMDB episode beside it (an older list): the same.
        trailer(p, null, hoursAgo = 60)
        assertEquals(emptyList<String>(), told(p))
        // Finished tonight, and the next one's trailer is there: now it is told.
        watched(p, 3 to 16)
        trailer(p, next(6, 3, 17), "OWN80aaaaaa")
        assertEquals("eptrailer:OWN80aaaaaa", first(p)?.id)
    }

    @Test fun onItsOwnEveningItIsQuietOnceStarted() {
        val p = series()
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-7, 3, 15), next(0, 3, 16))
        trailer(p, next(0, 3, 16))
        assertEquals("ep", first(p)?.kind)
        started(p, 3, 16)
        assertEquals(emptyList<String>(), told(p))
    }

    // ---------- One thing at a time ----------

    @Test fun theCardChangesAsTheSeriesIsWatched() {
        val p = series()
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-2, 3, 15), next(5, 3, 16))
        trailer(p, next(5, 3, 16))
        first(p)!!.let {
            assertEquals("eptrailer", it.kind)
            assertEquals("Uzak Şehir  ·  79. bölüm fragmanı çıktı", it.title)
            assertEquals("FRAGMAN", it.badge)
        }
        // Its trailer read, the days to it.
        memory.news(p, true).last().let { assertEquals("ep", it.kind); assertEquals("5", it.badge); assertEquals("GÜN", it.unit) }
        // It aired yesterday.
        Episodes.own(p.id, next(-1, 3, 16), next(6, 3, 17))
        first(p)!!.let {
            assertEquals("new", it.kind)
            assertEquals("Yeni bölüm çıktı: Uzak Şehir", it.title)
            assertEquals("3. sezon 16. bölüm", it.sub)
            assertEquals("${p.imdbId}:3:16", it.episode)
        }
        // Found on the sources.
        store.markReady("${p.imdbId}:3:16")
        assertEquals("ready", first(p)?.kind)
        started(p, 3, 16)
        assertEquals(emptyList<String>(), told(p))
        watched(p, 3 to 16)
        assertEquals(listOf("ep"), told(p))
    }

    @Test fun moreThanOneWaitingOpensTheFirstOfThem() {
        val p = series()
        watched(p, 3 to 13, 3 to 14)
        Episodes.own(p.id, next(-1, 3, 16), next(6, 3, 17))
        trailer(p, next(6, 3, 17))
        first(p)!!.let {
            assertEquals("2 yeni bölüm seni bekliyor: Uzak Şehir", it.title)
            assertEquals("2", it.badge)
            assertEquals("BÖLÜM", it.unit)
            assertEquals("${p.imdbId}:3:15", it.episode)
        }
        assertFalse("behind: no trailer that gives away", "eptrailer" in told(p))
    }

    @Test fun aNewSeasonAtOnceIsOneThing() {
        val p = series("Yabancı Dizi")
        watched(p, 1 to 7, 1 to 8)
        facts(p, past = listOf("1:8"), sizes = mapOf(1 to 8), since = date(-1))
        Episodes.own(p.id, next(-1, 2, 8), null)
        first(p, listed = false)!!.let {
            assertEquals("Yeni sezon çıktı: Yabancı Dizi", it.title)
            assertEquals("2. sezon 1. bölümden başla", it.sub)
            assertEquals("${p.imdbId}:2:1", it.episode)
        }
    }

    // ---------- What is followed is learned ----------

    @Test fun twoEpisodesInARowAreFollowingOneIsNot() {
        val p = series()
        Episodes.own(p.id, next(-2, 3, 15), next(5, 3, 16))
        trailer(p, next(5, 3, 16))
        watched(p, 3 to 15)
        assertEquals(emptyList<String>(), told(p, listed = false))
        store.finish("${p.imdbId}:3:14")
        assertEquals(listOf("eptrailer", "ep"), told(p, listed = false))
    }

    @Test fun threeMissedAndItFallsQuietUntilOpenedAgain() {
        val p = series()
        watched(p, 3 to 11, 3 to 12)
        facts(p, past = listOf("3:11", "3:12", "3:13", "3:14"))
        Episodes.own(p.id, next(-1, 3, 14), next(6, 3, 15))
        assertEquals("new", first(p)?.kind)
        Episodes.own(p.id, next(-1, 3, 15), next(6, 3, 16))
        assertTrue(memory.place(p)!!.quiet)
        assertEquals(emptyList<String>(), told(p))
        started(p, 3, 13)
        assertEquals("new", first(p)?.kind)
    }

    @Test fun oneBeingWatchedFromFarBehindIsNotGivenAway() {
        val p = series()
        watched(p, 1 to 2, 1 to 3)
        facts(p, sizes = mapOf(1 to 10, 2 to 10))
        Episodes.own(p.id, next(-1, 3, 5), next(6, 3, 6))
        trailer(p, next(6, 3, 6))
        assertEquals(emptyList<String>(), told(p))
        assertNull(memory.trailer(p, true))
    }

    /** "Dizileri açmadan fragman vermesi mantıklı değil." */
    @Test fun aSeriesOfListemNeverOpenedHasNoTrailer() {
        val p = series()
        Episodes.own(p.id, next(-2, 3, 15), next(5, 3, 16))
        trailer(p, next(5, 3, 16))
        assertNull(memory.trailer(p, true))
        assertEquals(listOf("ep"), told(p))
        // Opened for a moment only: not opened.
        started(p, 3, 15, at = 20_000L)
        assertNull(memory.trailer(p, true))
        watched(p, 3 to 15)
        assertNotNull(memory.trailer(p, true))
        // Neither in Listem nor followed.
        assertNull(memory.trailer(p, false))
        assertEquals(emptyList<String>(), told(series("Yabancı"), listed = false))
    }

    /** The next season's first episode seen for a moment, as older versions kept it. */
    @Test fun aGlimpseOfTheNextSeasonIsStillTheEndOfThisOne() {
        val p = series()
        store.saveSeasons(p.key, mapOf(1 to 8, 2 to 1))
        watched(p, 1 to 7, 1 to 8)
        store.saveLast(p.key, "${p.imdbId}:2:1")
        Episodes.own(p.id, next(-1, 2, 1), null)
        assertEquals(Ep(1, 8), memory.place(p)?.at)
        assertEquals("Yeni sezon çıktı: Uzak Şehir", first(p, listed = false)?.title)
    }

    // ---------- What the lists say ----------

    @Test fun anEpisodeWhoseDayHasPassedIsTheLastOneOut() {
        val p = series()
        Episodes.own(p.id, next(-8, 3, 15), next(-1, 3, 16))
        assertEquals(16, Episodes.recent(p)?.episode)
        assertNull(Episodes.of(p))
        // Put off since, another list knows.
        Episodes.extra(p.id, next(-8, 3, 15), next(6, 3, 16))
        assertEquals(6, Episodes.of(p)?.let { Episodes.daysUntil(it.date) })
        assertNull(Episodes.recent(p))
        assertEquals(15, Episodes.recent(p, 14)?.episode)
        Episodes.extra(p.id, null, null)
    }

    @Test fun whatWasTheLastEpisodeIsRememberedAndAFailedAnswerChangesNothing() {
        fun answer(season: Int, episode: Int) = JSONObject()
            .put("last_episode_to_air", JSONObject().put("air_date", date(-1)).put("season_number", season).put("episode_number", episode))
            .put("seasons", JSONArray().put(JSONObject().put("season_number", 1).put("episode_count", 10).put("air_date", "2024-01-01"))
                .put(JSONObject().put("season_number", 2).put("episode_count", 8).put("air_date", "2026-12-01")))
        var kept = SeasonWatch.kept(answer(1, 10), null)
        assertNull(kept.optJSONArray("past"))
        for (e in 1..8) kept = SeasonWatch.kept(answer(2, e), kept)
        kept = SeasonWatch.kept(answer(2, 8), kept)
        SeasonWatch.remember(JSONObject().put("5", kept))
        val facts = SeasonWatch.facts(5)!!
        assertEquals((2..7).map { Ep(2, it) }, facts.past)
        assertEquals(mapOf(1 to 10), facts.sizes)
        assertEquals("2026-12-01", facts.since)
    }

    // ---------- The hour it is watched ----------

    @Test fun theHourASeriesIsUsuallyWatchedIsKnown() {
        val now = Calendar.getInstance().apply { set(2026, Calendar.DECEMBER, 22, 21, 10) }
        fun play(daysAgo: Int, hour: Int): Taste.Play {
            val c = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -daysAgo); set(Calendar.HOUR_OF_DAY, hour) }
            return Taste.Play("k", true, emptyList(), c.get(Calendar.DAY_OF_WEEK), hour, c.timeInMillis)
        }
        assertEquals(2, SeriesMemory.habit(listOf(play(7, 20), play(14, 22), play(21, 14), play(6, 21), play(70, 21)), "k", now))
        assertEquals(0, SeriesMemory.habit(listOf(play(7, 20)), "başka", now))
        // Half past midnight still belongs to the evening before.
        val late = (now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, 1); set(Calendar.HOUR_OF_DAY, 0) }
        assertEquals(1, SeriesMemory.habit(listOf(play(7, 22)), "k", late))
    }

    // ---------- Films ----------

    /** "Hepsine değil yani o filmlerin de": only what is waited for. */
    @Test fun aFilmsTrailerIsAskedOnlyWhileItIsWaitedFor() {
        fun film(id: Int, release: String) = Pick(
            title = "Film $id", meta = "", overview = "", backdrop = "/film$number-$id.jpg", reason = "", trailer = "", logo = "", imdb = 0.0,
            year = "2026", genres = emptyList(), runtime = 0, id = 1_000 + id, release = release)
        val coming = film(1, date(40))
        val out = film(2, date(-90))
        val seen = film(3, date(20))
        val reminded = film(4, date(60))
        val unopened = series()
        val followed = series("Takip Edilen")
        watched(followed, 3 to 14, 3 to 15)
        Episodes.own(followed.id, next(-2, 3, 15), null)
        prefs.watchlist = listOf(coming, out, seen, unopened, followed)
        prefs.watched = setOf(seen.key)
        prefs.reminders = listOf(reminded)
        assertEquals(setOf("Film 4", "Film 1", "Takip Edilen"), TrailerWatch.watched(prefs, memory).map { it.title }.toSet())
    }

    // ---------- The sources asked in the night ----------

    @Test fun sourcesAreLookedForOnlyForWhatWouldBeTold() {
        val waiting = series()
        watched(waiting, 3 to 14, 3 to 15)
        val begun = series("Başlanan Dizi")
        watched(begun, 3 to 14, 3 to 15)
        started(begun, 3, 16)
        val unopened = series("Hiç Açılmamış Dizi")
        val brandNew = series("Yepyeni")
        for (p in listOf(waiting, begun, unopened)) Episodes.own(p.id, next(-1, 3, 16), null)
        Episodes.own(brandNew.id, next(-1, 1, 1), null)
        prefs.watchlist = listOf(waiting, begun, unopened, brandNew)
        assertEquals(setOf("Uzak Şehir", "Yepyeni"), Housekeeping.freshEpisodes(app, prefs, store).map { it.first.title }.toSet())
    }

    // ---------- The bell ----------

    private fun home(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).get().also { a ->
        fun set(name: String, value: Any) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(a, value)
        set("ui", Ui(a))
        set("prefs", Prefs(a))
    }

    private fun bell(a: MainActivity): List<Any> =
        (MainActivity::class.java.getDeclaredMethod("notices").apply { isAccessible = true }.invoke(a) as List<*>).map { it!! }

    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    @Test fun theBellHasOneCardForEachSeries() {
        val waiting = series()
        watched(waiting, 3 to 14, 3 to 15)
        Episodes.own(waiting.id, next(-1, 3, 16), next(6, 3, 17))
        store.markReady("${waiting.imdbId}:3:16")
        val tonight = series("Akşamki Dizi")
        watched(tonight, 1 to 1, 1 to 2)
        Episodes.own(tonight.id, next(-7, 1, 2), next(0, 1, 3))
        val begun = series("Başlanan Dizi")
        watched(begun, 3 to 14, 3 to 15)
        Episodes.own(begun.id, next(-8, 3, 15), next(-1, 3, 16))
        trailer(begun, next(-1, 3, 16))
        started(begun, 3, 16)
        prefs.watchlist = listOf(waiting, tonight, begun)
        val a = home()
        val cards = bell(a).filter { it.get("series") == true }
        assertEquals(listOf("ep:${tonight.key}:${date(0)}:0", "ready:${waiting.key}:3:16"), cards.map { it.get("id") })
        assertEquals("no other notice about them", cards.size, bell(a).count { n -> (n.get("pick") as Pick?)?.isSeries == true })
        // Put away: it does not come back as another card of the same series.
        prefs.noticeHidden = JSONObject().put("ready:${waiting.key}:3:16", System.currentTimeMillis()).toString()
        assertEquals(listOf("Akşamki Dizi"), bell(a).mapNotNull { (it.get("pick") as Pick?)?.takeIf { p -> p.isSeries }?.title })
        // Turned off in Ayarlar › Bildirimler: the next thing about it.
        prefs.noticeHidden = ""
        prefs.noticeOff = setOf("ready", "ep")
        assertEquals(emptyList<Any?>(), bell(a).filter { it.get("series") == true }.map { it.get("id") })
        prefs.noticeOff = emptySet()
    }

    // ---------- Films in the bell and on the other pages ----------

    private fun film(n: Int, title: String) = Pick(
        title = title, meta = "", overview = "", backdrop = "/hafizafilm$number-$n.jpg", reason = "", trailer = "", logo = "", imdb = 7.0,
        year = "2025", genres = emptyList(), runtime = 120, id = 880_000 + number * 100 + n, imdbId = "tt88${number}0$n", release = date(-200))

    /** Films are kept under their IMDb id, the title under its own key: a film begun was still told as "Artık izlenebilir". */
    @Test fun aFilmBegunOrWatchedIsNotToldAsNew() {
        val waiting = film(1, "Bekleyen")
        val begun = film(2, "Başlanan")
        val done = film(3, "Biten")
        val glimpsed = film(4, "Bakılan")
        for (p in listOf(waiting, begun, done, glimpsed)) { store.markReady(p.key); store.noteDub(p.key, false); store.noteDub(p.key, true) }
        store.save(begun.imdbId, 40 * min, 120 * min); store.saveLastPlayed(begun.key, begun.imdbId, 40 * min)
        store.finish(done.imdbId); store.saveLast(done.key, done.imdbId)
        store.save(glimpsed.imdbId, 20_000L, 120 * min); store.saveLastPlayed(glimpsed.key, glimpsed.imdbId, 20_000L)
        prefs.watchlist = listOf(waiting, begun, done, glimpsed)
        fun titles(kind: String) = bell(home()).filter { (it.get("id") as String).startsWith("$kind:") }.map { (it.get("pick") as Pick).title }.toSet()
        assertEquals(setOf("Bekleyen", "Bakılan"), titles("ready"))
        // Half way with subtitles: that it is dubbed now is still news.
        assertEquals(setOf("Bekleyen", "Başlanan", "Bakılan"), titles("dub"))
        // Its sources are looked for in the night only while it may still be watched.
        assertEquals(setOf("Bekleyen", "Başlanan", "Bakılan"), Housekeeping.filmsToFind(prefs, store).map { it.title }.toSet())
        assertTrue(store.isDone(done.key))
        assertFalse(store.isDone(begun.key))
    }

    // ---------- Back in "Yarım kalanlar", and where the owner is ----------

    private fun state(p: Pick) = WatchState.of(store, WatchHistory(app).entries().firstOrNull { it.pick.key == p.key }, p)

    /** Watched to the last episode its list showed: finished everywhere, until the next one comes. */
    @Test fun aNewEpisodeBringsTheSeriesBackWithoutItsPageOpened() {
        val p = series()
        store.saveSeasons(p.key, mapOf(1 to 20, 2 to 20, 3 to 15))
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-7, 3, 15), next(0, 3, 16))
        // Tonight's, not out yet.
        assertTrue(WatchMarks.of(store, p)!!.over)
        assertEquals(WatchState.FINISHED, state(p))
        assertNull(memory.fresh(p))
        // Found on the sources the same evening, or the day after.
        store.markReady("${p.imdbId}:3:16")
        assertEquals("S3 · B16", WatchMarks.of(store, p)?.episode)
        Episodes.own(p.id, next(-1, 3, 16), next(6, 3, 17))
        assertEquals("S3 · B16", WatchMarks.of(store, p)?.episode)
        assertFalse(WatchMarks.of(store, p)!!.over)
        assertEquals("${p.imdbId}:3:16", WatchMarks.next(store, p, "${p.imdbId}:3:15"))
        assertEquals(WatchState.WATCHING, state(p))
        memory.fresh(p)!!.let { assertEquals("YENİ BÖLÜM", it.label); assertEquals(Ep(3, 16), it.next) }
        // Begun: it goes on as any other, and once finished it is gone again.
        started(p, 3, 16)
        assertNull(memory.fresh(p))
        watched(p, 3 to 16)
        assertTrue(WatchMarks.of(store, p)!!.over)
    }

    @Test fun aNewSeasonBringsItBackMonthsLater() {
        val p = series("Yabancı Dizi")
        store.saveSeasons(p.key, mapOf(1 to 8))
        watched(p, 1 to 7, 1 to 8)
        facts(p, past = listOf("1:8"), sizes = mapOf(1 to 8), since = date(-1))
        Episodes.own(p.id, next(-1, 2, 8), null)
        assertEquals("S2 · B1", WatchMarks.of(store, p)?.episode)
        memory.fresh(p)!!.let { assertEquals("YENİ SEZON", it.label); assertEquals(Ep(2, 1), it.next) }
        assertEquals((1..8).map { Ep(2, it) }, memory.place(p)!!.waiting)
        // Two weeks on it is no news, but it is still what comes next.
        Episodes.own(p.id, next(-15, 2, 8), null)
        assertNull(memory.fresh(p))
        assertEquals("S2 · B1", WatchMarks.of(store, p)?.episode)
        // The list was last seen in the middle of the season before: that one goes on first.
        val q = series("Yarıda Görülen")
        store.saveSeasons(q.key, mapOf(1 to 5))
        watched(q, 1 to 4, 1 to 5)
        facts(q, sizes = mapOf(1 to 8), since = date(-3))
        Episodes.own(q.id, next(-1, 2, 1), null)
        assertEquals("S1 · B6", WatchMarks.of(store, q)?.episode)
    }

    @Test fun onlyWhatWasWatchedUpToDateGoesFirst() {
        val p = series()
        // Half way in the last one.
        started(p, 3, 15)
        Episodes.own(p.id, next(-1, 3, 16), null)
        assertNull(memory.fresh(p))
        // Two waiting.
        watched(p, 3 to 13, 3 to 14)
        store.clear("${p.imdbId}:3:15")
        memory.fresh(p)!!.let { assertEquals("2 YENİ BÖLÜM", it.label); assertEquals(Ep(3, 15), it.next) }
        // An old episode seen again last: "Devam et" goes on from there, so no new one is promised.
        store.finish("${p.imdbId}:3:2")
        store.saveLast(p.key, "${p.imdbId}:3:2")
        assertNull(memory.fresh(p))
        // Fallen quiet.
        val q = series("Susan Dizi")
        watched(q, 3 to 11, 3 to 12)
        facts(q, past = listOf("3:12", "3:13", "3:14"))
        Episodes.own(q.id, next(-1, 3, 15), null)
        assertNull(memory.fresh(q))
    }

    /** Off the air for a month and back: the series paused, not the owner. */
    @Test fun aBreakOfTheSeriesIsNotTheOwners() {
        val p = series()
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-4, 3, 16), null)
        assertTrue(memory.wasUpToDate(p))
        facts(p, past = listOf("3:15", "3:16"))
        Episodes.own(p.id, next(-4, 3, 17), null)
        assertFalse(memory.wasUpToDate(p))
        assertFalse(memory.wasUpToDate(series("Açılmamış")))
    }

    /** Seen on its channel or in another app: LeXia is told, and goes on from there. */
    @Test fun whatWasWatchedElsewhereMovesTheSeriesOn() {
        val p = series()
        watched(p, 3 to 13, 3 to 14)
        Episodes.own(p.id, next(-1, 3, 16), next(6, 3, 17))
        val card = first(p)!!
        assertEquals(listOf(Ep(3, 15), Ep(3, 16)), card.waiting)
        assertEquals(listOf("${p.imdbId}:3:15"), memory.watchedElsewhere(p, card.waiting.take(1)))
        assertEquals("Yeni bölüm çıktı: Uzak Şehir", first(p)!!.title)
        memory.watchedElsewhere(p, first(p)!!.waiting)
        assertEquals("ep", first(p)!!.kind)
        assertEquals(emptyList<Ep>(), first(p)!!.waiting)
        assertEquals("${p.imdbId}:3:16", store.last(p.key))
        // Tonight's too, and one never opened in LeXia.
        val q = series("Kanalda İzlenen")
        Episodes.own(q.id, next(-7, 1, 4), next(0, 1, 5))
        assertEquals(listOf(Ep(1, 5)), first(q)!!.waiting)
        memory.watchedElsewhere(q, first(q)!!.waiting)
        assertEquals(emptyList<String>(), told(q))
        assertEquals("Güncelsin", memory.status(q))
        // Half way in one: the place is set aside with it, and comes back when taken back.
        val r = series("Yarım")
        started(r, 2, 3)
        memory.watchedElsewhere(r, listOf(Ep(2, 3)))
        assertTrue(store.isFinished("${r.imdbId}:2:3"))
        store.unfinish("${r.imdbId}:2:3")
        assertEquals(10 * min, store.resumePositionMs("${r.imdbId}:2:3"))
    }

    @Test fun whereTheOwnerIsIsSaidInAFewWords() {
        val p = series()
        assertNull(memory.status(p))
        watched(p, 3 to 14, 3 to 15)
        // Nothing is known of its days.
        assertNull(memory.status(p))
        Episodes.own(p.id, next(-6, 3, 15), next(1, 3, 16))
        assertEquals("Güncelsin  ·  yeni bölüm yarın", memory.status(p))
        Episodes.own(p.id, next(-1, 3, 17), null)
        assertEquals("2 bölüm geridesin", memory.status(p))
        assertEquals("Biriktiriyorsun  ·  2 bölüm oldu", memory.status(p, batching = true))
        facts(p, past = listOf("3:15", "3:16", "3:17"))
        Episodes.own(p.id, next(-1, 3, 18), null)
        assertEquals("3 bölümdür açmadın, haber vermiyorum", memory.status(p))
        assertEquals("and so it is", emptyList<String>(), told(p))
        started(p, 3, 18)
        assertEquals("Son çıkan bölümdesin", memory.status(p))
        // From far behind.
        val q = series("Geriden Gelen")
        watched(q, 1 to 2, 1 to 3)
        facts(q, sizes = mapOf(1 to 10, 2 to 10))
        Episodes.own(q.id, next(-1, 3, 5), null)
        assertEquals("22 bölüm geridesin, haber vermiyorum", memory.status(q))
        // Between seasons: up to date only when its last episode was watched.
        val r = series("Sezon Arası")
        store.saveSeasons(r.key, mapOf(1 to 8))
        watched(r, 1 to 2, 1 to 3)
        Episodes.own(r.id, next(-200, 1, 8), next(1, 2, 1, "premiere"))
        assertNull(memory.status(r))
        watched(r, 1 to 7, 1 to 8)
        assertEquals("Güncelsin  ·  yeni sezon yarın", memory.status(r))
    }

    // ---------- "Diziyi bıraktım" ----------

    @Test fun aSeriesLetGoOfIsSilentAndNothingOfItIsLost() {
        val p = series()
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-1, 3, 16), next(6, 3, 17))
        prefs.watchlist = listOf(p)
        store.saveSeasons(p.key, mapOf(3 to 16))
        // The day's other series are in the calendar too: only this one's are counted. The whole calendar was, and
        // the test failed whenever another had the real list of the day come from the internet (25 and 26 Aralık).
        Episodes.load(JSONObject().put("episodes", JSONArray().put(JSONObject().put("id", 1_999_966_001).put("title", "Başka Dizi")
            .put("backdrop", "/baska.jpg").put("next", JSONObject().put("date", date(2)).put("season", 1).put("episode", 4)))))
        fun list() = ComingEpisodes(JSONObject(), prefs, listOf(p), store)
        fun coming() = list().coming(10).count { it.pick.key == p.key }
        fun missed() = list().missed().count { it.pick.key == p.key }
        assertTrue(told(p).isNotEmpty() && memory.fresh(p) != null)
        assertEquals(listOf(1, 1), listOf(coming(), missed()))
        assertEquals(1, WatchHistory(app).going(store, emptyMap()).count { it.first.key == p.key })

        store.letGo(p.key)
        assertEquals(emptyList<String>(), told(p))
        assertNull(memory.fresh(p))
        assertEquals("Bıraktın", memory.status(p))
        assertEquals(listOf(0, 0), listOf(coming(), missed()))
        assertEquals(0, WatchHistory(app).going(store, emptyMap()).count { it.first.key == p.key })
        assertTrue(store.isFinished("${p.imdbId}:3:15") && store.last(p.key) == "${p.imdbId}:3:15")
        // Not only opened for a moment: watched.
        started(p, 3, 16, at = 20_000L)
        assertTrue(store.isLeft(p.key))
        started(p, 3, 16, at = 2 * min)
        assertFalse(store.isLeft(p.key))
        assertEquals(1, WatchHistory(app).going(store, emptyMap()).count { it.first.key == p.key })
    }

    /** Up to date with it: its trailers and the coming season are not told either; taken back, they are. */
    @Test fun theTrailersOfASeriesLetGoOfAreNotTold() {
        val p = series()
        watched(p, 3 to 14, 3 to 15)
        Episodes.own(p.id, next(-3, 3, 15), next(4, 3, 16))
        trailer(p, next(4, 3, 16))
        assertTrue(memory.trailer(p, true) != null && memory.wantsTrailers(p, true))
        store.letGo(p.key)
        assertNull(memory.trailer(p, true))
        assertFalse(memory.wantsTrailers(p, true))
        assertEquals(emptyList<String>(), told(p))
        store.takeUp(p.key)
        assertTrue(memory.trailer(p, true) != null && told(p).isNotEmpty())
    }

    // ---------- A second round ----------

    @Test fun aSeriesStartedAgainIsKnownAsSuch() {
        val p = series()
        store.saveSeasons(p.key, mapOf(1 to 3))
        fun state() = WatchState.of(store, null, p)
        watched(p, 1 to 1)
        started(p, 1, 2)
        assertFalse("the first round", memory.again(p))
        watched(p, 1 to 2)
        // The last one watched opened again, for a scene: still the first round.
        started(p, 1, 2)
        assertFalse(memory.again(p))
        assertEquals(WatchState.RESUMABLE, state())
        watched(p, 1 to 3)
        assertEquals(WatchState.FINISHED, state())
        assertFalse(memory.again(p))

        started(p, 1, 1)
        assertTrue(memory.again(p))
        assertEquals("Yeniden izliyorsun", memory.status(p))
        assertEquals(WatchState.REWATCHING, state())
        assertTrue("the first round's marks stay", store.isFinished("${p.imdbId}:1:3"))
        watched(p, 1 to 1)
        assertTrue("between two episodes", memory.again(p))
        assertEquals("S1 · B2", WatchMarks.of(store, p)?.episode)
        // A new season meanwhile: said beside it.
        Episodes.own(p.id, next(-1, 2, 1), null)
        assertEquals("Yeniden izliyorsun  ·  1 yeni bölüm var", memory.status(p))
        Episodes.own(p.id, null, null)
        watched(p, 1 to 2, 1 to 3)
        assertFalse("watched to its end again", memory.again(p))
        assertEquals(WatchState.FINISHED, state())
    }
}
