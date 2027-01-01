package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Rect
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The remote on every page, as on the TV: from everything the remote can stand on, each arrow.
 * Nothing may take the remote while it cannot be seen (see-through or hidden), the remote may never
 * be lost, an arrow never leaves the page, and everything on screen that looks pressable can be
 * reached with the arrows from where the page puts the remote.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class RemoteWalkTest {
    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    private fun day(offset: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    private fun film(
        title: String, id: Int, kind: String = "movie", provider: String = "", release: String = "", digital: String = "",
        where: List<String> = emptyList()
    ) = Pick(
        title = title, meta = "", overview = "Uzak bir gezegende geçen, kum ve güç üzerine destansı bir hikâye.", backdrop = "/b$id.jpg",
        reason = "", trailer = "abcdefghijk", logo = "", imdb = 7.8, year = "2026", genres = listOf("Dram", "Macera"), runtime = 130,
        poster = "/p$id.jpg", kind = kind, id = id, provider = provider, release = release, digital = digital,
        tagline = "Bir slogan.", where = where
    )

    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    private fun alphaOf(v: View): Float {
        var a = 1f
        var x: View? = v
        while (x != null) {
            a *= x.alpha
            x = x.parent as? View
        }
        return a
    }

    /** What a person sees: shown, not see-through, with some of it on the screen. */
    private fun seen(v: View): Boolean = v.isShown && alphaOf(v) > 0.05f && v.width > 0 && v.height > 0 && v.getGlobalVisibleRect(Rect())

    private fun name(v: View?): String {
        v ?: return "hiçbir şey"
        val text = views(v).firstNotNullOfOrNull { (it as? android.widget.TextView)?.text?.toString()?.takeIf { t -> t.isNotBlank() } }
        val pick = (v.getTag(R.id.lexia_pick) as? Pick)?.title
        val r = Rect().also { v.getGlobalVisibleRect(it) }
        return "${v.javaClass.simpleName}[" + (pick ?: text ?: v.contentDescription ?: v.tag ?: "") + "] @${r.left},${r.top}"
    }

    /** Why [v] cannot be seen: the first of it or its parents hidden or see-through. */
    private fun why(v: View): String {
        var x: View? = v
        while (x != null) {
            if (x.visibility != View.VISIBLE || x.alpha <= 0.05f) {
                val vis = when (x.visibility) { View.GONE -> "GONE"; View.INVISIBLE -> "INVISIBLE"; else -> "alpha=${x.alpha}" }
                val inside = (x as? ViewGroup)?.let { g -> views(g).drop(1).firstNotNullOfOrNull { (it as? android.widget.TextView)?.text?.toString()?.takeIf { t -> t.isNotBlank() } } }
                return "${x.javaClass.simpleName}[${inside ?: ""}] $vis"
            }
            x = x.parent as? View
        }
        return "?"
    }

    private val dirs = listOf(
        KeyEvent.KEYCODE_DPAD_LEFT to View.FOCUS_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT to View.FOCUS_RIGHT,
        KeyEvent.KEYCODE_DPAD_UP to View.FOCUS_UP, KeyEvent.KEYCODE_DPAD_DOWN to View.FOCUS_DOWN
    )
    private fun arrow(key: Int) = when (key) {
        KeyEvent.KEYCODE_DPAD_LEFT -> "◀"; KeyEvent.KEYCODE_DPAD_RIGHT -> "▶"; KeyEvent.KEYCODE_DPAD_UP -> "▲"; else -> "▼"
    }

    private val problems = ArrayList<String>()
    private var presses = 0
    private var pageStart = ""
    private val pageStarts = ArrayList<String>()

    /**
     * Walks [scenario]'s page. [edgesLeave]: arrows that may leave the page on purpose (a film page
     * turning to the row's next film); [prepare] runs first (a page's first press, a tab).
     */
    private fun <T : Activity> walk(
        page: String, scenario: ActivityScenario<T>, prepare: (T) -> Unit = {}, from: Int = 0,
        mayLeave: (View, Int) -> Boolean = { _, _ -> false }
    ): Int {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // Off the TV, Activity.currentFocus stays empty unless told: the pages read it (the home
        // screen above all), so it follows the focus here as it does on the TV.
        scenario.onActivity { a ->
            shadowOf(a).setCurrentFocus(a.window.decorView.findFocus())
            a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> shadowOf(a).setCurrentFocus(now) }
        }
        scenario.onActivity { prepare(it) }
        settle(1500)
        lateinit var starts: List<View>
        var first: View? = null
        scenario.onActivity { a ->
            views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
            first = a.window.decorView.findFocus()
            // Off the TV (touch mode) a scrolling box can keep the remote itself; on the TV it hands
            // it to the first thing inside, as here once those can take it.
            first?.let { f -> if (f is ViewGroup && views(f).drop(1).any { it.isFocusable }) { f.clearFocus(); f.requestFocus(); first = a.window.decorView.findFocus() } }
            // A box holding pressable things (a scrolling row) passes the remote on; it never keeps it.
            starts = views(a.window.decorView).filter { v ->
                v.isFocusable && v.isEnabled && seen(v) && !(v is ViewGroup && views(v).drop(1).any { it.isFocusable })
            }
            if (from == 0) println("REMOTE-START $page: ${name(first)}")
            pageStart = "$page başlangıç: " + name(first) + " | " + starts.joinToString(", ") { name(it) }
            if (from > 0) Unit else if (first == null) problems.add("$page: sayfa açılınca kumanda hiçbir yerde değil")
            else if (!seen(first!!)) problems.add("$page: sayfa açılınca kumanda görünmeyen bir yerde: ${name(first)}")
        }
        // Everything pressable on screen can be reached from where the page starts.
        if (from == 0) scenario.onActivity { a ->
            val from = first ?: starts.firstOrNull() ?: return@onActivity
            for (v in unreachable(a, from)) problems.add("$page: ekranda ama kumandayla gidilemiyor: ${name(v)}")
        }
        // Each arrow from each place: the page's own handling first, then Android's search.
        val steps = starts.flatMap { st -> dirs.map { st to it } }
        for (i in from until steps.size) {
            val (s, kd) = steps[i]
            val (key, d) = kd
            var stop = false
            var left = false
            scenario.onActivity { a ->
                if (a.isFinishing || !s.isAttachedToWindow || !seen(s)) return@onActivity
                if (!s.requestFocus()) return@onActivity
                presses++
                while (shadowOf(app).nextStartedActivity != null) { }
                val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                if (!used && !a.isFinishing) a.window.decorView.findFocus()?.focusSearch(d)?.requestFocus()
                val started = shadowOf(app).nextStartedActivity
                if (a.isFinishing || started != null) {
                    if (a.isFinishing && mayLeave(s, key)) left = true
                    else if (a.isFinishing) { problems.add("$page: ${name(s)} üzerinde ${arrow(key)} sayfayı kapattı"); stop = true }
                    else problems.add("$page: ${name(s)} üzerinde ${arrow(key)} başka sayfa açtı: ${started!!.component?.shortClassName}")
                }
            }
            if (stop) return -1
            // As meant (the row's next film): the page is opened again, and the walk goes on after this.
            if (left) return i + 1
            // What the remote is on now, once what was moving has come in.
            var now: View? = null
            scenario.onActivity { a -> now = a.window.decorView.findFocus() }
            if (now != null && (!now!!.isShown || alphaOf(now!!) <= 0.05f)) settle(700)
            // Once the page has settled after the press (its own waits and slides, by the clock).
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
            scenario.onActivity { a ->
                val now = a.window.decorView.findFocus()
                when {
                    a.isFinishing -> return@onActivity
                    now == null -> problems.add("$page: ${name(s)} üzerinde ${arrow(key)} kumanda kayboldu")
                    !now.isShown || alphaOf(now) <= 0.05f -> problems.add("$page: ${name(s)} üzerinde ${arrow(key)} görünmeyen yere gitti: ${name(now)} (${why(now)})").also { if (pageStart !in pageStarts) pageStarts.add(pageStart) }
                    // Nothing showing that the remote can no longer get to (İzle and Fragman over a row).
                    else -> for (v in stillUnreachable(a, now)) problems.add("$page: ${name(s)} üzerinde ${arrow(key)} sonra ekranda ama gidilemiyor: ${name(v)}")
                }
            }
            if (stop) return -1
        }
        return -1
    }

    /**
     * The remote as a person uses it: [count] presses one after another from where the page puts
     * it, never moved by hand (the home screen keeps track of where the remote is: putting the
     * focus somewhere by hand is not something a remote can do). Same checks after each press.
     */
    private fun <T : Activity> stroll(page: String, scenario: ActivityScenario<T>, count: Int, mayLeave: (View, Int) -> Boolean) {
        val rnd = java.util.Random(page.hashCode().toLong())
        val trail = ArrayList<String>()
        for (i in 0 until count) {
            val (key, d) = dirs[rnd.nextInt(dirs.size)]
            var from: View? = null
            var stop = false
            scenario.onActivity { a ->
                if (a.isFinishing) { stop = true; return@onActivity }
                from = a.window.decorView.findFocus()
                presses++
                val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
                a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
                if (!used && !a.isFinishing) a.window.decorView.findFocus()?.focusSearch(d)?.requestFocus()
                if (a.isFinishing) {
                    if (from == null || !mayLeave(from!!, key)) problems.add("$page (yürüyüş): ${name(from)} üzerinde ${arrow(key)} sayfayı kapattı")
                    stop = true
                }
            }
            if (stop) return
            trail.add("${name(from)} ${arrow(key)}")
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(500))
            var now: View? = null
            scenario.onActivity { a -> now = a.window.decorView.findFocus() }
            if (now != null && (!now!!.isShown || alphaOf(now!!) <= 0.05f)) shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
            scenario.onActivity { a ->
                val n = a.window.decorView.findFocus()
                when {
                    a.isFinishing -> return@onActivity
                    n == null -> problems.add("$page (yürüyüş): ${name(from)} üzerinde ${arrow(key)} kumanda kayboldu")
                    !n.isShown || alphaOf(n) <= 0.05f -> problems.add("$page (yürüyüş): ${name(from)} üzerinde ${arrow(key)} görünmeyen yere gitti: ${name(n)} (${why(n)})" +
                        if (System.getenv("WALK_ONLY").isNullOrEmpty()) "" else "\n   önce: " + trail.takeLast(6).joinToString("  ›  ") +
                        "\n   zincir: " + generateSequence(n as View?) { it.parent as? View }.joinToString(" < ") { "${it.javaClass.simpleName}:${it.alpha}:${it.visibility}" } +
                        "\n   sahne: " + runCatching { val f = a.javaClass.getDeclaredField("heroStage").apply { isAccessible = true }.get(a); f.javaClass.getDeclaredField("on").apply { isAccessible = true }.get(f) }.getOrNull())
                    // (What can be reached is checked on the page as it opens: once it has scrolled,
                    // the TV's own scrolling decides the way, which this test cannot follow.)
                }
            }
        }
    }

    /** Pressable things on screen the arrows cannot reach from [from]. */
    private fun unreachable(a: Activity, from: View): List<View> {
        views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
        val shown = views(a.window.decorView).filter { v ->
            v.isFocusable && v.isEnabled && seen(v) && !(v is ViewGroup && views(v).drop(1).any { it.isFocusable })
        }
        val reached = HashSet<View>()
        val todo = ArrayDeque(listOf(from))
        while (todo.isNotEmpty()) {
            val v = todo.removeFirst()
            if (!reached.add(v)) continue
            // (◀ ▶ do not leave a row at its end.)
            for ((_, d) in dirs) if (d != View.FOCUS_LEFT && d != View.FOCUS_RIGHT || !Press.endsRow(v, d)) v.focusSearch(d)?.let { if (it !in reached) todo.add(it) }
        }
        return shown.filter { it !in reached }
    }

    /**
     * [unreachable], asked of the remote itself where a list has scrolled: its first shelf, scrolled out over the page's
     * buttons, counts as standing above them (1 Ocak, Takvim's "Ay görünümü"). ▲ is really pressed, up through the
     * list; a thing out of reach at every stop on the way is truly out of reach.
     */
    private fun stillUnreachable(a: Activity, from: View): List<View> {
        var left = unreachable(a, from)
        var at = from
        for (i in 0 until 12) {
            if (left.isEmpty() || a.isFinishing) break
            val used = a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP))
            a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_UP))
            if (!used) at.focusSearch(View.FOCUS_UP)?.requestFocus()
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(800))
            val now = a.window.decorView.findFocus() ?: break
            if (now === at) break
            at = now
            val here = unreachable(a, at).toSet()
            left = left.filter { it in here }
        }
        return left
    }

    private fun report() {
        println("REMOTE WALK sorun=" + problems.size + " basış=" + presses)
        problems.distinct().forEach { println("REMOTE " + it) }
        check(problems.isEmpty()) { "Kumanda sorunları:\n" + problems.distinct().joinToString("\n") + "\n" + pageStarts.joinToString("\n") }
        // The walk really pressed (a page that opened empty would pass by itself).
        if (System.getenv("WALK_ONLY").isNullOrEmpty()) check(presses > 300) { "Too few presses: $presses" }
    }

    @Test fun everyPage() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val films = listOf(
            film("Kum Gezegeni", 1, provider = "Netflix", where = listOf("Netflix")),
            film("Atom", 2, provider = "Netflix", where = listOf("Netflix")),
            film("Tetikçi", 3, provider = "Amazon Prime Video", where = listOf("Amazon Prime Video")),
            film("Pembe", 4, provider = "Disney Plus"),
            film("Örümcek", 5, digital = day(3)),
            film("Kimya", 6, kind = "tv", provider = "Netflix")
        )
        val soon = film("Yolculuk", 7, release = day(2))
        fun arr(list: List<Pick>) = JSONArray().apply { list.forEach { put(it.toJson()) } }
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", arr(films)).put("platforms", arr(films.take(4))).put("top10", arr(films.take(4)))
            .put("soon", arr(listOf(soon))).put("cinema", arr(listOf(soon))).put("digital", arr(listOf(films[4])))
            .toString())
        Prefs(app).watchlist = films.take(3)
        // No trailers off the TV: the home screen's "cinema moment" (the trailer takes the whole
        // screen after the remote rests 4 s, on purpose) is left out; this test's clock jumps ahead
        // at times and would set it off right after a press.
        Prefs(app).heroTrailer = false
        val store = MediaPlaybackStore(app)
        store.save("tt1", 40 * 60_000L, 120 * 60_000L); store.saveLast(films[1].key, "tt1"); WatchHistory(app).played(films[1])
        SearchActivity.pool = films

        fun <T : Activity> page(
            name: String, cls: Class<T>, intent: Intent? = null, mayLeave: (View, Int) -> Boolean = { _, _ -> false },
            byHand: Boolean = true, before: () -> Unit = {}, prepare: (T) -> Unit = {}
        ) {
            // WALK_ONLY=<name>: one page only (looking into a finding by hand).
            System.getenv("WALK_ONLY")?.let { if (it.isNotEmpty() && !name.startsWith(it)) return }
            try {
                var at = if (byHand) 0 else -1
                while (at >= 0) {
                    before()
                    val sc = if (intent != null) ActivityScenario.launch<T>(intent) else ActivityScenario.launch(cls)
                    at = sc.use { settle(3500); walk(name, it, prepare, at, mayLeave) }
                }
                // Then a stroll with the remote alone, from a fresh page.
                before()
                val sc = if (intent != null) ActivityScenario.launch<T>(intent) else ActivityScenario.launch(cls)
                sc.use {
                    settle(3500)
                    it.onActivity { a ->
                        shadowOf(a).setCurrentFocus(a.window.decorView.findFocus())
                        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener { _, now -> shadowOf(a).setCurrentFocus(now) }
                        prepare(a)
                        views(a.window.decorView).filter { v -> v.isFocusable }.forEach { v -> v.isFocusableInTouchMode = true }
                    }
                    settle(1500)
                    stroll(name, it, 200, mayLeave)
                }
            } catch (e: Throwable) {
                problems.add("$name: açılmadı ya da sınanamadı: $e")
            }
        }
        page("Keşfet", ExploreActivity::class.java)
        page("Arama", SearchActivity::class.java)
        page("Platformlarda yeni", PlatformMonthActivity::class.java)
        page("Takvim", CalendarActivity::class.java)
        page("Afiş duvarı", PosterWallActivity::class.java)
        // The duel takes its films once, as it opens.
        page("Film düellosu", DuelActivity::class.java, before = { DuelActivity.pending = films })
        page("Karar veremedin mi?", OfferActivity::class.java, before = {
            OfferActivity.pending = OfferActivity.Show("SENİN İÇİN", "Karar veremedin mi?", "Senin için üç film seçtim",
                OfferActivity.threes(films.filter { !it.isSeries }, emptyList(), emptySet()), undecided = true)
        })
        page("Ayarlar", SettingsActivity::class.java)
        page("Kütüphanem", WatchHistoryActivity::class.java)
        page("Hafta sonu", WeekendActivity::class.java) { a ->
            views(a.window.decorView).firstOrNull { it.contentDescription == "Başla" }?.performClick()
        }
        page("Uygulamalar", AppsActivity::class.java)
        page("Eklentiler", MediaAddonsActivity::class.java)
        page("Ana ekran rehberi", HomeGuideActivity::class.java)
        page("Film gecesi", CinemaNightActivity::class.java)
        // A film page on its own (no row around it): its opening card, then the full page.
        DetailActivity::class.java.getDeclaredField("siblings").apply { isAccessible = true }.set(null, emptyList<Pick>())
        page("Film giriş", DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", films[0].toJson().toString()))
        page("Film sayfası", DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", films[0].toJson().toString()).putExtra("full", true))
        page("Dizi sayfası", DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", films[5].toJson().toString()).putExtra("full", true))
        // Opened from a row: ◀ and ▶ past the buttons turn to the row's films (that closes this page).
        DetailActivity::class.java.getDeclaredField("siblings").apply { isAccessible = true }.set(null, films.take(3))
        page("Film giriş (satırdan)", DetailActivity::class.java, Intent(app, DetailActivity::class.java).putExtra("film", films[1].toJson().toString()),
            mayLeave = { v, key ->
                // Only past the ends of the buttons' row: ◀ on the first, ▶ on the last.
                val row = v.parent as? ViewGroup
                val kids = row?.let { r -> (0 until r.childCount).map { r.getChildAt(it) }.filter { it.isShown && it.isFocusable } }.orEmpty()
                (key == KeyEvent.KEYCODE_DPAD_LEFT && kids.firstOrNull() === v) || (key == KeyEvent.KEYCODE_DPAD_RIGHT && kids.lastOrNull() === v)
            })
        DetailActivity::class.java.getDeclaredField("siblings").apply { isAccessible = true }.set(null, emptyList<Pick>())
        // Not the home screen: it changes on its own with time (the trailer's cinema moment, the
        // screensaver), and this test's clock jumps ahead at times, so it hid itself mid-walk here
        // in ways the TV never does. Its remote is checked on the TV.
        report()
    }
}
