package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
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
import java.io.File
import java.text.SimpleDateFormat
import java.time.Duration
import java.util.Calendar
import java.util.Locale

/**
 * 24 Aralık (kullanıcı: "eksik hatalı bişeyimiz var mı"): with a long name, a two-line story and five
 * faces, "Hafta sonu" had no room left for the words under its round buttons: half of "Fragman",
 * "Listeme ekle"… or none of it. In Kütüphanem a two-line name cut "Detaylar" and "Seçenekler".
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HeroLabelsTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val day = 24 * 60 * 60_000L

    @After fun tearDown() { Net.onlyHosts = null; Prefs(app).watchlist = emptyList() }

    private fun settle(n: Int = 40) = repeat(n) { Thread.sleep(8); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) }
    private fun views(v: View): List<View> =
        listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())

    private fun date(offset: Int) = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, offset) }.time)

    private val names = listOf(
        "Atom", "Avengers: Doomsday", "Açlık Oyunları: Hasatta Gündoğumu", "Hemme’nin Öldüğü Günlerden Biri",
        "Karayip Korsanları: Gizemli Denizlerde Son Yolculuk", "Pop Müziğin En Muhteşem Gecesi ve Ertesi Günü"
    )

    private fun film(i: Int, story: String = "Çoklu evrenler arasındaki sınırların giderek zayıfladığı bir dünyada eski dostlar yeniden bir araya gelir; bu kez karşılarında hiç beklemedikleri bir düşman vardır ve zaman hızla tükenmektedir.") = Pick(
        title = names[i % names.size], meta = "", overview = story, backdrop = "/b$i.jpg", reason = "", trailer = "abcdefghij$i", logo = "", imdb = 7.8, year = "2026",
        genres = listOf("Bilim-Kurgu", "Aksiyon"), runtime = 150, poster = "/p$i.jpg", id = 9_000 + i, provider = "Netflix", added = date(-2), release = date(-200), cert = "13+",
        cast = (1..5).map { CastMember("Oyuncu Soyadı$it", "", "/o$it.jpg") }, where = listOf("Netflix")
    )

    private fun <T : Activity> open(cls: Class<T>): Pair<ActivityController<T>, T> {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val c = Robolectric.buildActivity(cls)
        c.setup()
        settle(60)
        return c to c.get()
    }

    private fun words(v: View) = views(v).filterIsInstance<TextView>().firstOrNull { it.text.isNotBlank() }?.text?.toString()

    /** What is written on the page but cannot be read whole: cut by its own box or by one around it. */
    private fun cut(a: Activity, labels: List<String>): List<String> {
        val texts = views(a.window.decorView).filterIsInstance<TextView>().filter { it.isShown && it.text.toString() in labels }
        assertTrue("$labels on the page", texts.isNotEmpty())
        return texts.filter { t ->
            val seen = Rect()
            !t.getGlobalVisibleRect(seen) || seen.height() < (t.layout?.height ?: 0) || t.height < (t.layout?.height ?: 0)
        }.map { "${it.text}: ${it.height} of ${it.layout?.height}" }
    }

    private val round = listOf("Fragman", "Listeme ekle", "Listemde", "Programa ekle", "Detaylar", "Seçenekler")

    @Test fun theWeekendsButtonsKeepTheirWords() {
        File(app.filesDir, "pick.json").writeText(JSONObject().put("platforms", JSONArray().apply { for (i in names.indices) put(film(i).toJson()) }).toString())
        val (c, a) = open(WeekendActivity::class.java)
        views(a.window.decorView).first { it.isClickable && it.isShown && words(it) == "Başla" }.performClick()
        settle()
        val logo = WeekendActivity::class.java.getDeclaredField("logoView").apply { isAccessible = true }.get(a) as ImageView
        val title = WeekendActivity::class.java.getDeclaredField("title").apply { isAccessible = true }.get(a) as TextView
        val posters = WeekendActivity::class.java.getDeclaredField("posters").apply { isAccessible = true }.get(a) as ViewGroup
        val seen = ArrayList<String>()
        for (i in 0 until posters.childCount) {
            posters.getChildAt(i).requestFocus()
            settle(12)
            seen.add(title.text.toString())
            assertEquals(title.text.toString(), emptyList<String>(), cut(a, round))
            // Its story stays, and so do the faces: nothing is thrown away to make room.
            assertTrue("faces of ${title.text}", (WeekendActivity::class.java.getDeclaredField("cast").apply { isAccessible = true }.get(a) as View).isShown)
        }
        assertEquals(names.toSet(), seen.toSet())
        // The film's logo in place of its name, as tall as it may be.
        HomeLook.logo(logo, Bitmap.createBitmap(620, 300, Bitmap.Config.ARGB_8888), Ui(a), LogoName.Place.LIST)
        LogoName.came(title, logo)
        WeekendActivity::class.java.getDeclaredMethod("fitText").apply { isAccessible = true }.invoke(a)
        settle(12)
        assertTrue(logo.isShown)
        assertEquals("with a logo", emptyList<String>(), cut(a, round))
        // A square one was made much smaller for want of a little room: the lines come closer first (25 Aralık).
        HomeLook.logo(logo, Bitmap.createBitmap(600, 400, Bitmap.Config.ARGB_8888), Ui(a), LogoName.Place.LIST)
        LogoName.came(title, logo)
        WeekendActivity::class.java.getDeclaredMethod("fitText").apply { isAccessible = true }.invoke(a)
        settle(12)
        val whole = (logo.getTag(R.id.lexia_logo_size) as Pair<*, *>).second as Int
        assertTrue("${logo.height} of $whole", logo.height >= whole * 0.78f)
        assertEquals("with a square logo", emptyList<String>(), cut(a, round))
        c.pause().stop().destroy()
    }

    /**
     * The logo comes, then the picture's colour, and the words are fitted for each: the second time
     * the logo was still measured at its small size, so it was let grow again, over the buttons' names.
     */
    @Test fun theColourAfterTheLogoLeavesTheWordsWhole() {
        File(app.filesDir, "pick.json").writeText(JSONObject().put("platforms", JSONArray().apply { for (i in names.indices) put(film(i).toJson()) }).toString())
        val (c, a) = open(WeekendActivity::class.java)
        views(a.window.decorView).first { it.isClickable && it.isShown && words(it) == "Başla" }.performClick()
        settle()
        val field = { n: String -> WeekendActivity::class.java.getDeclaredField(n).apply { isAccessible = true }.get(a) }
        val logo = field("logoView") as ImageView
        val title = field("title") as TextView
        val colour = WeekendActivity::class.java.getDeclaredMethod("applyTint", Int::class.java).apply { isAccessible = true }
        HomeLook.logo(logo, Bitmap.createBitmap(620, 300, Bitmap.Config.ARGB_8888), Ui(a), LogoName.Place.LIST)
        LogoName.came(title, logo)
        WeekendActivity::class.java.getDeclaredMethod("fitText").apply { isAccessible = true }.invoke(a)
        settle(12)
        val tall = logo.height
        for (again in 1..3) {
            colour.invoke(a, 0xFF3366AA.toInt())
            settle(12)
            // Whatever asks the logo for its size next.
            logo.requestLayout()
            settle(12)
            assertEquals("colour $again", emptyList<String>(), cut(a, round))
            assertEquals("the logo keeps its size, colour $again", tall, logo.height)
            assertEquals("the story keeps its two lines, colour $again", 2, (field("about") as TextView).maxLines)
        }
        c.pause().stop().destroy()
    }

    /** Ayarlar › Yazı boyu at its largest: everything is taller, the buttons' words still whole. */
    @Test fun withTheLargestLettersToo() {
        Prefs(app).textSize = 3
        try {
            File(app.filesDir, "pick.json").writeText(JSONObject().put("platforms", JSONArray().apply { for (i in names.indices) put(film(i).toJson()) }).toString())
            Prefs(app).watchlist = names.indices.map { film(it) }
            val (w, a) = open(WeekendActivity::class.java)
            views(a.window.decorView).first { it.isClickable && it.isShown && words(it) == "Başla" }.performClick()
            settle()
            val posters = WeekendActivity::class.java.getDeclaredField("posters").apply { isAccessible = true }.get(a) as ViewGroup
            for (i in 0 until posters.childCount) {
                posters.getChildAt(i).requestFocus()
                settle(12)
                assertEquals("Hafta sonu $i", emptyList<String>(), cut(a, round))
            }
            w.pause().stop().destroy()
            val (c, b) = open(WatchHistoryActivity::class.java)
            for (card in views(b.window.decorView).filter { it.isFocusable && it.getTag(R.id.lexia_pick) != null }) {
                card.requestFocus()
                settle(12)
                assertEquals("Kütüphanem", emptyList<String>(), cut(b, round))
            }
            c.pause().stop().destroy()
        } finally {
            Prefs(app).textSize = 1
        }
    }

    @Test fun kutuphanemsButtonsKeepTheirWords() {
        Prefs(app).watchlist = names.indices.map { film(it) }
        File(app.filesDir, "pick.json").writeText(JSONObject().toString())
        val (c, a) = open(WatchHistoryActivity::class.java)
        val title = WatchHistoryActivity::class.java.getDeclaredField("heroTitle").apply { isAccessible = true }.get(a) as TextView
        val cards = views(a.window.decorView).filter { it.isFocusable && it.getTag(R.id.lexia_pick) != null }
        val seen = HashSet<String>()
        for (card in cards) {
            card.requestFocus()
            settle(12)
            seen.add(title.text.toString())
            assertEquals(title.text.toString(), emptyList<String>(), cut(a, round))
            // The film's colour comes a little later and spreads the name's letters.
            WatchHistoryActivity::class.java.getDeclaredMethod("applyTint", Int::class.javaPrimitiveType).apply { isAccessible = true }.invoke(a, 0xFFCC8844.toInt())
            settle(6)
            assertEquals("${title.text} in colour", emptyList<String>(), cut(a, round))
        }
        assertEquals(names.toSet(), seen)
        c.pause().stop().destroy()
    }
}
