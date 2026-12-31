package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** Keşfet's tabs and rows, with one film half watched (its bar) and one series left on an episode. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ExploreTest {
    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    private fun film(title: String, poster: String, imdb: Double, genres: List<String>, year: String, kind: String = "movie", id: Int = 0, where: List<String> = emptyList()) = Pick(
        title = title, meta = "", overview = "", backdrop = poster, reason = "", trailer = "", logo = "",
        imdb = imdb, year = year, genres = genres, runtime = 120, poster = poster, kind = kind, id = id, where = where
    )

    @Test fun rows() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File("build/shots").mkdirs()
        // With the internet at hand the stage finds the film's real trailer, and its moving picture cannot be drawn here.
        Prefs(app).heroTrailer = false
        val films = listOf(
            film("Dune: Çöl Gezegeni Bölüm İki", "/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg", 8.5, listOf("Bilim-Kurgu", "Macera"), "2024", id = 693134, where = listOf("Netflix", "Disney Plus")),
            film("Oppenheimer", "/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg", 8.3, listOf("Dram", "Tarih"), "2023", id = 872585, where = listOf("Netflix", "Amazon Prime Video")),
            film("John Wick: Bölüm 4", "/vZloFAK7NmvMGKE7VkF5UHaz0I.jpg", 7.7, listOf("Aksiyon", "Gerilim"), "2023", id = 603692, where = listOf("Netflix", "Disney Plus", "Amazon Prime Video")),
            film("Örümcek-Adam: Örümcek Evrenine Geçiş", "/8Vt6mWEReuy4Of61Lnj5Xj704m8.jpg", 8.6, listOf("Animasyon", "Aksiyon"), "2023", id = 569094, where = listOf("Disney Plus", "Amazon Prime Video")),
            film("Kurtuluş Projesi", "/9SSEUrSqhljBMzRe4aBTh17rUaC.jpg", 7.9, listOf("Bilim-Kurgu", "Dram"), "2026", id = 687163),
            film("Barbie", "/iuFNMS8U5cb6xfzi51Dbkovj7vM.jpg", 6.8, listOf("Komedi", "Macera"), "2023", id = 346698),
            film("Breaking Bad", "/ggFHVNu6YYI5L9pCfOacjizRGt.jpg", 9.5, listOf("Dram", "Suç"), "2008", kind = "tv", id = 1396)
        )
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } })
            .put("top10", JSONArray().apply { films.take(4).forEach { put(it.toJson()) } })
            .toString())
        MediaPlaybackStore(app).apply {
            save("tt1", 40 * 60_000L, 120 * 60_000L)
            saveLast(films[1].key, "tt1")
            save("tt0903747:2:5", 20 * 60_000L, 47 * 60_000L)
            saveLast(films[6].key, "tt0903747:2:5")
        }
        ActivityScenario.launch(ExploreActivity::class.java).use { scenario ->
            settle(5000)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/kesfet.png") }
            // Down in the rows: the genre and platform tiles, the top ten.
            scenario.onActivity { a ->
                fun scrolls(v: android.view.View): List<android.widget.ScrollView> =
                    (if (v is android.widget.ScrollView) listOf(v) else emptyList()) +
                        ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { scrolls(g.getChildAt(it)) } } ?: emptyList())
                scrolls(a.window.decorView).forEach { it.scrollTo(0, it.getChildAt(0).height) }
            }
            settle(3000)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/kesfet-alt.png") }
            scenario.onActivity { a ->
                fun scrolls(v: android.view.View): List<android.widget.ScrollView> =
                    (if (v is android.widget.ScrollView) listOf(v) else emptyList()) +
                        ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { scrolls(g.getChildAt(it)) } } ?: emptyList())
                scrolls(a.window.decorView).forEach { it.scrollTo(0, 0) }
            }
            settle(500)
            // The series tab: Breaking Bad left on season 2, episode 5.
            scenario.onActivity { a ->
                val tabs = a.window.decorView.findViewById<android.view.View>(android.R.id.content)
                fun find(v: android.view.View): android.view.View? =
                    if (v is android.widget.TextView && v.text.toString() == "Diziler") v
                    else (v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).firstNotNullOfOrNull { find(g.getChildAt(it)) } }
                find(tabs)?.performClick()
            }
            settle(3000)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/kesfet-diziler.png") }
        }
    }

    /**
     * Back from a film page Keşfet draws itself again: for a moment a tab has the remote (the
     * showcase starts to grow), then the film's card gets it back at once. The showcase must end
     * small with no buttons (TV, 2 Aralık: it stayed big, İzle and Fragman showing, the remote below).
     */
    @Test fun showcaseFollowsAQuickReturnToTheRows() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val films = List(8) { film("Film $it", "/p$it.jpg", 7.5, listOf("Dram"), "2026", id = 500 + it) }
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } })
            .put("top10", JSONArray().apply { films.take(4).forEach { put(it.toJson()) } })
            .toString())
        fun views(v: android.view.View): List<android.view.View> =
            listOf(v) + ((v as? android.view.ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
        ActivityScenario.launch(ExploreActivity::class.java).use { scenario ->
            settle(4000)
            fun stage(a: ExploreActivity) = ExploreActivity::class.java.getDeclaredField("stage").apply { isAccessible = true }.get(a) as ExploreStage
            lateinit var card: android.view.View
            lateinit var tab: android.view.View
            var small = 0
            scenario.onActivity { a ->
                views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                card = views(a.window.decorView).first { it.getTag(R.id.lexia_pick) != null && it.isShown }
                tab = views(a.window.decorView).first { it is android.widget.TextView && it.isFocusable && it.text.toString() == "Filmler" }
                card.requestFocus()
            }
            settle(1000)
            scenario.onActivity { a ->
                val st = stage(a)
                check(!st.big && st.buttons.visibility != android.view.View.VISIBLE) { "a card: the showcase is not small" }
                small = st.panel.layoutParams.height
            }
            // The tab for a moment, then the card again, in the same breath.
            scenario.onActivity {
                tab.requestFocus()
                card.requestFocus()
            }
            settle(1200)
            scenario.onActivity { a ->
                val st = stage(a)
                check(a.window.decorView.findFocus() === card) { "the card lost the remote" }
                check(!st.big) { "the showcase thinks it has the remote" }
                check(st.buttons.visibility != android.view.View.VISIBLE) { "İzle and Fragman show while the remote is on the rows" }
                check(st.panel.layoutParams.height == small) { "the showcase grew: ${st.panel.layoutParams.height} (small is $small)" }
            }
            // Up to the tab for real: the showcase grows with its buttons.
            scenario.onActivity { tab.requestFocus() }
            settle(1200)
            scenario.onActivity { a ->
                val st = stage(a)
                check(st.big && st.buttons.visibility == android.view.View.VISIBLE) { "a tab: the showcase did not grow" }
                check(st.panel.layoutParams.height > small) { "a tab: the showcase stayed small" }
            }
        }
    }

    /**
     * "Son 3 yıl" keeps the last three years only, the newest first (TV, 2 Aralık: "2020'ler" was
     * the narrowest choice and began with 2020's films).
     */
    @Test fun recentYearsNewestFirst() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val y = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        val films = listOf(
            film("Eski", "/e.jpg", 9.0, listOf("Dram"), "${y - 6}", id = 701),
            film("İki yıl önce", "/i.jpg", 8.5, listOf("Dram"), "${y - 2}", id = 702),
            film("Bu yıl", "/b.jpg", 6.5, listOf("Dram"), "$y", id = 703),
            film("Geçen yıl", "/g.jpg", 7.0, listOf("Dram"), "${y - 1}", id = 704)
        )
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } }).toString())
        ActivityScenario.launch(ExploreActivity::class.java).use { scenario ->
            settle(3000)
            scenario.onActivity { a ->
                fun field(n: String) = ExploreActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
                field("years").set(a, "3y")
                ExploreActivity::class.java.getDeclaredMethod("show").apply { isAccessible = true }.invoke(a)
                @Suppress("UNCHECKED_CAST")
                val found = (field("found").get(a) as List<Pick>).filter { it.id in 701..704 }
                org.junit.Assert.assertEquals(listOf("Bu yıl", "Geçen yıl", "İki yıl önce"), found.map { it.title })
            }
        }
    }
}
