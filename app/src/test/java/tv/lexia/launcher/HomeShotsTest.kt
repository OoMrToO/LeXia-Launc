package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.time.Duration

/**
 * The home screen drawn off-device with a day's real list (build/shots/ana-*.png), to look at beside the approved
 * drawings. Only where such a list is given (LEXIA_LIST): it asks the network for the pictures.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HomeShotsTest {
    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    @org.junit.After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun views(root: View): List<View> = listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    /** A TV that has been in use: the day's list, a few apps, four films in Listem and four half watched. */
    private fun ready() {
        // Frames as the TV has them, not one for every millisecond (a moving page never came to rest).
        android.view.Choreographer.getInstance()
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val list = System.getenv("LEXIA_LIST").orEmpty()
        assumeTrue(list.isNotEmpty())
        val app = ApplicationProvider.getApplicationContext<Application>()
        val o = JSONObject(File(list).readText())
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        YerliTv.daily(app, o)
        val films = (0 until o.getJSONArray("picks").length()).map { Pick.from(o.getJSONArray("picks").getJSONObject(it)) }
        val pm = shadowOf(app.packageManager)
        for (n in listOf("Netflix", "YouTube", "Prime Video", "Disney+", "TV+", "HBO Max", "tabii", "Exxen", "Spotify", "MUBI")) {
            val pkg = "deneme." + n.lowercase().filter { it.isLetter() }
            val info = android.content.pm.ApplicationInfo().apply { packageName = pkg; name = n; nonLocalizedLabel = n; flags = android.content.pm.ApplicationInfo.FLAG_INSTALLED }
            val part = android.content.pm.ActivityInfo().apply { packageName = pkg; name = "$pkg.Ana"; nonLocalizedLabel = n; applicationInfo = info; exported = true }
            pm.installPackage(android.content.pm.PackageInfo().apply { packageName = pkg; applicationInfo = info; activities = arrayOf(part) })
            val open = android.content.Intent(android.content.Intent.ACTION_MAIN).addCategory(android.content.Intent.CATEGORY_LEANBACK_LAUNCHER)
            @Suppress("DEPRECATION")
            pm.addResolveInfoForIntent(open, android.content.pm.ResolveInfo().apply { activityInfo = part; nonLocalizedLabel = n })
        }
        Apps.forget()
        val prefs = Prefs(app)
        prefs.run { setupDone = true; heroTrailer = false; cardTrailer = false; weather = false; saverMin = 0; name = "Mert" }
        prefs.watchlist = films.take(4)
        val history = WatchHistory(app)
        val playback = MediaPlaybackStore(app)
        for ((i, p) in films.filter { !it.isSeries }.take(4).withIndex()) {
            history.played(p)
            playback.save(p.key, (i + 1) * 1_200_000L, 7_200_000L); playback.saveLast(p.key, p.key)
        }
    }

    private fun <T : android.app.Activity> ActivityScenario<T>.shot(name: String) = onActivity { a ->
        // (A video's own surface has no picture here and cannot be drawn.)
        views(a.window.decorView).filterIsInstance<android.view.TextureView>().forEach { it.visibility = View.GONE }
        a.window.decorView.captureRoboImage("build/shots/ana-$name.png")
    }

    /** One of Keşfet's sections: as it opens, and with the remote on the second row's third card. */
    private fun section(tab: String, choose: String = "") {
        ready()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val go = android.content.Intent(app, ExploreActivity::class.java).putExtra(ExploreActivity.EXTRA_TAB, tab)
        ActivityScenario.launch<ExploreActivity>(go).use { s ->
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            fun act(wait: Long, f: (ExploreActivity) -> Unit) { s.onActivity(f); settle(wait) }
            settle(8000)
            fun touch(a: ExploreActivity) = views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
            if (choose.isNotEmpty()) act(4000) { a -> touch(a); a.window.decorView.findViewWithTag<View>(choose)!!.performClick() }
            act(500, ::touch)
            s.shot(tab + choose.substringAfter(':') + "-1")
            act(4500) { a -> views(a.window.decorView).filter { it.isShown && it.getTag(R.id.lexia_pick) is Pick }.let { it.getOrNull(8) ?: it.lastOrNull() }?.requestFocus() }
            s.shot(tab + choose.substringAfter(':') + "-2")
        }
    }

    /** What the gear and the bell open over the home screen. */
    @Test fun gearPanel() = panel("ayar-paneli", "openPanel")
    @Test fun bellPanel() = panel("bildirimler", "openNotices")

    private fun panel(name: String, open: String) {
        ready()
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            settle(5000)
            s.onActivity { a -> views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                MainActivity::class.java.getDeclaredMethod(open).apply { isAccessible = true }.invoke(a) }
            settle(2500)
            s.onActivity { a -> views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true } }
            s.shot(name)
        }
    }

    /** Kütüphanem: half watched films over Listem, then Listem alone. */
    @Test fun library() {
        ready()
        val app = ApplicationProvider.getApplicationContext<Application>()
        for (tab in listOf("left", "list")) ActivityScenario.launch<WatchHistoryActivity>(android.content.Intent(app, WatchHistoryActivity::class.java).putExtra("tab", tab)).use { s ->
            settle(4500)
            s.onActivity { a -> views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                views(a.window.decorView).first { it.getTag(R.id.lexia_pick) is Pick }.requestFocus() }
            settle(3000)
            s.shot("kutuphanem-$tab")
        }
    }

    @Test fun films() = section("movie")
    @Test fun series() = section("tv")
    @Test fun platforms() = section("plat")
    @Test fun onePlatform() = section("plat", "quick:Netflix")
    @Test fun turkishSeries() = section("yerli")

    /** The page of a film or a series of the day's list: as it opens, on its circles, and down in its rows. */
    private fun film(name: String, ok: (Pick) -> Boolean) {
        ready()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val all = JSONObject(File(System.getenv("LEXIA_LIST")!!).readText())
        val o = all.getJSONArray(if (name == "dizi") "top10tv" else "picks")
        val p = (0 until o.length()).map { Pick.from(o.getJSONObject(it)) }.first(ok)
        val key = p.imdbId.ifBlank { "tmdb:${p.id}" }
        ActivityScenario.launch<DetailActivity>(android.content.Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString())).use { s ->
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            settle(1000)
            s.onActivity { a ->
                val row = DetailActivity::class.java.getDeclaredField("qualityRow").apply { isAccessible = true }.get(a) as android.widget.LinearLayout
                val t = StreamTags.of("Film.2026.2160p.BluRay.DV.HDR.HEVC.TrueHD.Atmos.7.1 $key")
                row.addView(QualityBadges(a, Ui(a), listOfNotNull(QualityBadges.picture(t), QualityBadges.hdr(t), QualityBadges.sound(t), QualityBadges.disc(t), QualityBadges.codec(t), QualityBadges.turkish(true, false)), Ui(a).uf(1), 20f, gap = 28f))
                row.visibility = View.VISIBLE
            }
            settle(7000)
            s.onActivity { a -> views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                (DetailActivity::class.java.getDeclaredField("playBtn").apply { isAccessible = true }.get(a) as View).requestFocus() }
            settle(900)
            s.shot("$name-1")
            s.onActivity { a -> views(a.window.decorView).first { it.isShown && it.contentDescription == "Beğendim" }.requestFocus() }
            settle(700)
            s.shot("$name-2")
            s.onActivity { a -> val all = views(a.window.decorView)
                (all.firstOrNull { (it.tag as? String)?.startsWith("episode:") == true } ?: all.first { it.isFocusable && it.height == it.width && it.height > 120 && it.isShown }).requestFocus() }
            settle(2500)
            s.shot("$name-3")
            s.onActivity { a -> (DetailActivity::class.java.getDeclaredField("scroll").apply { isAccessible = true }.get(a) as android.widget.ScrollView).let { it.scrollTo(0, 9000) } }
            settle(1500)
            s.shot("$name-4")
        }
    }

    @Test fun filmPage() = film("film") { !it.isSeries && it.cast.size > 4 && it.similar.size > 3 }
    @Test fun seriesPage() = film("dizi") { it.isSeries && it.cast.size > 4 }

    /** An actor's page, opened from a film: as it comes, and in its rows. */
    @Test fun person() {
        ready()
        val app = ApplicationProvider.getApplicationContext<Application>()
        ActivityScenario.launch<PersonActivity>(android.content.Intent(app, PersonActivity::class.java).putExtra("name", "Zendaya")).use { s ->
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            settle(12000)
            s.onActivity { a -> views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                views(a.window.decorView).firstOrNull { it.contentDescription == "Takip et" }?.requestFocus() }
            settle(800)
            s.shot("kisi-1")
            s.onActivity { a -> views(a.window.decorView).filter { it.getTag(R.id.lexia_pick) is Pick }.getOrNull(9)?.requestFocus() }
            settle(2500)
            s.shot("kisi-2")
        }
    }

    @Test fun home() {
        ready()
        ActivityScenario.launch(MainActivity::class.java).use { s ->
            // Frames as the TV has them, not one for every millisecond.
            ShadowChoreographer.setPaused(true)
            ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
            fun shot(name: String) = s.shot(name)
            fun act(wait: Long, f: (MainActivity) -> Unit) { s.onActivity(f); settle(wait) }
            settle(9000)
            act(500) { a -> views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true } }
            act(800) { a -> (MainActivity::class.java.getDeclaredField("heroPlay").apply { isAccessible = true }.get(a) as View).requestFocus() }
            shot("1")
            act(3000) { a -> views(a.window.decorView).firstOrNull { it.isShown && it.getTag(R.id.lexia_pick) is Pick }?.requestFocus() }
            shot("2")
            act(600) { a -> MainActivity::class.java.getDeclaredMethod("shiftTo", Int::class.java).apply { isAccessible = true }.invoke(a, 0) }
            act(4000) { a ->
                val top = MainActivity::class.java.getDeclaredField("topRow").apply { isAccessible = true }.get(a) as ViewGroup
                views(top).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }
                views(top).filter { it.getTag(R.id.lexia_pick) is Pick }.getOrNull(1)?.requestFocus()
            }
            shot("3")
            act(1500) { a -> MainActivity::class.java.getDeclaredMethod("focusFirst").apply { isAccessible = true }.invoke(a)
                MainActivity::class.java.getDeclaredMethod("openSideApps", View::class.java).apply { isAccessible = true }.invoke(a, null) }
            shot("4")
        }
    }
}
