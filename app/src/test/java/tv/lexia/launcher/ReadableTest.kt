package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowDialog
import java.io.File
import java.time.Duration

/**
 * Every word can be read, on every page, with the remote on each thing in turn (31 Aralık, TV: the chosen line of
 * Ayarlar was dark on dark, its white plate stood behind a pane that had become solid). What is measured is the
 * drawn picture, not the colours the views were given: what lies behind the word as it comes out on the screen.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ReadableTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val found = LinkedHashSet<String>()
    private var looked = 0
    /** Every word that was on the screen. */
    private val read = HashSet<String>()

    private fun film(title: String, id: Int, kind: String = "movie", provider: String = "Netflix") = Pick(
        title = title, meta = "", overview = "Uzak bir gezegende geçen, kum ve güç üzerine destansı bir hikâye.", backdrop = "/b$id.jpg",
        reason = "", trailer = "abcdefghijk", logo = "", imdb = 7.8, year = "2026", genres = listOf("Dram", "Macera"), runtime = 130,
        poster = "/p$id.jpg", kind = kind, id = 2_000_000_000 + id, provider = provider, tagline = "Bir slogan.", where = listOf(provider)
    )
    private val films by lazy { listOf(film("Kum Gezegeni", 1), film("Atom", 2), film("Tetikçi", 3), film("Pembe", 4, provider = "Disney Plus"), film("Örümcek", 5), film("Kimya", 6, "tv"), film("Kasaba", 7, "tv")) }

    @Before fun ready() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        android.view.Choreographer.getInstance()
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        fun arr(list: List<Pick>) = JSONArray().apply { list.forEach { put(it.toJson()) } }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", arr(films)).put("platforms", arr(films.take(4))).put("top10", arr(films.take(4))).toString())
        Prefs(app).run { setupDone = true; heroTrailer = false; cardTrailer = false; weather = false; saverMin = 0; watchlist = films.take(3) }
        MediaPlaybackStore(app).run { save("tt1", 40 * 60_000L, 120 * 60_000L); saveLast(films[1].key, "tt1") }
        WatchHistory(app).played(films[1])
        SearchActivity.pool = films
    }

    @After fun back() {
        DetailActivity.episodeSource = null
        DetailActivity.factsSource = null
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
        PlayerStores.forget()
    }

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(50) }
    }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun alpha(v: View): Float = generateSequence(v) { it.parent as? View }.fold(1f) { a, x -> a * x.alpha }
    private fun light(c: Int) = Color.luminance(c)
    private fun apart(a: Double, b: Double) = (maxOf(a, b) + 0.05) / (minOf(a, b) + 0.05)

    /** Over the page a panel at its side: its words alone, the page behind it is blurred on purpose. */
    private fun words(root: View): View = generateSequence(root.findFocus()) { it.parent as? View }.lastOrNull { it.height >= root.height && it.width < root.width * 0.7f } ?: root

    /** At the end of a row that goes on past the screen, where its cards fade away on purpose. */
    private fun fading(t: View): Boolean {
        val row = generateSequence(t.parent) { it.parent }.firstOrNull { it is android.widget.HorizontalScrollView } as? View ?: return false
        val all = Rect(); val own = IntArray(2)
        row.getGlobalVisibleRect(all); t.getLocationInWindow(own)
        val edge = t.rootView.width / 12
        return own[0] < all.left + edge || own[0] + t.width * t.scaleX > all.right - edge
    }

    /** The words of [root] that do not stand out from what is drawn behind them. */
    private fun look(page: String, root: View) {
        val w = root.width; val h = root.height
        if (w <= 0 || h <= 0) return
        looked++
        val before = found.size
        val picture = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        // Drawn by software (the TV does not), a row's cut moves along with its scrolling and hides half of the row.
        val cut = views(root).filterIsInstance<GlideRow>().map { it to it.clipBounds }
        cut.forEach { it.first.clipBounds = null }
        root.draw(Canvas(picture))
        cut.forEach { it.first.clipBounds = it.second }
        val on = root.findFocus()?.let { f -> views(f).filterIsInstance<TextView>().firstOrNull { it.text.isNotBlank() }?.text }
        val opening = root.findFocus()?.takeIf { it.getTag(R.id.lexia_pick) is Pick }
        for (t in views(words(root)).filterIsInstance<TextView>()) {
            if (t.text.isBlank() || !t.isShown || t.layout == null) continue
            val a = alpha(t) * Color.alpha(t.currentTextColor) / 255f
            // On its way in or out.
            if (a < 0.12f) continue
            // Dimmed on purpose: the film's words while the remote is in the rows under them (a quarter, DetailActivity.onRowFocus).
            if (alpha(t) < 0.3f) continue
            val seen = Rect()
            if (!t.getGlobalVisibleRect(seen) || seen.width() < 12 || seen.height() < 12) continue
            if (fading(t)) continue
            read += t.text.toString()
            // The poster under the remote opens over its own card ([OpenPoster]).
            if (opening != null && generateSequence(t.parent) { it.parent }.any { it === opening }) continue
            // Going by under the film page's strip with the film's name: gone there on purpose (DetailActivity.stickyTitle).
            if (under(strip?.invoke(), t, seen)) continue
            // Only half on the screen: scrolled away.
            if (seen.height() < t.height * t.scaleY * 0.6f) continue
            // The words themselves, not the empty rest of their box.
            val lines = t.layout
            val left = (0 until lines.lineCount).minOf { lines.getLineLeft(it) }
            val right = (0 until lines.lineCount).maxOf { lines.getLineRight(it) }
            val x0 = seen.left + ((t.totalPaddingLeft + left) * t.scaleX).toInt()
            val x1 = minOf(seen.right, seen.left + ((t.totalPaddingLeft + right) * t.scaleX).toInt())
            if (x1 - x0 < 6) continue
            val all = ArrayList<Double>()
            for (y in seen.top until minOf(h, seen.bottom) step 2) for (x in maxOf(0, x0) until minOf(w, x1) step 2) all += light(picture.getPixel(x, y)).toDouble()
            if (all.size < 20) continue
            all.sort()
            val behind = all[all.size / 2]
            // What stands out most from it: the strokes.
            val out = maxOf(apart(all[(all.size * 0.02).toInt()], behind), apart(all[(all.size * 0.98).toInt()], behind))
            if (out < LEAST) found += "$page [kumanda: $on]: \"${t.text.toString().replace('\n', ' ').take(40)}\" ${"%.2f".format(out)}"
        }
        System.getenv("READABLE_SHOT")?.takeIf { it.isNotEmpty() && found.size > before }?.let { d -> File(d, "$looked.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 100, it) }; println("READABLE resim $looked $page [$on]") }
        last?.recycle()
        last = picture
    }

    /** The film page's strip, while a film page is walked. */
    private var strip: (() -> View?)? = null
    private fun under(s: View?, t: View, seen: Rect): Boolean {
        val r = Rect()
        if (s == null || alpha(s) < 0.9f || !s.getGlobalVisibleRect(r) || generateSequence(t) { it.parent as? View }.any { it === s }) return false
        return seen.top < r.bottom - 2
    }

    private var last: Bitmap? = null
    private val dull = LinkedHashSet<String>()

    /** What the remote has come to shows it, and stands on the screen ([was]: the picture before it came). */
    private fun answers(page: String, v: View, was: Bitmap?, had: View?, before: Rect) {
        val now = last ?: return
        val name = views(v).filterIsInstance<TextView>().firstOrNull { it.text.isNotBlank() }?.text ?: v.contentDescription ?: v.tag ?: v.javaClass.simpleName
        val seen = Rect()
        val shown = v.getGlobalVisibleRect(seen)
        if (!shown || seen.width() * seen.height() < v.width * v.height * v.scaleX * v.scaleY * 0.55f) { dull += "$page: \"$name\" ekranda değil $seen"; return }
        if (had === v || was == null || was.width != now.width || was.height != now.height) return
        var all = 0; var other = 0
        // Against how it looked where it stood then: a list scrolls the chosen one to the same place every time.
        val dx = before.left - seen.left; val dy = before.top - seen.top
        for (y in maxOf(0, seen.top - 6) until minOf(now.height, seen.bottom + 6) step 2) for (x in maxOf(0, seen.left - 6) until minOf(now.width, seen.right + 6) step 2) {
            if (x + dx !in 0 until was.width || y + dy !in 0 until was.height) continue
            val a = was.getPixel(x + dx, y + dy); val b = now.getPixel(x, y)
            all++
            if (maxOf(Math.abs(Color.red(a) - Color.red(b)), Math.abs(Color.green(a) - Color.green(b)), Math.abs(Color.blue(a) - Color.blue(b))) > 24) other++
        }
        // (A box to write in shows it on the box around it.)
        if (v !is android.widget.EditText && all > 0 && other < all * 0.01) dull += "$page: \"$name\" kumandaya tepki vermiyor (binde ${other * 1000 / all}) $before -> $seen"
            .also { System.getenv("READABLE_SHOT")?.takeIf { it.isNotEmpty() }?.let { d -> File(d, "t$looked.png").outputStream().use { o -> now.compress(Bitmap.CompressFormat.PNG, 100, o) } } }
    }

    private fun touch(root: View) = views(root).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }

    /** [root] with the remote on each thing that takes it. */
    private fun walk(page: String, root: () -> View, most: Int = 60) {
        touch(root())
        // (Which of the words are a panel's is told by the remote.)
        if (root().findFocus() != null) look(page, root())
        for (v in views(root()).filter { v -> v.isFocusable && v.isShown && v.isEnabled && !(v is ViewGroup && views(v).drop(1).any { it.isFocusable }) }.take(most)) {
            val had = root().findFocus()
            val before = Rect()
            // Not on the screen until the remote comes: nothing to compare with.
            val there = v.getGlobalVisibleRect(before) && before.width() >= v.width * 0.9f && before.height() >= v.height * 0.9f
            val was = last?.let { it.copy(Bitmap.Config.ARGB_8888, false) }
            if (!v.isAttachedToWindow || !v.isShown || !v.requestFocus()) continue
            repeat(14) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
            look(page, root())
            if (v.isFocused && v.isAttachedToWindow) answers(page, v, was.takeIf { there }, had, before)
            was?.recycle()
        }
    }

    private fun report(least: Int) {
        println("READABLE bakış=$looked sorun=${found.size}")
        found.forEach { println("READABLE $it") }
        assertTrue("Yalnızca $looked bakış", looked >= least)
        dull.forEach { println("READABLE $it") }
        assertEquals("Okunmayan yazılar", emptyList<String>(), found.toList())
        assertEquals("Tepkisiz öğeler", emptyList<String>(), dull.toList())
    }

    private fun <T : Activity> page(name: String, cls: Class<T>, intent: Intent = Intent(app, cls), prepare: (T) -> Unit = {}) {
        ActivityScenario.launch<T>(intent).use { s ->
            settle(3000)
            s.onActivity(prepare)
            settle(1200)
            s.onActivity { a -> walk(name, { a.window.decorView }) }
        }
    }

    /** A series' page as on the TV, down to its cast: episodes without pictures, an ended series, and what goes by under the strip. */
    @Test fun seriesPage() {
        DetailActivity.episodeSource = { (1..13).map { e -> MediaEpisode("tt9:1:$e", "Bölüm adı $e", 1, e, released = "2024-01-%02d".format(e + 9), runtime = 45) } }
        DetailActivity.factsSource = { SeriesRhythm.Facts(status = "Ended") }
        DetailActivity::class.java.getDeclaredField("siblings").apply { isAccessible = true }.set(null, emptyList<Pick>())
        filmPage(Pick.from(films[5].toJson().put("cast", JSONArray(listOf("Johnny Ray", "Emma Taylor", "Jack Dale", "Vera Bell").map { JSONObject().put("name", it).put("role", "").put("photo", "") }))
            .put("similar", JSONArray(films.take(5).map { it.toJson() })))!!)
        assertTrue("the episodes' numbers and the note were looked at: $read", listOf("11", "Dizi final yaptı").all { it in read })
        report(20)
    }

    private fun filmPage(p: Pick) {
        page("Film sayfası ${p.title}", DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true)) { a ->
            val f = DetailActivity::class.java.getDeclaredField("stuck").apply { isAccessible = true }
            strip = if (System.getenv("NO_STRIP") == null) ({ f.get(a) as View? }) else null
        }
        strip = null
    }

    /** Ayarlar: its board, then each of its pages with the remote on each line. */
    @Test fun settings() {
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            settle(2000)
            s.onActivity { a -> walk("Ayarlar", { a.window.decorView }) }
            val pages = SettingsActivity::class.java.declaredMethods.filter { it.name.endsWith("Page") && it.parameterCount == 0 && it.returnType.simpleName == "Page" && it.name != "mainPage" }
            assertTrue("${pages.size} sayfa", pages.size >= 15)
            val push = SettingsActivity::class.java.declaredMethods.first { it.name == "push" }.apply { isAccessible = true }
            for (p in pages.sortedBy { it.name }) {
                s.onActivity { a -> push.invoke(a, p.apply { isAccessible = true }.invoke(a)) }
                settle(900)
                s.onActivity { a -> walk("Ayarlar › ${p.name}", { a.window.decorView }, 24) }
                @Suppress("DEPRECATION")
                s.onActivity { it.onBackPressed() }
                settle(500)
            }
        }
        report(120)
    }

    @Test fun pages() {
        for (tab in listOf("movie", "tv", "plat", "yerli")) page("Keşfet $tab", ExploreActivity::class.java, Intent(app, ExploreActivity::class.java).putExtra(ExploreActivity.EXTRA_TAB, tab))
        page("Arama", SearchActivity::class.java)
        page("Platformlarda yeni", PlatformMonthActivity::class.java)
        page("Takvim", CalendarActivity::class.java)
        page("Afiş duvarı", PosterWallActivity::class.java)
        DuelActivity.pending = films
        page("Film düellosu", DuelActivity::class.java)
        OfferActivity.pending = OfferActivity.Show("SENİN İÇİN", "Karar veremedin mi?", "Senin için üç film seçtim",
            OfferActivity.threes(films.filter { !it.isSeries }, emptyList(), emptySet()), undecided = true)
        page("Karar veremedin mi?", OfferActivity::class.java)
        for (tab in listOf("left", "list", "")) page("Kütüphanem $tab", WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", tab))
        page("Hafta sonu", WeekendActivity::class.java)
        page("Uygulamalar", AppsActivity::class.java)
        page("Eklentiler", MediaAddonsActivity::class.java)
        page("Ana ekran rehberi", HomeGuideActivity::class.java)
        page("Film gecesi", CinemaNightActivity::class.java)
        page("Kurulum", SetupActivity::class.java)
        page("Kişi", PersonActivity::class.java, Intent(app, PersonActivity::class.java).putExtra("name", "Zendaya"))
        DetailActivity::class.java.getDeclaredField("siblings").apply { isAccessible = true }.set(null, emptyList<Pick>())
        for (p in listOf(films[0], films[5])) filmPage(p)
        report(150)
    }

    /** The home screen, and what the gear and the bell open over it. */
    @Test fun home() = over("")
    @Test fun gearPanel() = over("openPanel")
    @Test fun bellPanel() = over("openNotices")

    private fun over(open: String) {
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            ShadowChoreographer.setPaused(true)
            settle(5000)
            if (open.isNotEmpty()) s.onActivity { a -> touch(a.window.decorView); MainActivity::class.java.getDeclaredMethod(open).apply { isAccessible = true }.invoke(a) }
            settle(2500)
            s.onActivity { a -> walk("Ana ekran $open", { a.window.decorView }) }
        }
        report(3)
    }

    /** The windows that ask and the lists to choose from. */
    @Test fun windows() {
        ActivityScenario.launch(SettingsActivity::class.java).use { s ->
            settle(1500)
            val opens = listOf<Pair<String, (Activity) -> Unit>>(
                "Seçim" to { a -> Dialogs.chooseOne(a, "Hız", listOf("Yavaş", "Normal", "Hızlı"), 1) { } },
                "Onay" to { a -> Dialogs.confirm(a, "Silinsin mi?", "Bu geri alınmaz.") { } }
            )
            for ((name, open) in opens) {
                s.onActivity { open(it) }
                settle(1200)
                val d = ShadowDialog.getLatestDialog()
                walk("Pencere $name", { d.window!!.decorView })
                d.dismiss()
            }
        }
        report(5)
    }

    private companion object {
        /** Between a word's strokes and its ground, at least (the faintest of ours on purpose, C.TEXT3, is about 5). */
        const val LEAST = 1.9
    }
}
