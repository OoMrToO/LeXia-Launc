package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.text.Layout
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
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
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** Dizi hafızası on the pages: the bell's "DİZİLERİN", "Yarım kalanlar" and Kütüphanem › Diziler, every word whole. */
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
        SeasonWatch.remember(JSONObject())
    }

    /** The home screen open; its own film list is read by now, and no other comes. */
    private fun home(): Pair<ActivityController<MainActivity>, MainActivity> {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val home = Robolectric.buildActivity(MainActivity::class.java)
        home.create().start().postCreate(null).resume()
        val a = home.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        for (i in 1..30) { Thread.sleep(50); idle(50) }
        return home to a
    }

    private fun MainActivity.view(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as View
    private fun MainActivity.call(name: String) = MainActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(this)
    private fun words(root: View) = views(root).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotBlank() }
    private fun cut(texts: List<TextView>) =
        texts.filter { t -> t.layout?.let { l -> (0 until l.lineCount).any { l.getEllipsisCount(it) > 0 } } == true }.map { it.text.toString() }

    /** What a page cuts off [v] once it has grown by [lift] under the remote: nothing up to the page itself. */
    private fun cutOff(v: View, lift: Float, page: View): List<String> {
        val dx = v.width * (lift - 1) / 2
        val dy = v.height * (lift - 1) / 2
        var l = v.left - dx; var t = v.top - dy; var r = v.right + dx; var b = v.bottom + dy
        val out = ArrayList<String>()
        var p = v.parent as? ViewGroup
        while (p != null && p !== page) {
            val pads = p.clipToPadding && (p.paddingLeft or p.paddingTop or p.paddingRight or p.paddingBottom) != 0
            if (pads && (l < p.paddingLeft || t < p.paddingTop || r > p.width - p.paddingRight || b > p.height - p.paddingBottom))
                out += "${p.javaClass.simpleName} at its room: $l..$r of ${p.paddingLeft}..${p.width - p.paddingRight}"
            if ((p.parent as? ViewGroup)?.clipChildren == true && (l < 0 || t < 0 || r > p.width || b > p.height))
                out += "${p.javaClass.simpleName} at its edge: $l..$r of 0..${p.width}"
            l += p.left; r += p.left; t += p.top; b += p.top
            p = p.parent as? ViewGroup
        }
        return out
    }

    private fun until(what: () -> Boolean) { for (i in 1..200) { if (what()) return; Thread.sleep(25); idle(25) } }

    private fun rowOf(root: View, name: String) =
        generateSequence(words(root).first { it.text.toString() == name } as View) { it.parent as? View }.first { it.isFocusable }

    /** The chosen row's white plate was cut at both ends, and its line ended in "n…" (25 Aralık). */
    @Test fun theBoxesAtTheTopAreWholeAndTrue() {
        val (home, a) = home()
        a.call("openNotices")
        until { words(a.view("menu")).any { it.text.startsWith("Bu hafta") || it.text.startsWith("Bugün") || it.text.startsWith("Vizyonda") } }
        idle(1_500)
        val bell = a.view("menu")
        for (name in listOf("Takvim", "Hafta sonu", "Platformlar")) assertEquals(name, emptyList<String>(), cutOff(rowOf(bell, name), 1.08f, bell))
        assertEquals(emptyList<String>(), cut(words(bell)))
        a.finish()
        home.pause().stop().destroy()
    }

    /** In İzlediklerim, played [days] ago. */
    private fun played(vararg titles: Pair<Pick, Int>) = WatchHistory::class.java.getDeclaredMethod("write", List::class.java).apply { isAccessible = true }
        .invoke(WatchHistory(app), titles.map { (p, days) -> WatchHistory.Entry(p, System.currentTimeMillis() - days * day, 0L) })

    @Test fun aCardForEachSeriesWithEveryWordWhole() {
        val out = series(1, "Çıkan Dizi").also { Episodes.own(it.id, next(-1, 10, 13), next(6, 10, 14)) }
        val piled = series(2, "Biriken Dizi").also { Episodes.own(it.id, next(-1, 10, 14), next(6, 10, 15)) }
        val tonight = series(3, "Bugünkü Dizi").also { Episodes.own(it.id, next(-7, 10, 12), next(0, 10, 13)) }
        val trailer = series(4, "Fragmanlı Dizi").also { Episodes.own(it.id, next(-2, 10, 12), next(5, 10, 13)) }
        val season = series(5, "Yeni Sezonlu").also {
            store.saveSeasons(it.key, mapOf(10 to 12, 11 to 1))
            Episodes.own(it.id, next(-1, 11, 1), next(6, 11, 2))
        }
        Prefs(app).watchlist = listOf(out, piled, tonight, trailer, season)

        val (home, a) = home()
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
        assertEquals(emptyList<String>(), cut(texts).filter { "bölüm" in it })
        // Whichever day of the week it is.
        val kicker = texts.first { "10. sezon 13. bölüm  ·  " in it.text }
        val room = 552 - 2 * 26
        for (d in listOf("Pazartesi", "Çarşamba", "Perşembe", "Cumartesi", "28 Haz"))
            assertTrue(d, Layout.getDesiredWidth("10. sezon 13. bölüm  ·  $d", kicker.paint) <= room)
        a.finish()
        home.pause().stop().destroy()
    }

    /** "Yeni bölüm çıkınca dizi Yarım kalanlar'ın başına gelsin", "Bunu başka yerde izledim" (kullanıcı, 23 Aralık). */
    @Test fun aNewEpisodeIsFirstInTheRowAndGoesWhenWatchedElsewhere() {
        val poster = "/afis.jpg"
        fun shown(n: Int, name: String) = series(n, name).let { Pick.from(it.toJson().put("poster", poster)) }
        // Left six weeks ago up to date: its new episode brings it back, not among "Eskiler".
        val back = shown(11, "Geri Gelen Dizi")
        store.saveSeasons(back.key, mapOf(10 to 12))
        Episodes.own(back.id, next(-1, 10, 13), next(6, 10, 14))
        // Watched up to date and nothing new; one being watched; one let to pile up.
        val done = shown(12, "Güncel Dizi")
        store.saveSeasons(done.key, mapOf(10 to 12))
        Episodes.own(done.id, next(-3, 10, 12), next(4, 10, 13))
        val going = shown(13, "Süren Dizi")
        store.saveSeasons(going.key, mapOf(10 to 20))
        val piling = shown(14, "Biriken Dizi")
        store.saveSeasons(piling.key, mapOf(10 to 12))
        Episodes.own(piling.id, next(-1, 10, 13), null)
        Prefs(app).batchSeries = setOf(piling.key)
        played(going to 0, piling to 2, done to 3, back to 42)
        // As it was played last: its badge stands beside the line.
        SourceMemory(app).playedFrom("tt550011:10:12", MediaStream("Site", "Site 1080p Türkçe Dublaj", "", "https://ornek.invalid/a.mp4", emptyMap(), emptyList()))

        val (home, a) = home()
        val row = a.view("contRow") as LinearLayout
        fun names() = (0 until row.childCount).flatMap { words(row.getChildAt(it)) }.map { it.text.toString() }
        val first = words(row.getChildAt(0))
        assertEquals("Geri Gelen Dizi", first.first().text.toString())
        assertTrue("${names()}", first.any { it.text.toString() == "YENİ BÖLÜM  ·  10. Sezon 13. Bölüm" })
        assertEquals(emptyList<String>(), cut(first))
        assertTrue("${names()}", "Süren Dizi" in names() && "Güncel Dizi" !in names() && "Eskiler" !in names())
        assertEquals("it piles up in silence", 1, names().count { "YENİ" in it })
        assertTrue("Sıradaki  ·  10. Sezon 13. Bölüm" in names())

        // Its card in the bell: a long press, and it was watched on its channel.
        a.call("openNotices")
        idle(1_500)
        val bell = a.view("menu")
        assertTrue(words(bell).any { it.text.startsWith("Listeme ekle, fragman ve gizle için") })
        assertEquals(emptyList<String>(), cut(words(bell)).filter { "basılı tut" in it })
        generateSequence(words(bell).first { it.text.toString() == "Geri Gelen Dizi" } as View) { it.parent as? View }.first { it.isLongClickable }.performLongClick()
        idle(400)
        val rows = words(ShadowDialog.getLatestDialog()!!.window!!.decorView)
        assertTrue("${rows.map { it.text }}", rows.any { it.text.toString() == "10. sezon 13. bölüm izlenmiş sayılır" })
        assertTrue(rows.none { it.text.startsWith("Hepsini") })
        generateSequence(rows.first { it.text.toString() == "Bunu başka yerde izledim" } as View) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
        until { words(bell).any { "10. sezon 14. bölüm" in it.text } }
        // The card is the next episode's day now; the home screen's row has let it go; the record knows it.
        assertTrue("${words(bell).map { it.text }}", words(bell).any { "10. sezon 14. bölüm" in it.text })
        assertTrue(store.isFinished("tt550011:10:13"))
        for (i in 1..20) { Thread.sleep(30); idle(30) }
        assertTrue("${names()}", "Geri Gelen Dizi" !in names() && "Süren Dizi" in names())
        assertEquals(1, WatchHistory(app).finishes().count { it.mediaKey == "tt550011:10:13" })
        a.finish()
        home.pause().stop().destroy()
        Prefs(app).batchSeries = emptySet()
    }

    /** Kütüphanem › Diziler: where the owner is in each, whole under its card. */
    @Test fun theLibrarySaysWhereEachSeriesIs() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val upToDate = series(21, "Güncel Dizi").also { Episodes.own(it.id, next(-3, 10, 12), next(1, 10, 13)) }
        val behind = series(22, "Geride Kalan").also { Episodes.own(it.id, next(-1, 10, 14), null) }
        val quiet = series(23, "Susan Dizi").also { Episodes.own(it.id, next(-1, 10, 15), null) }
        SeasonWatch.remember(JSONObject().put("${quiet.id}", JSONObject().put("past", JSONArray(listOf("10:12", "10:13", "10:14")))))
        val old = series(24, "Eski Dizi")
        played(upToDate to 1, behind to 2, quiet to 3, old to 400)
        val page = Robolectric.buildActivity(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", "series"))
        page.create().start().postCreate(null).resume()
        val a = page.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        for (i in 1..20) { Thread.sleep(40); idle(40) }
        val texts = words(a.window.decorView)
        val said = texts.map { it.text.toString() }
        for (line in listOf("Güncelsin  ·  yeni bölüm yarın", "2 bölüm geridesin", "3 bölümdür açmadın, haber vermiyorum"))
            assertEquals("$line: $said", 1, said.count { it == line })
        assertEquals(emptyList<String>(), cut(texts).filter { "geride" in it || "haber" in it || "Güncel" in it })
        a.finish()
        page.pause().stop().destroy()
    }

    /** "Diziyi bıraktım" on its card in the bell and in "Yarım kalanlar"; a second round is said there (kullanıcı, 23 Aralık). */
    @Test fun aSeriesLetGoOfLeavesTheBellAndTheRow() {
        fun shown(n: Int, name: String) = series(n, name).let { Pick.from(it.toJson().put("poster", "/afis.jpg")) }
        val dropped = shown(31, "Bırakılacak Dizi").also { store.saveSeasons(it.key, mapOf(10 to 12)); Episodes.own(it.id, next(-1, 10, 13), next(6, 10, 14)) }
        val other = shown(32, "Öbür Dizi").also { store.saveSeasons(it.key, mapOf(10 to 20)) }
        val again = shown(33, "Baştan İzlenen Dizi").also { p ->
            store.saveSeasons(p.key, mapOf(10 to 12))
            store.save("tt550033:10:11", 20 * 60_000L, 45 * 60_000L)
            store.saveLastPlayed(p.key, "tt550033:10:11", 20 * 60_000L)
        }
        played(again to 0, other to 1, dropped to 2)
        val (home, a) = home()
        val row = a.view("contRow") as LinearLayout
        fun names() = (0 until row.childCount).flatMap { words(row.getChildAt(it)) }.map { it.text.toString() }
        assertTrue("${names()}", "Yeniden izliyorsun  ·  10. Sezon 11. Bölüm" in names())
        assertEquals(emptyList<String>(), cut((0 until row.childCount).flatMap { words(row.getChildAt(it)) }).filter { "Yeniden" in it })
        assertTrue("${names()}", "Bırakılacak Dizi" in names())

        fun press(root: View, text: String) =
            generateSequence(words(root).first { it.text.toString() == text } as View) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
        a.call("openNotices")
        idle(1_500)
        val bell = a.view("menu")
        generateSequence(words(bell).first { it.text.toString() == "Bırakılacak Dizi" } as View) { it.parent as? View }.first { it.isLongClickable }.performLongClick()
        idle(400)
        press(ShadowDialog.getLatestDialog()!!.window!!.decorView, "Diziyi bıraktım")
        idle(400)
        assertTrue(store.isLeft(dropped.key))
        for (i in 1..20) { Thread.sleep(30); idle(30) }
        assertTrue("${names()}", "Bırakılacak Dizi" !in names() && "Öbür Dizi" in names())
        assertTrue("${words(bell).map { it.text }}", words(bell).none { it.text.toString() == "Bırakılacak Dizi" })

        // In the row: OK held down on its card, once the bell is closed.
        MainActivity::class.java.getDeclaredMethod("closeMenu", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, true)
        idle(1_000)
        val card = (0 until row.childCount).map { row.getChildAt(it) }.first { c -> words(c).any { it.text.toString() == "Öbür Dizi" } }
        views(card).first { it.isLongClickable }.performLongClick()
        idle(600)
        press(a.view("menu"), "Diziyi bıraktım")
        for (i in 1..20) { Thread.sleep(30); idle(30) }
        assertTrue(store.isLeft(other.key))
        assertTrue("${names()}", "Öbür Dizi" !in names() && "Baştan İzlenen Dizi" in names())
        a.finish()
        home.pause().stop().destroy()
    }
}
