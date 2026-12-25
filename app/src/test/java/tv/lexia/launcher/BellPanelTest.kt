package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The bell's panel under the remote (kullanıcı, 25 Aralık: "Bu fikir çok iyi hepsi"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class BellPanelTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = Prefs(app)
    private val store get() = MediaPlaybackStore(app)
    private val day = 24 * 60 * 60_000L

    /** In small steps: every frame of a movement comes, as on a screen. */
    private fun idle(ms: Long) { for (i in 0 until maxOf(1, ms / 16)) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(minOf(ms, 16))) }
    private fun until(what: () -> Boolean) { for (i in 1..200) { if (what()) return; Thread.sleep(25); idle(25) } }
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()
    private fun date(inDays: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(System.currentTimeMillis() + inDays * day))
    private fun next(inDays: Int, season: Int, episode: Int) = Episodes.Next(date(inDays), season, episode)

    private fun series(n: Int, name: String) = Pick(
        title = name, meta = "", overview = "", backdrop = "/panel$n.jpg", reason = "", trailer = "", logo = "", imdb = 0.0, year = "2025",
        genres = emptyList(), runtime = 0, kind = "tv", id = 660_000 + n, imdbId = "tt6600$n"
    ).also { p -> for (e in 1..2) { store.finish("tt6600$n:1:$e"); store.saveLast(p.key, "tt6600$n:1:$e") } }

    private lateinit var a: MainActivity
    private lateinit var close: () -> Unit

    /** The newest version another test's home has found online would be one notice more here. */
    private fun newest(n: Int) = Updater::class.java.let { u ->
        u.getDeclaredField("latest").apply { isAccessible = true }.set(Updater, n)
        u.getDeclaredField("url").apply { isAccessible = true }.set(Updater, if (n > 0) "http://127.0.0.1:9/x.apk" else null)
    }

    private fun home() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        newest(0)
        val c = Robolectric.buildActivity(MainActivity::class.java)
        c.create().start().postCreate(null).resume()
        a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        for (i in 1..30) { Thread.sleep(50); idle(50) }
        close = { a.finish(); c.pause().stop().destroy() }
    }

    @After fun tearDown() {
        if (::close.isInitialized) close()
        Net.onlyHosts = null
        BellBoxes.last = null
        PickFile.file(app).delete()
        prefs.watchlist = emptyList(); prefs.noticeSeenAt = ""; prefs.noticeHidden = ""; prefs.noticeShortcutsOff = emptySet()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private val menu get() = MainActivity::class.java.getDeclaredField("menu").apply { isAccessible = true }.get(a) as View?
    private fun open() { MainActivity::class.java.getDeclaredMethod("openNotices").apply { isAccessible = true }.invoke(a); idle(1_200) }
    private val on get() = a.window.decorView.findFocus()
    private fun words(v: View) = views(v).filterIsInstance<TextView>().filter { it.isShown && it.text.isNotBlank() }.map { it.text.toString() }
    private fun card(name: String) = views(menu!!).first { it.isFocusable && (it.contentDescription ?: "").endsWith(name) }
    private fun press(code: Int) {
        for (act in listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP)) a.window.decorView.dispatchKeyEvent(KeyEvent(act, code)).also { handled ->
            // As the window does for an arrow no view has taken.
            val way = when (code) { KeyEvent.KEYCODE_DPAD_UP -> View.FOCUS_UP; KeyEvent.KEYCODE_DPAD_DOWN -> View.FOCUS_DOWN; KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT; else -> View.FOCUS_RIGHT }
            if (!handled && act == KeyEvent.ACTION_DOWN) on?.focusSearch(way)?.requestFocus(way)
        }
        idle(700)
    }

    private fun three(): List<Pick> = listOf(
        series(1, "Çıkan Dizi").also { Episodes.own(it.id, next(-1, 1, 3), next(6, 1, 4)) },
        series(2, "Bugünkü Dizi").also { Episodes.own(it.id, next(-7, 1, 2), next(0, 1, 3)) },
        series(3, "Yarınki Dizi").also { Episodes.own(it.id, next(-6, 1, 2), next(1, 1, 3)) },
    ).also {
        prefs.watchlist = it
        val list = JSONObject().put("date", date(0)).put("picks", org.json.JSONArray())
        PickFile.file(app).writeText(list.toString()); PickFile.wrote(app, list)
    }

    @Test fun itOpensOnTheNewestAndSaysWhatMatters() {
        val (out, today) = three()
        home(); open()
        val said = words(menu!!)
        assertTrue("$said", "Çıkan Dizi dizisinin yeni bölümü çıktı, bugün Bugünkü Dizi var" in said)
        // Today's was read before: the remote starts on the one not seen yet.
        assertTrue("${on?.contentDescription}", on!!.contentDescription.endsWith(today.title))
        MainActivity::class.java.getDeclaredMethod("closeMenu", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, true)
        prefs.noticeSeenAt = JSONObject().put("ep:${today.key}:${date(0)}:0", System.currentTimeMillis()).toString()
        open()
        assertTrue("${on?.contentDescription}", on!!.contentDescription.endsWith(out.title))
        assertTrue("${words(on!!)}", words(on!!).containsAll(listOf("2. bölümü bitirdin", "İzle", "YENİ")))
        assertEquals("nothing of a card is cut", 0, words(on!!).count { it.endsWith("…") })
    }

    @Test fun theChosenCardGrowsAndTheOthersGiveWay() {
        three()
        home(); open()
        val first = on!!
        fun wide(v: View) = v.width * v.scaleX
        assertEquals(552f, wide(first), 1f)
        val second = card("Çıkan Dizi")
        assertEquals(552f * 0.8f, wide(second), 1f)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue(second.isFocused)
        assertEquals(552f, wide(second), 1f)
        assertEquals(552f * 0.8f, wide(first), 1f)
        // It stands where the first one stood: whole, at the panel's side room.
        val at = IntArray(2).also(second::getLocationOnScreen)
        assertEquals(1920 - 640 + 44, at[0])
        assertEquals("all have come to rest", emptyList<Float>(), views(menu!!).map { it.translationX }.filter { it != 0f })
    }

    @Test fun aBoxOpensItsPreviewAndTheListMakesRoom() {
        three()
        home(); open()
        val card = on!!
        val top = IntArray(2).also(card::getLocationOnScreen)[1]
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("Takvim", on!!.contentDescription)
        until { words(menu!!).any { it.startsWith("Bugün Bugünkü Dizi, yarın") } }
        assertTrue("${words(menu!!)}", "Bugün Bugünkü Dizi, yarın Yarınki Dizi" in words(menu!!))
        assertEquals("Bugün 1 bölüm", words(on!!).last())
        assertTrue(IntArray(2).also(card::getLocationOnScreen)[1] > top + 180)
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals("Hafta sonu", on!!.contentDescription)
        assertFalse("the week's line is gone", words(menu!!).any { "yarın Yarınki" in it })
        press(KeyEvent.KEYCODE_DPAD_DOWN)
        assertTrue("${on?.contentDescription}", on === card)
        assertEquals("the list is back in its place", top, IntArray(2).also(card::getLocationOnScreen)[1])
        // Up again: to the box one came from.
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("Hafta sonu", on!!.contentDescription)
        press(KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("Temizle", (on as TextView).text)
    }

    @Test fun clearedTheyCanBeHadBack() {
        three()
        home(); open()
        val clear = views(menu!!).filterIsInstance<TextView>().first { it.text == "Temizle" }
        clear.requestFocus()
        clear.performClick()
        until { "Her şey sakin" in words(menu!!) }
        idle(700)
        assertTrue("${words(menu!!)}", "Şu an yeni bir haber yok" in words(menu!!))
        assertEquals("Geri al", (on as TextView).text)
        on!!.performClick()
        idle(1_000)
        assertTrue("${words(menu!!)}", words(menu!!).any { it == "DİZİLERİN" })
        assertTrue(on!!.contentDescription.endsWith("Bugünkü Dizi"))
        // Cleared and left: they do not come back with the next count.
        clear.requestFocus(); clear.performClick()
        until { "Her şey sakin" in words(menu!!) }
        for (i in 1..30) { Thread.sleep(30); idle(30) }
        assertEquals(emptyList<String>(), words(menu!!).filter { it == "DİZİLERİN" })
        press(KeyEvent.KEYCODE_DPAD_RIGHT)
        assertTrue("the remote is on something of the panel", on != null && on!!.isShown && views(menu!!).contains(on))
    }

    /** Opened a second time all of it was read: nothing pink, and the bell has no number. */
    @Test fun whatWasShownIsRead() {
        three()
        home()
        val dot = MainActivity::class.java.getDeclaredField("bellDot").apply { isAccessible = true }.get(a) as TextView
        until { dot.visibility == View.VISIBLE }
        @Suppress("UNCHECKED_CAST") val list = MainActivity::class.java.getDeclaredField("bellList").apply { isAccessible = true }.get(a) as List<Notice>
        assertEquals("${list.map { "${it.id} quiet=${it.quiet}" }}", "2", dot.text)
        open()
        for (i in 1..20) { Thread.sleep(30); idle(30) }
        assertEquals(View.GONE, dot.visibility)
        MainActivity::class.java.getDeclaredMethod("closeMenu", Boolean::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, true)
        MainActivity::class.java.getDeclaredMethod("updateBell").apply { isAccessible = true }.invoke(a)
        for (i in 1..20) { Thread.sleep(30); idle(30) }
        assertEquals(View.GONE, dot.visibility)
    }
}
