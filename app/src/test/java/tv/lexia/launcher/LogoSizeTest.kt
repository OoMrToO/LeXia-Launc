package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * A title logo fills the place it is given, whatever size its file has (22 Aralık: a file wider than
 * its place came out 320 wide), and is never asked smaller than it is drawn. The cards of a home row
 * stand level.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LogoSizeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val fetch = Img.fetch
    private val disk = Net.diskCache

    @After
    fun restore() {
        Img.fetch = fetch
        Img.start = null
        Img.clear()
        Net.diskCache = disk
    }

    /** [w] wide as a PNG kept on disk under [url], read back as the app reads it, [ask] wide. */
    private fun read(url: String, w: Int, ask: Int): Bitmap {
        val dir = File(app.cacheDir, "logos").apply { mkdirs() }
        Net.diskCache = dir
        val png = ByteArrayOutputStream()
        Bitmap.createBitmap(w, w / 4, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) }.compress(Bitmap.CompressFormat.PNG, 100, png)
        File(dir, url.hashCode().toUInt().toString(16) + "_" + url.length).writeBytes(png.toByteArray())
        return Net.bitmap(url, ask, false)!!
    }

    /** How wide [b] comes out in a view as the film page's logo: as wide as it wants, at most [max]. */
    private fun shown(b: Bitmap, max: Int): Int {
        val v = ImageView(app)
        v.adjustViewBounds = true
        v.maxWidth = max
        v.maxHeight = 230
        v.setImageBitmap(b)
        val room = View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.AT_MOST)
        v.measure(room, room)
        return v.measuredWidth
    }

    @Test
    fun aLogoFillsItsPlaceWhateverItsFile() {
        for (w in listOf(780, 1000, 1715, 3000)) assertEquals("$w wide file", 760, shown(read("https://image.tmdb.org/t/p/w1280/a$w.png", w, 760), 760))
        assertEquals(360, shown(read("https://image.tmdb.org/t/p/w500/b.png", 500, 360), 360))
        // Never drawn wider than it is.
        assertEquals(500, shown(read("https://image.tmdb.org/t/p/w500/c.png", 500, 620), 620))
    }

    @Test
    fun aLogoIsAskedAtLeastAsWideAsItIsDrawn() {
        for ((drawn, size) in listOf(300 to "w500", 500 to "w500", 560 to "w780", 760 to "w780", 1120 to "w1280")) {
            assertEquals(size, Img.logoSize(drawn))
            assertTrue(size.drop(1).toInt() >= drawn)
        }
    }

    @Test
    fun aLogoWhoseLargerCopyDoesNotComeIsAskedAtTheUsualSize() {
        val asked = ArrayList<String>()
        Img.start = { _, job -> job.run() }
        Img.fetch = { url, _, _, _ ->
            asked.add(url.substringAfter("/t/p/"))
            if ("/w500/" in url) Bitmap.createBitmap(500, 125, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.WHITE) } else null
        }
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        var came: Boolean? = null
        Img.load(a, "w780", "/l.png", 720, ImageView(a), opaque = false, logo = true) { came = it }
        org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
        assertEquals(listOf("w780/l.png", "w500/l.png"), asked)
        assertEquals(true, came)
    }

    // ---------- The home screen's rows ----------

    private fun film(title: String, id: Int) = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 7.5, year = "2024", genres = listOf("Dram"), runtime = 120, poster = "", id = id
    )

    @Test
    fun theCardsOfAHomeRowStandLevel() {
        val home = Robolectric.buildActivity(MainActivity::class.java).get()
        fun set(n: String, v: Any) = MainActivity::class.java.getDeclaredField(n).apply { isAccessible = true }.set(home, v)
        val ui = Ui(home)
        set("ui", ui)
        set("prefs", Prefs(home))
        fun call(n: String, types: List<Class<*>>, vararg args: Any): Any? =
            MainActivity::class.java.getDeclaredMethod(n, *types.toTypedArray()).apply { isAccessible = true }.invoke(home, *args)
        val str = String::class.java
        val yes = Boolean::class.javaPrimitiveType!!
        fun tops(row: android.widget.LinearLayout, cards: List<View>): List<Int> {
            cards.forEach { row.addView(it) }
            val free = View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED)
            row.measure(free, free)
            row.layout(0, 0, row.measuredWidth, row.measuredHeight)
            return cards.map { it.top }
        }
        fun poster(id: Int, line: String): View {
            val film = film("Film", id)
            val face = call("faceOf", listOf(Pick::class.java), film)!!
            return call("posterCard", listOf(Pick::class.java, str, str, str, face.javaClass, Int::class.javaPrimitiveType!!), film, "local", "", line, face, 0) as View
        }
        fun listed(id: Int, next: Boolean) = call("shelfCard", listOf(Pick::class.java, yes), film("Film", id), next) as View
        fun library() = call("libraryCard", listOf(yes), true) as View

        // One with a line under it, one without.
        @Suppress("UNCHECKED_CAST")
        val row = (call("topBlock", listOf(str), "SATIR") as Pair<View, android.widget.LinearLayout>).second
        assertEquals(listOf(0, 0), tops(row, listOf(poster(1, "Dram"), poster(2, ""))))
        // Listem: Kütüphanem level with the films, also beside the larger "Sıradaki".
        assertEquals(listOf(0, 0), tops(ui.hbox(), listOf(listed(3, false), library())))
        tops(ui.hbox(), listOf(listed(4, true), listed(5, false), library())).let { assertEquals(it[1], it[2]) }
    }
}
