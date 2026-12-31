package tv.lexia.launcher

import android.app.Activity
import android.app.Application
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/**
 * The pages that did not know what the owner watches (kullanıcı, 23 Aralık: "hepsini yap"): Takvim, Hafta sonu,
 * Arama, Afiş duvarı, Keşfet and the screensaver, each opened with a few titles watched.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class OwnerPagesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = MediaPlaybackStore(app)
    private val min = 60_000L
    private val day = 24 * 60 * min

    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle(times: Int = 20) { for (i in 1..times) { Thread.sleep(40); idle(40) } }
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()
    private fun texts(root: View) = views(root).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotBlank() }
    private fun said(root: View) = texts(root).map { it.text.toString() }
    private fun cut(root: View) = texts(root)
        .filter { t -> t.layout?.let { l -> (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 } } == true }.map { it.text.toString() }
    private val Activity.page: View get() = window.decorView

    private fun date(inDays: Int): String = Calendar.getInstance().let { c ->
        c.add(Calendar.DAY_OF_YEAR, inDays)
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    private fun next(inDays: Int, season: Int, episode: Int) = Episodes.Next(date(inDays), season, episode)

    private fun title(n: Int, name: String, kind: String, digital: String = "") = Pick(
        title = name, meta = "", overview = "", backdrop = "/sahip$n.jpg", reason = "", trailer = "", logo = "", imdb = 7.5, year = "2025",
        genres = listOf("Dram"), runtime = 100, kind = kind, id = 770_000 + n, imdbId = "tt7700$n", poster = "/afis$n.jpg", digital = digital
    )

    /** A series watched up to its 12th episode of the 10th season. */
    private fun series(n: Int, name: String) = title(n, name, "tv").also { p ->
        for (e in 11..12) { store.finish("tt7700$n:10:$e"); store.saveLast(p.key, "tt7700$n:10:$e") }
    }

    private fun film(n: Int, name: String, digital: String = "") = title(n, name, "movie", digital)

    private fun finished(p: Pick) = p.also { store.finish(it.imdbId); store.saveLast(it.key, it.imdbId) }

    private fun halfway(p: Pick) = p.also { store.save(it.imdbId, 40 * min, 100 * min); store.saveLastPlayed(it.key, it.imdbId, 40 * min) }

    /** In İzlediklerim, played [days] ago. */
    private fun played(vararg titles: Pair<Pick, Int>) = WatchHistory::class.java.getDeclaredMethod("write", List::class.java).apply { isAccessible = true }
        .invoke(WatchHistory(app), titles.map { (p, days) -> WatchHistory.Entry(p, System.currentTimeMillis() - days * day, 0L) })

    private fun prefix(key: String) = MediaPlaybackStore::class.java.getDeclaredMethod("prefix", String::class.java).apply { isAccessible = true }.invoke(store, key) as String

    private fun list(vararg rows: Pair<String, List<Pick>>, shows: List<Pair<Pick, Episodes.Next>> = emptyList()) {
        val o = JSONObject().put("date", date(0))
        for ((name, films) in rows) o.put(name, JSONArray(films.map { it.toJson() }))
        o.put("episodes", JSONArray(shows.map { (p, n) -> JSONObject().put("id", p.id).put("title", p.title).put("backdrop", p.backdrop)
            .put("next", JSONObject().put("date", n.date).put("season", n.season).put("episode", n.episode)) }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
    }

    private fun <T : Activity> open(page: Class<T>): Pair<ActivityController<T>, T> {
        val c = Robolectric.buildActivity(page)
        c.create().start().postCreate(null).resume()
        val a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        settle()
        return c to a
    }

    private fun close(c: ActivityController<*>) { c.get().finish(); c.pause().stop().destroy() }

    private fun clean() {
        for (file in listOf("launcher", MediaPlaybackStore.FILE_NAME, WatchHistory.FILE)) app.getSharedPreferences(file, 0).edit().clear().commit()
        SeasonWatch.remember(JSONObject())
        PageSaver.films = emptyList()
        SearchActivity.pool = emptyList()
    }

    @Before fun setUp() {
        // As on the TV: a remote, no touch.
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        clean()
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() {
        Net.onlyHosts = null
        clean()
    }

    /** The card of [name] in the calendar: its words, the date first. */
    private fun card(root: View, name: String): List<String>? =
        texts(root).firstOrNull { it.text.toString() == name && it.isShown && (it.parent as? ViewGroup)?.getChildAt(0)?.getTag(R.id.lexia_pick) != null }
            ?.let { said(it.parent as View) }

    @Test fun theCalendarKnowsTheSeriesWatchedAndWhatWasMissed() {
        // Watched in LeXia only: in no list of the day, nor in Listem.
        val coming = series(1, "İzlenen Dizi").also { Episodes.own(it.id, next(-3, 10, 12), next(4, 10, 13)) }
        val missed = series(2, "Kaçan Dizi").also { Episodes.own(it.id, next(-1, 10, 14), next(6, 10, 15)) }
        val begun = series(3, "Bu Akşamki Dizi").also {
            Episodes.own(it.id, next(-7, 10, 12), next(0, 10, 13))
            store.save("tt77003:10:13", 10 * min, 45 * min)
        }
        // Three new ones not opened: it is not told any more.
        val quiet = series(4, "Bırakılan Dizi").also { Episodes.own(it.id, next(-1, 10, 15), null) }
        SeasonWatch.remember(JSONObject().put("${quiet.id}", JSONObject().put("past", JSONArray(listOf("10:12", "10:13", "10:14")))))
        // "Diziyi bıraktım", though it is in Listem and in the day's list too.
        val dropped = series(9, "Bıraktığım Dizi").also { Episodes.own(it.id, next(-2, 10, 13), next(5, 10, 14)); store.letGo(it.key) }
        val listem = title(5, "Listedeki Dizi", "tv").also { Episodes.own(it.id, null, next(20, 1, 1)) }
        Prefs(app).watchlist = listOf(listem, dropped)
        played(coming to 3, missed to 8, begun to 0, quiet to 30, dropped to 9)
        val today = title(6, "Günün Dizisi", "tv")
        val seen = finished(film(7, "İzlenmiş Film", digital = date(-2)))
        list("digital" to listOf(seen, film(8, "Yeni Film", digital = date(-2))), shows = listOf(today to next(4, 3, 2), begun to next(0, 10, 13), dropped to next(5, 10, 14)))

        val (c, a) = open(CalendarActivity::class.java)
        val said = said(a.page)
        assertTrue("$said", card(a.page, "İzlenen Dizi")!!.last() == "S10 · B13  ·  İzliyorsun")
        assertTrue("$said", card(a.page, "Günün Dizisi")!!.last() == "3. sezon 2. bölüm")
        assertTrue("$said", card(a.page, "Listedeki Dizi")!!.last() == "S1 · B1  ·  Listem'de")
        assertTrue("yours first on its day: $said", said.indexOf("İzlenen Dizi") < said.indexOf("Günün Dizisi"))
        assertTrue("$said", texts(a.page).any { it.text.toString() == "2 bölüm seni bekliyor" && "Kaçan Dizi" in said(it.parent as View) })
        assertTrue("missed, before a film: $said", said.lastIndexOf("Kaçan Dizi") < said.indexOf("Yeni Film"))
        for (gone in listOf("Bu Akşamki Dizi", "Bırakılan Dizi", "Bıraktığım Dizi", "İzlenmiş Film")) assertTrue("$gone: $said", gone !in said)
        assertEquals(emptyList<String>(), cut(a.page).filter { "bölüm" in it || " · B" in it })

        // "Seninkiler": only these.
        texts(a.page).first { it.text.toString() == "Seninkiler" }.performClick()
        settle(5)
        val mine = said(a.page)
        assertTrue("$mine", "İzlenen Dizi" in mine && "Kaçan Dizi" in mine && "Listedeki Dizi" in mine && "Günün Dizisi" !in mine && "Yeni Film" !in mine)

        // Both watched from its page: gone when the calendar is back, the remote still on a card.
        fun cardOf(name: String) = (texts(a.page).first { it.text.toString() == name && (it.parent as? ViewGroup)?.getChildAt(0)?.getTag(R.id.lexia_pick) != null }.parent as ViewGroup)
        assertTrue(cardOf("Kaçan Dizi").getChildAt(0).requestFocus())
        c.pause()
        for (e in 13..14) { store.finish("tt77002:10:$e"); store.saveLast(missed.key, "tt77002:10:$e") }
        c.resume()
        settle()
        val back = said(a.page)
        assertTrue("$back", card(a.page, "Kaçan Dizi")!!.last() == "S10 · B15  ·  İzliyorsun")
        assertTrue("$back", back.none { "Kaçırdıkların" in it })
        assertTrue("the same series: ${a.currentFocus}", cardOf("Kaçan Dizi").getChildAt(0).isFocused)
        close(c)
    }

    @Test fun theWeekendPageHasEverythingLeftHalfWay() {
        val own = halfway(film(11, "Listede Olmayan Film"))
        val listed = halfway(film(12, "Günün Yarım Filmi"))
        val off = halfway(film(13, "Çıkarılan Film"))
        val old = halfway(film(14, "Unutulan Film"))
        val series = series(15, "Süren Dizi").also { store.saveSeasons(it.key, mapOf(10 to 20)) }
        // Left two months ago: "Eskiler", not for this weekend.
        app.getSharedPreferences(MediaPlaybackStore.FILE_NAME, 0).let { sp ->
            val at = store.updatedAt(old.imdbId) - 60 * day
            sp.edit().putLong(sp.all.keys.first { it.endsWith("_updated") && it.startsWith(prefix(old.imdbId)) }, at).commit()
        }
        played(own to 1, listed to 2, off to 3, series to 1, old to 60)
        Prefs(app).contOff = mapOf(off.key to System.currentTimeMillis())
        // One season each: told to its end, and cancelled half way.
        fun short(n: Int, name: String, canceled: Boolean) =
            Pick.from(title(n, name, "tv").toJson().put("seasons", 1).put("ended", true).put("canceled", canceled))
        list("picks" to listOf(listed, off, film(16, "Yeni Film"), short(17, "Biten Dizi", false), short(18, "İptal Edilen Dizi", true)))
        val (c, a) = open(WeekendActivity::class.java)
        val sections = WeekendActivity::class.java.getDeclaredField("sections").apply { isAccessible = true }.get(a) as List<*>
        fun field(o: Any, name: String) = o.javaClass.getDeclaredField(name).apply { isAccessible = true }.get(o)
        val left = sections.firstOrNull { field(it!!, "label") == "YARIM KALANLAR" }?.let { field(it, "items") as List<*> }.orEmpty()
            .map { (field(it!!, "film") as Pick).title to field(it, "line") }
        assertEquals(setOf("Listede Olmayan Film" to "Yarım kaldı  ·  %40 izlendi", "Günün Yarım Filmi" to "Yarım kaldı  ·  %40 izlendi",
            "Süren Dizi" to "Sıradaki  ·  S10 · B13"), left.toSet())
        val whole = sections.firstOrNull { field(it!!, "label") == "BU HAFTA SONU BİTİR" }?.let { field(it, "items") as List<*> }.orEmpty()
        assertEquals(listOf("Biten Dizi"), whole.map { (field(it!!, "film") as Pick).title })
        close(c)
    }

    @Test fun searchAndTheWallSayWhatWasWatched() {
        val seen = finished(film(21, "Biten Film"))
        val byHand = film(22, "İzledim Denen Film")
        Prefs(app).watched = setOf(byHand.key)
        val half = halfway(film(23, "Yarım Film"))
        val new = film(24, "Yeni Film")
        SearchActivity.pool = listOf(seen, byHand, half, new)
        val (c, a) = open(SearchActivity::class.java)
        assertEquals(2, said(a.page).count { it == "İzledin" })
        // Finished from its page: the mark is there when the page is back.
        c.pause()
        finished(half)
        c.resume()
        settle(3)
        assertEquals(3, said(a.page).count { it == "İzledin" })
        close(c)

        val going = series(25, "Süren Dizi").also { store.saveSeasons(it.key, mapOf(10 to 20)) }
        list("picks" to listOf(seen, byHand, new), "top10tv" to listOf(going))
        val (c2, wall) = open(PosterWallActivity::class.java)
        assertEquals("${said(wall.page)}", 2, said(wall.page).count { it == "İzledin" })
        c2.pause()
        finished(new)
        c2.resume()
        settle(3)
        assertEquals(3, said(wall.page).count { it == "İzledin" })
        texts(wall.page).first { it.text.toString() == "Diziler" }.performClick()
        settle(5)
        assertTrue("${said(wall.page)}", "Sırada  S10 · B13" in said(wall.page))
        close(c2)
    }

    @Test fun exploreSaysWhatWasWatched() {
        val seen = finished(film(31, "Biten Film"))
        val films = listOf(seen) + (32..42).map { film(it, "Film $it") }
        list("picks" to films, "top10" to films.take(10), "platforms" to films)
        val (c, a) = open(ExploreActivity::class.java)
        settle(30)
        assertTrue("${said(a.page)}", said(a.page).any { it == "İzledin" })
        close(c)
    }

    /** "KAÇIRMA" over a film watched to its end. */
    @Test fun theScreensaverLeavesOutWhatWasWatched() {
        val seen = finished(film(51, "Biten Film"))
        val byHand = film(52, "İzledim Denen Film")
        Prefs(app).watched = setOf(byHand.key)
        Prefs(app).saverContent = "mix"
        val half = halfway(film(53, "Yarım Film"))
        val new = film(54, "Yeni Film")
        val over = series(55, "Biten Dizi").also { store.saveSeasons(it.key, mapOf(10 to 12)) }
        // Not liked: never suggested again, here neither (27 Aralık).
        val not = film(56, "Beğenilmeyen Film")
        Prefs(app).disliked = mapOf(not.key to not.genres)
        val all = listOf(seen, byHand, half, new, not)
        val home = Robolectric.buildActivity(MainActivity::class.java).create().get()
        settle(5)
        fun set(name: String, v: Any) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(home, v)
        set("cinema", all)
        set("top10tv", listOf(over))
        set("genrePools", listOf("Dram" to all))
        @Suppress("UNCHECKED_CAST")
        val films = MainActivity::class.java.getDeclaredMethod("saverFilms").apply { isAccessible = true }.invoke(home) as List<Pick>
        assertEquals(setOf("Yarım Film", "Yeni Film"), films.map { it.title }.toSet())
        home.finish()

        // Over another page: a film finished since the home screen was left.
        PageSaver.films = all
        val (c, saver) = open(SaverActivity::class.java)
        @Suppress("UNCHECKED_CAST")
        val shown = SaverActivity::class.java.getDeclaredField("films").apply { isAccessible = true }.get(saver) as List<Pick>
        assertEquals(setOf("Yarım Film", "Yeni Film"), shown.map { it.title }.toSet())
        close(c)
        // All watched: they come as before, not a black screen.
        PageSaver.films = listOf(seen, byHand)
        val (c2, last) = open(SaverActivity::class.java)
        assertEquals(2, (SaverActivity::class.java.getDeclaredField("films").apply { isAccessible = true }.get(last) as List<*>).size)
        close(c2)
    }

    /** "Benzer filmler" on the film page, and "Platformlarda yeni" (kullanıcı, 23 Aralık: "bu 4 fikri de yap"). */
    @Test fun similarFilmsAndPlatformsSayWhatWasWatched() {
        val seen = finished(film(61, "Biten Film"))
        val half = halfway(film(62, "Yarım Film"))
        val going = series(63, "Süren Dizi").also { store.saveSeasons(it.key, mapOf(10 to 20)) }
        val new = film(64, "Yeni Film")
        val page = Pick.from(film(60, "Açılan Film").toJson().put("similar", JSONArray(listOf(seen, half, going, new).map { it.toJson() })))
        val c = Robolectric.buildActivity(DetailActivity::class.java, android.content.Intent(app, DetailActivity::class.java)
            .putExtra("film", page.toJson().toString()).putExtra("full", true))
        c.create().start().postCreate(null).resume()
        val a = c.get()
        settle(30)
        fun marks(name: String) = generateSequence(views(a.page).filterIsInstance<TextView>().first { it.text.toString() == name } as View) { it.parent as? View }
            .drop(1).first().let { card -> views(card).filterIsInstance<TextView>().map { it.text.toString() } }
        assertTrue("${marks("Biten Film")}", "İzledin" in marks("Biten Film"))
        assertTrue("${marks("Süren Dizi")}", "Sırada  S10 · B13" in marks("Süren Dizi"))
        assertTrue("${marks("Yarım Film")}", "İzledin" !in marks("Yarım Film"))
        assertTrue("${marks("Yeni Film")}", "İzledin" !in marks("Yeni Film"))
        // Finished meanwhile: said when the page is back, once.
        c.pause()
        finished(half)
        c.resume()
        settle(20)
        assertEquals(1, marks("Yarım Film").count { it == "İzledin" })
        assertEquals(1, marks("Biten Film").count { it == "İzledin" })
        c.pause()
        store.unfinish(seen.imdbId)
        c.resume()
        settle(20)
        assertTrue("${marks("Biten Film")}", "İzledin" !in marks("Biten Film"))
        close(c)

        fun on(p: Pick) = p.toJson().put("provider", "Netflix").put("added", date(-2))
        finished(seen)
        val o = JSONObject().put("date", date(0)).put("platforms", JSONArray(listOf(seen, going, new).map { on(it) }))
        PickFile.file(app).writeText(o.toString())
        PickFile.file(app).setLastModified(System.currentTimeMillis() + 5_000)
        PickFile.wrote(app, o)
        val (c2, platforms) = open(PlatformMonthActivity::class.java)
        settle(20)
        assertEquals("${said(platforms.page)}", 1, said(platforms.page).count { it == "İzledin" })
        assertTrue("${said(platforms.page)}", said(platforms.page).any { "S10 · B13" in it })
        assertEquals(emptyList<String>(), cut(platforms.page).filter { "B13" in it || "İzledin" in it })
        c2.pause()
        finished(new)
        c2.resume()
        settle(10)
        assertEquals(2, said(platforms.page).count { it == "İzledin" })
        close(c2)
    }

    /** Keşfet › Rastgele, series: one watched to its last episode is not offered. */
    @Test fun theDiceLeavesOutASeriesAllWatched() {
        val over = series(71, "Biten Dizi").also { store.saveSeasons(it.key, mapOf(10 to 12)) }
        val byHand = title(72, "İzledim Denen Dizi", "tv")
        Prefs(app).watched = setOf(byHand.key)
        val going = series(73, "Süren Dizi").also { store.saveSeasons(it.key, mapOf(10 to 20)) }
        val new = title(74, "Yeni Dizi", "tv")
        val a = Robolectric.buildActivity(Activity::class.java).create().get()
        fun offered() = shadowOf(a).nextStartedActivity?.getStringExtra("film")?.let { Pick.from(JSONObject(it)).title }
        val given = HashSet<String?>()
        Surprise.start(a, listOf(over, byHand, going, new), "Keşfet seçimlerine göre")
        given.add(offered())
        repeat(12) { Surprise.next(a); given.add(offered()) }
        assertEquals(setOf<String?>("Süren Dizi", "Yeni Dizi"), given)
        // LeXia opened anew: the one offered last does not come first again (27 Aralık).
        val both = listOf(title(75, "Bir", "tv"), title(76, "İki", "tv"))
        // What was offered is written behind the page: until all of it is.
        fun written() { for (p in both + listOf(going, new)) while (Perf.busy("offered-${p.key}")) Thread.sleep(5) }
        repeat(4) {
            written()
            Prefs(app).diceSeen = ""
            Surprise.start(a, both, "")
            val first = offered()
            written()
            Surprise.start(a, both, "")
            assertEquals(setOf<String?>("Bir", "İki"), setOf(first, offered()))
        }
        written()
        // All of them watched: nothing opens.
        Surprise.start(a, listOf(over, byHand), "Keşfet seçimlerine göre")
        assertEquals(null, offered())
        a.finish()
    }

    /** "Vizyonda: …" of a film watched already (a reminder put weeks before). */
    @Test fun aReminderEndsWhenTheFilmIsWatched() {
        fun today(n: Int, name: String) = Pick.from(film(n, name).toJson().put("release", date(0)).put("imdb_id", "tt77000$n"))
        val seen = finished(today(81, "Biten Film"))
        val new = today(82, "Yeni Film")
        Prefs(app).reminders = listOf(seen, new)
        val home = Robolectric.buildActivity(MainActivity::class.java).create().get()
        settle(5)
        fun call(name: String): Any? = MainActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(home)
        fun told() = (call("notices") as List<*>).map { n -> n!!.javaClass.getDeclaredField("title").apply { isAccessible = true }.get(n) as String }
        assertTrue("${told()}", told().any { "Yeni Film" in it } && told().none { "Biten Film" in it })
        call("refreshReminder")
        val pill = MainActivity::class.java.getDeclaredField("remindPill").apply { isAccessible = true }.get(home) as TextView
        assertEquals("Bugün vizyonda: Yeni Film", pill.text.toString())
        // Kept, not deleted: the mark taken back, it is told again.
        assertEquals(2, Prefs(app).reminders.size)
        home.finish()
    }

    /** "Diziyi bıraktım" beside the others on the series' page: with the longest words on "İzle" the row still fits. */
    @Test fun theSeriesPageHasRoomForItsButtons() {
        val p = Pick.from(series(95, "Uzun Süren Dizi").toJson().put("trailer", "aaaaaaaaaaa"))
        store.save("tt770095:10:12", 20 * min, 45 * min)
        val intent = android.content.Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true)
        val c = Robolectric.buildActivity(DetailActivity::class.java, intent)
        c.create().start().postCreate(null).resume()
        val a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        settle()
        val left = DetailActivity::class.java.getDeclaredField("leftBtn").apply { isAccessible = true }.get(a) as View
        val row = left.parent as ViewGroup
        val buttons = (0 until row.childCount).map { row.getChildAt(it) }.filter { it.visibility == View.VISIBLE }
        val at = IntArray(2).also { left.getLocationOnScreen(it) }
        val screen = a.resources.displayMetrics.widthPixels
        assertTrue("${at[0] + left.width} / $screen", left.width > 0 && at[0] + left.width < screen - screen / 40)
        assertEquals(emptyList<String>(), cut(row))
        close(c)
    }

    /** "Bana önerme" on a film left half way: out of "Yarım kalanlar" too, and ▶ on the remote is "İzle" (27 Aralık). */
    @Test fun notWantedIsNotWaiting_andThePlayKeyPlays() {
        val half = halfway(film(91, "Yarım Film"))
        played(half to 1)
        fun going() = WatchHistory(app).going(store, Prefs(app).contOff).map { it.first.key }
        assertEquals(listOf(half.key), going())
        val c = Robolectric.buildActivity(DetailActivity::class.java, android.content.Intent(app, DetailActivity::class.java)
            .putExtra("film", half.toJson().toString()).putExtra("full", true))
        c.create().start().postCreate(null).resume()
        val a = c.get()
        settle(20)
        val not = DetailActivity::class.java.getDeclaredMethod("toggleNot").apply { isAccessible = true }
        not.invoke(a)
        assertEquals(emptyList<String>(), going())
        assertTrue(half.key in Prefs(app).disliked)
        not.invoke(a)
        assertEquals(listOf(half.key), going())
        while (shadowOf(a).nextStartedActivity != null) Unit
        a.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
        settle(5)
        assertEquals(MediaSourcePickerActivity::class.java.name, shadowOf(a).nextStartedActivity?.component?.className)
        close(c)
    }

    @Test fun thePlayKeyOnTheHomeScreen() {
        val films = (92..95).map { film(it, "Film $it") }
        list("picks" to films)
        val (c, home) = open(MainActivity::class.java)
        settle(30)
        while (shadowOf(home).nextStartedActivity != null) Unit
        home.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_MEDIA_PLAY))
        settle(5)
        assertEquals(MediaSourcePickerActivity::class.java.name, shadowOf(home).nextStartedActivity?.component?.className)
        close(c)
    }
}
