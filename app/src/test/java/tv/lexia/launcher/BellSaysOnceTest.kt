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
    private var inCinemas: List<Pick> = emptyList()
    private fun home(): MainActivity = Robolectric.buildActivity(MainActivity::class.java).get().also { a ->
        fun set(name: String, value: Any) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(a, value)
        set("ui", Ui(a)); set("prefs", Prefs(a)); set("platformList", onPlatforms); set("soon", inCinemas)
    }
    @Suppress("UNCHECKED_CAST")
    private fun bell(): List<Notice> = MainActivity::class.java.getDeclaredMethod("notices").apply { isAccessible = true }.invoke(home()) as List<Notice>
    private fun of(title: String) = bell().filter { title in it.title }
    private fun seen(vararg ids: Pair<String, Long>) { prefs.noticeSeenAt = JSONObject().apply { ids.forEach { (id, at) -> put(id, at) } }.toString() }
    private fun isNew(n: Notice) = n.isNew(NoticeLog.read(prefs.noticeSeenAt))
    private fun hide(n: Notice, whole: Boolean) = MainActivity::class.java.getDeclaredMethod("hideNotices", List::class.java, Boolean::class.javaPrimitiveType)
        .apply { isAccessible = true }.invoke(home(), listOf(n), whole)

    @After fun tearDown() {
        prefs.watchlist = emptyList(); prefs.noticeSeenAt = ""; prefs.noticeHidden = ""; prefs.noticeToldAt = ""; prefs.platforms = emptySet(); prefs.noticeOnlyMine = true
    }

    @Test fun aCountdownThatWasReadIsNotNew() {
        val p = film(1, "Beklenen", date(2))
        prefs.watchlist = listOf(p)
        assertTrue(isNew(of("Beklenen").single()))
        // Read when it said "3 gün sonra", a moment ago: it stays for the rest of the day, without the mark.
        seen("rel:${p.key}:${p.release}:3" to now - 60_000)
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

    private fun arrival(n: Int, title: String, vararg on: Pair<String, String>) = Pick.from(film(n, title).toJson().put("poster", "/afis.jpg")
        .put("provider", on.last().first).put("added", on.last().second)
        .put("on", org.json.JSONArray().apply { on.forEach { (p, d) -> put(JSONObject().put("p", p).put("d", d)) } }))
    private fun platforms() = bell().filter { it.id.startsWith("plat:") }.associate { it.title to it.films.map { f -> f.title }.toSet() }

    /** kullanıcı, 26 Aralık: "bazı filmler yeni platforma girmiş gibi falan eksik yanlış bildirmeler var". */
    @Test fun onlyWhatIsNewToTheOwnersPlatforms() {
        onPlatforms = listOf(
            arrival(20, "Eskiden Bende", "Prime Video" to "", "TV+" to date(0)),
            arrival(21, "Gerçekten Yeni", "TV+" to date(0)),
            arrival(22, "İkisinde Yeni", "TV+" to date(0), "HBO Max" to date(-1)))
        prefs.platforms = setOf("Prime Video", "TV+")
        assertEquals(mapOf("TV+'ta 2 yeni yapım" to setOf("Gerçekten Yeni", "İkisinde Yeni")), platforms())
        prefs.platforms = setOf("HBO Max")
        assertEquals(mapOf("HBO Max'ta 1 yeni yapım" to setOf("İkisinde Yeni")), platforms())
        prefs.platforms = setOf("TV+")
        assertEquals(setOf("Eskiden Bende", "Gerçekten Yeni", "İkisinde Yeni"), platforms().values.single())
    }

    /** 90 of 123 arrivals could be told on one day only: with the TV off that day they were never told. */
    @Test fun aDayWithTheTvOffLosesNothing() {
        prefs.platforms = setOf("Netflix")
        onPlatforms = listOf(arrival(23, "Üç Gün Önce", "Netflix" to date(-3)), arrival(24, "Geçen Hafta", "Netflix" to date(-7)))
        assertEquals(setOf("Üç Gün Önce"), platforms().values.single())
        // Seen, it is over the next day.
        seen(*bell().single { it.id.startsWith("plat:") }.about.map { it to now - day - 60_000 }.toTypedArray())
        assertEquals(emptyMap<String, Set<String>>(), platforms())
    }

    /** An app's badge said "bugün yeni" of the whole month. */
    @Test fun anAppsNewsIsWhatCameNow() {
        val said = MainActivity::class.java.getDeclaredMethod("justCame", List::class.java).apply { isAccessible = true }
            .invoke(home(), listOf(arrival(25, "Dün", "Netflix" to "", "TV+" to date(-1)), arrival(26, "Geçen Hafta", "TV+" to date(-7)), arrival(27, "Günü Yok", "TV+" to "")))
        assertEquals(mapOf("TV+" to listOf("Dün")), (said as Map<*, *>).mapValues { (_, films) -> (films as List<*>).map { (it as Pick).title } })
    }

    // ---------- Read once, for good (kullanıcı, 30 Aralık: "okuduğum halde her gün aynı şekilde bildiri veriyor") ----------

    /** What the bell's page does once it is shown: all of it is read ([at]). */
    private fun read(list: List<Notice>, at: Long) { prefs.noticeSeenAt = NoticeLog.write(NoticeLog.read(prefs.noticeSeenAt) + list.flatMap { it.about }.associateWith { at }) }

    /** The catalogue shows another picture of a film on nine to twelve titles a day: it was a new film to the bell. */
    @Test fun aFilmWithAnotherPictureIsNotNewsAgain() {
        prefs.platforms = setOf("Netflix")
        prefs.noticeOnlyMine = false
        fun platform(picture: String) = listOf(Pick.from(film(30, "Resmi Değişen").toJson().put("backdrop", picture).put("poster", "/afis.jpg").put("provider", "Netflix").put("added", date(-1))))
        onPlatforms = platform("/eski.jpg")
        inCinemas = listOf(Pick.from(film(31, "Vizyona Giren", date(2)).toJson().put("backdrop", "/once.jpg")))
        assertEquals(1, of("Netflix").size)
        assertTrue(isNew(of("Vizyona Giren").single()))
        read(bell(), now - day - 60_000)
        onPlatforms = platform("/yeni.jpg")
        inCinemas = listOf(Pick.from(film(31, "Vizyona Giren", date(2)).toJson().put("backdrop", "/sonra.jpg")))
        assertEquals("told again under its new picture", emptyList<String>(), bell().map { it.title })
    }

    /** A countdown stood in the bell every day until its film was out, read or not. */
    @Test fun aCountdownThatWasReadComesBackOnItsDayOnly() {
        val p = film(32, "Sayılan", date(2))
        prefs.watchlist = listOf(p)
        read(of("Sayılan"), now - day - 60_000)
        assertEquals("read yesterday", emptyList<String>(), of("Sayılan").map { it.title })
        // Its day: once more, and that day only.
        val out = film(33, "Günü Gelen", date(0))
        prefs.watchlist = listOf(out)
        seen("rel:${out.key}:${out.release}:1" to now - day - 60_000)
        assertTrue(isNew(of("Günü Gelen").single()))
    }

    /** What was read before 342 was written under the picture: it stays read. */
    @Test fun whatWasReadBeforeTheUpdateStaysRead() {
        val p = Pick.from(film(34, "Eskiden Okunan").toJson().put("provider", "Netflix").put("added", date(-1)).put("poster", "/afis.jpg"))
        val q = film(35, "Yakında", date(3))
        val old = JSONObject().put("plat:Netflix:${p.key}", now - 60_000).put("soon:${q.key}:${q.release}", now - 60_000).put("home", now - 60_000).toString()
        val told = NoticeLog.renamed(old, listOf(p, q))
        assertEquals(setOf("plat:Netflix:${NoticeLog.name(p)}", "soon:${NoticeLog.name(q)}:${q.release}", "home"), NoticeLog.read(told!!).keys)
        assertEquals("nothing left to rename", null, NoticeLog.renamed(told, listOf(p, q)))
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
