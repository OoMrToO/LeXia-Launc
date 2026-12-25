package tv.lexia.launcher

import android.app.Application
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
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The bell from one day to the next (kullanıcı, 25 Aralık: "sürekli her gün aynı bildirimi atabiliyor bazen"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BellSaysOnceTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val prefs get() = Prefs(app)
    private val day = 24 * 60 * 60_000L
    private val now get() = System.currentTimeMillis()
    private fun date(inDays: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).apply { timeZone = TimeZone.getTimeZone("Europe/Istanbul") }.format(Date(now + inDays * day))

    private fun film(n: Int, title: String, release: String = date(-200)) = Pick(
        title = title, meta = "", overview = "", backdrop = "/bir$n.jpg", reason = "", trailer = "", logo = "", imdb = 7.0,
        year = "2026", genres = emptyList(), runtime = 120, id = 990_000 + n, imdbId = "tt9900$n", release = release)

    private var onPlatforms: List<Pick> = emptyList()
    private fun home(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).get().also { a ->
        fun set(name: String, value: Any) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(a, value)
        set("ui", Ui(a)); set("prefs", Prefs(a)); set("platformList", onPlatforms)
    }
    @Suppress("UNCHECKED_CAST")
    private fun bell(): List<Notice> = MainActivity::class.java.getDeclaredMethod("notices").apply { isAccessible = true }.invoke(home()) as List<Notice>
    private fun of(title: String) = bell().filter { title in it.title }
    private fun seen(vararg ids: Pair<String, Long>) { prefs.noticeSeenAt = JSONObject().apply { ids.forEach { (id, at) -> put(id, at) } }.toString() }
    private fun isNew(n: Notice) = n.isNew(NoticeLog.read(prefs.noticeSeenAt))
    private fun hide(n: Notice, whole: Boolean) = MainActivity::class.java.getDeclaredMethod("hideNotices", List::class.java, Boolean::class.javaPrimitiveType)
        .apply { isAccessible = true }.invoke(home(), listOf(n), whole)

    @After fun tearDown() {
        prefs.watchlist = emptyList(); prefs.noticeSeenAt = ""; prefs.noticeHidden = ""; prefs.noticeToldAt = ""; prefs.platforms = emptySet()
    }

    @Test fun aCountdownReadYesterdayIsNotNewToday() {
        val p = film(1, "Beklenen", date(2))
        prefs.watchlist = listOf(p)
        assertTrue(isNew(of("Beklenen").single()))
        // Read yesterday, when it said "3 gün sonra".
        seen("rel:${p.key}:${p.release}:3" to now - day)
        val today = of("Beklenen").single()
        assertEquals("2 gün sonra vizyonda: Beklenen", today.title)
        assertFalse(isNew(today))
        // Its day is another thing.
        val out = film(2, "Bugünkü", date(0))
        prefs.watchlist = listOf(out)
        seen("rel:${out.key}:${out.release}:1" to now - day)
        assertTrue(isNew(of("Bugünkü").single()))
    }

    @Test fun putAwayItStaysAway() {
        val p = film(3, "Gizlenen", date(2))
        prefs.watchlist = listOf(p)
        prefs.noticeHidden = JSONObject().put("rel:${p.key}:${p.release}:3", now - day).toString()
        assertEquals("put away yesterday", emptyList<String>(), of("Gizlenen").map { it.title })
        // "Temizle" says no more until the day; "Bunu gizle" not then either.
        for ((n, whole) in listOf(4 to false, 5 to true)) {
            val q = film(n, "Günü Gelen $n", date(0))
            prefs.noticeHidden = ""
            prefs.watchlist = listOf(q)
            hide(Notice("rel:${q.key}:${q.release}:2", 0, "", "") {}, whole)
            assertEquals("whole: $whole", if (whole) 0 else 1, of("Günü Gelen $n").size)
        }
    }

    /** One film more on a platform told all the others again. */
    @Test fun aPlatformTellsEachTitleOnce() {
        prefs.platforms = setOf("Netflix")
        fun list(vararg p: Pick) {
            onPlatforms = p.map { Pick.from(it.toJson().put("provider", "Netflix").put("added", date(0)).put("poster", "/afis.jpg")) }
        }
        val (one, two, three) = listOf(film(6, "Birinci"), film(7, "İkinci"), film(8, "Üçüncü"))
        list(one, two)
        val first = bell().single { it.id.startsWith("plat:") }
        assertEquals(setOf("Birinci", "İkinci"), first.films.map { it.title }.toSet())
        assertTrue(isNew(first))
        // Read the day before; today there is one more.
        seen(*first.about.map { it to now - day - 60_000 }.toTypedArray())
        assertEquals("read: gone the next day", 0, bell().count { it.id.startsWith("plat:") })
        list(one, two, three)
        val again = bell().single { it.id.startsWith("plat:") }
        assertEquals(listOf("Üçüncü"), again.films.map { it.title })
        assertTrue(isNew(again))
    }

    @Test fun whatTheStripAtTheTopSays() {
        val p = film(9, "Dune")
        assertEquals("Dune" to "Türkçe dublajı çıktı", Notice("dub:x", 0, "Türkçe dublajı çıktı: Dune", "Dublajlı kaynağı bulundu.", pick = p) {}.said)
        assertEquals("Dune" to "Yeni bölüm çıktı  ·  1. sezon 3. bölüm",
            Notice("new:x:1:3", 0, "Yeni bölüm çıktı: Dune", "1. sezon 3. bölüm", pick = p, series = true, toWatch = true) {}.said)
        assertEquals("Dune" to "Yarın yeni bölüm  ·  1. sezon 3. bölüm",
            Notice("ep:x:2026-12-26:1", 0, "Yarın yeni bölüm: Dune", "1. sezon 3. bölüm", days = 1, pick = p, series = true) {}.said)
        assertEquals("Dune" to "4. bölüm fragmanı çıktı", Notice("eptrailer:v", 0, "Dune  ·  4. bölüm fragmanı çıktı", "x", pick = p, series = true) {}.said)
        assertEquals("Netflix'te 3 yeni yapım" to "Bir, İki", Notice("plat:Netflix:1", 0, "Netflix'te 3 yeni yapım", "Bir, İki") {}.said)
    }
}
