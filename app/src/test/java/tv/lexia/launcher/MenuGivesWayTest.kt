package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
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
import java.time.Duration

/** The menu along the top gives way to the page once the remote is in it, and ▲ at the top brings it back (31 Aralık). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class MenuGivesWayTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()

    @Before fun ready() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val films = (1..24).map { i ->
            Pick(title = "Film $i", meta = "", overview = "Bir hikâye.", backdrop = "/b$i.jpg", reason = "", trailer = "", logo = "", imdb = 7.8,
                year = "2026", genres = listOf("Dram"), runtime = 120, poster = "/p$i.jpg", kind = if (i % 2 == 0) "tv" else "movie", id = i,
                release = "2026-01-10", provider = "Netflix", seasons = 1, added = java.time.LocalDate.now().toString())
        }
        PickFile.file(app).writeText(org.json.JSONObject().apply { for (n in listOf("picks", "platforms", "top10", "top10tv")) put(n, org.json.JSONArray(films.map { it.toJson() })) }.toString())
        Prefs(app).run { setupDone = true; heroTrailer = false; cardTrailer = false; weather = false; watchlist = films.take(9) }
        SearchActivity.pool = films
    }

    @After fun back() { Net.onlyHosts = null }

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)); Thread.sleep(20) }
    }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun Activity.menu() = window.decorView.findViewWithTag<View>(TopMenu.TAG)!!
    private fun Activity.inMenu() = generateSequence(window.decorView.findFocus()) { it.parent as? View }.any { it === menu() }
    private fun Activity.key(k: Int) {
        val used = window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k))
        // (The window's own part of a key press.)
        if (!used) window.decorView.findFocus()?.focusSearch(if (k == KeyEvent.KEYCODE_DPAD_UP) View.FOCUS_UP else View.FOCUS_DOWN)?.requestFocus()
        window.decorView.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, k))
    }

    private fun walk(page: Class<out Activity>, extra: Pair<String, String>? = null) {
        val go = android.content.Intent(app, page).apply { extra?.let { putExtra(it.first, it.second) } }
        ActivityScenario.launch<Activity>(go).use { s ->
            settle(4000)
            // Down until the remote is in the page.
            repeat(3) { s.onActivity { a -> if (a.window.decorView.findFocus() == null || a.inMenu()) a.key(KeyEvent.KEYCODE_DPAD_DOWN) }; settle(300) }
            settle(1500)
            s.onActivity { a ->
                assertTrue("${page.simpleName}: the remote is in the page", !a.inMenu())
                assertEquals("${page.simpleName}: the menu is away", 0f, a.menu().alpha, 0.01f)
                assertTrue(a.menu().top + a.menu().translationY + a.menu().height <= 0f)
            }
            for (i in 1..12) {
                var there = false
                s.onActivity { a -> if (!a.inMenu()) a.key(KeyEvent.KEYCODE_DPAD_UP); there = a.inMenu() }
                if (there) break
                settle(400)
            }
            settle(1000)
            s.onActivity { a ->
                assertTrue("${page.simpleName}: ▲ reaches the menu", a.inMenu())
                assertEquals("${page.simpleName}: the menu is back", 1f, a.menu().alpha, 0.01f)
                assertEquals(0f, a.menu().translationY, 1f)
                // On the page's own section, not on whatever stood over the card.
                a.menu().findFocus()?.tag?.toString()?.let { if (extra != null) assertEquals("tab:${extra.second}", it) }
                a.key(KeyEvent.KEYCODE_DPAD_DOWN)
            }
            settle(1000)
            s.onActivity { a -> assertEquals("${page.simpleName}: away again", 0f, a.menu().alpha, 0.01f) }
        }
    }

    @Test fun series() = walk(ExploreActivity::class.java, ExploreActivity.EXTRA_TAB to "tv")
    @Test fun platforms() = walk(ExploreActivity::class.java, ExploreActivity.EXTRA_TAB to "plat")
    @Test fun library() = walk(WatchHistoryActivity::class.java)
    @Test fun settings() = walk(SettingsActivity::class.java)
    @Test fun search() = walk(SearchActivity::class.java)

    /** Choosing a section goes into it. */
    @Test fun choosingGoesIn() {
        ActivityScenario.launch<ExploreActivity>(android.content.Intent(app, ExploreActivity::class.java)).use { s ->
            settle(3000)
            s.onActivity { a -> a.menu().findViewWithTag<View>("tab:plat")!!.apply { requestFocus(); performClick() } }
            settle(2500)
            s.onActivity { a ->
                assertTrue(!a.inMenu())
                assertEquals(0f, a.menu().alpha, 0.01f)
            }
        }
    }
}
