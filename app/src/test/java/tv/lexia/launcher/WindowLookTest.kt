package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowDialog
import java.time.Duration
import kotlin.math.abs

/** The small windows and guides look as the rest of LeXia (kullanıcı, 25 Aralık: "görünümleri eşlemediğimiz yer kalmamalı"). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class WindowLookTest {
    private val warm = Color.rgb(217, 161, 91)

    @Before fun setUp() = androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
    @After fun tearDown() { ShadowDialog.getLatestDialog()?.dismiss(); Fx.lite = false; Net.onlyHosts = null }

    private fun idle(ms: Long) { for (i in 0 until ms / 16) shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()
    private fun page(): Activity = Robolectric.buildActivity(Activity::class.java).setup().get().also { a ->
        a.window.decorView.background = ColorDrawable(warm); idle(100)
    }
    private val window: View get() { idle(600); return ShadowDialog.getLatestDialog().window!!.decorView }
    private fun words(root: View, s: String) = views(root).filterIsInstance<TextView>().first { it.text.toString() == s }
    private fun card() = views(window).first { it.background is LiquidGlass && (it.background as LiquidGlass).film != 0 || it.background is LiquidGlass && it.width >= 760 }
    private fun shot(g: LiquidGlass, w: Int, h: Int) = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { g.setBounds(0, 0, w, h); g.draw(Canvas(it)) }
    private fun warmth(c: Int) = Color.red(c) - Color.blue(c)

    /** As the player's lists and the bell's panel: the film's light falls in from the upper left, in the plate's own paint. */
    @Test fun theGlassTakesTheFilmsLight() {
        val plain = LiquidGlass(Color.parseColor("#F21C1C21"), 28f, 2f)
        val lit = LiquidGlass(Color.parseColor("#F21C1C21"), 28f, 2f).apply { film = warm }
        val a = shot(plain, 760, 600); val b = shot(lit, 760, 600)
        assertTrue("${warmth(b.getPixel(90, 40))}", warmth(b.getPixel(90, 40)) > warmth(a.getPixel(90, 40)) + 14)
        assertTrue("gone at the foot", abs(warmth(b.getPixel(740, 580)) - warmth(a.getPixel(740, 580))) <= 3)
        assertEquals("as solid as before", Color.alpha(a.getPixel(380, 500)), Color.alpha(b.getPixel(380, 500)))
        lit.alpha = 0
        assertEquals(0, Color.alpha(shot(lit, 760, 600).getPixel(90, 300)))
    }

    @Test fun everyWindowHasIt() {
        val a = page()
        val open = listOf<Pair<String, () -> Unit>>(
            "list" to { Dialogs.choose(a, "Süz", listOf("Tür", "Süre")) {} },
            "question" to { Dialogs.confirm(a, "Silinsin mi?", "Geri alınamaz.") {} },
            "message" to { Dialogs.message(a, "Duyuru", "Bir satır.") },
        )
        for ((name, show) in open) {
            show()
            var tries = 0
            while (tries++ < 100 && (card().background as LiquidGlass).film == 0) Thread.sleep(20)
            val f = (card().background as LiquidGlass).film
            assertTrue("$name: $f", f != 0 && Color.red(f) > Color.blue(f) + 40)
            ShadowDialog.getLatestDialog().dismiss()
        }
    }

    @Test fun aLongValueLeavesTheNameWhole() {
        Dialogs.list(page(), "Süz", listOf("Tür" to "Tüm türler", "Hazır seçimler" to "Kısa filmler, az bilinenler, komediler, belgeseller")) {}
        val name = words(window, "Hazır seçimler")
        assertEquals(0, name.layout.getEllipsisCount(0))
        val value = views(window).filterIsInstance<TextView>().first { it.text.startsWith("Kısa") }
        assertEquals("one line", 1, value.lineCount)
        assertTrue(value.width > 100)
    }

    @Test fun aQuestionReadsAsAMessage() {
        val a = page()
        Dialogs.message(a, "Bir", "Açıklama burada.")
        val m = words(window, "Açıklama burada.").let { it.currentTextColor to it.textSize }
        ShadowDialog.getLatestDialog().dismiss()
        var yes = 0
        Dialogs.confirm(a, "Bir", "Açıklama şurada.") { yes++ }
        assertEquals(m, words(window, "Açıklama şurada.").let { it.currentTextColor to it.textSize })
        words(window, "Vazgeç").performClick(); assertEquals(0, yes)
        Dialogs.confirm(a, "Bir", "Açıklama şurada.") { yes++ }
        words(window, "Evet").performClick(); assertEquals(1, yes)
    }

    @Test fun theTicketsTimeStandsInTheMiddle() {
        val a = page()
        val film = Pick(title = "Deneme", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "", imdb = 0.0, year = "2025", genres = emptyList(), runtime = 0, kind = "movie", id = 1)
        val t = Ticket.build(a, Ui(a), film, System.currentTimeMillis())
        a.setContentView(t.view); idle(200)
        fun middle(v: TextView) = v.left + v.totalPaddingLeft + v.layout.getLineLeft(0) + v.layout.getLineWidth(0) / 2
        val lines = views(t.stub).filterIsInstance<TextView>()
        for (l in lines) assertEquals(l.text.toString(), t.stub.width / 2f, middle(l), 5f)
    }

    /** The button under the remote grows: no box round it may cut its edge. */
    private fun whole(root: View, v: View) {
        var child: View = v; var p = v.parent as? ViewGroup
        val gx = v.width * 0.06f; val gy = v.height * 0.06f
        val at = IntArray(2); v.getLocationInWindow(at)
        val x = at[0].toFloat(); val y = at[1].toFloat()
        while (p != null && child !== root) {
            val b = IntArray(2); p.getLocationInWindow(b)
            val pad = p.clipToPadding && (p.paddingLeft + p.paddingTop + p.paddingRight + p.paddingBottom) > 0
            if (pad) assertTrue("${p.javaClass.simpleName} cuts ${(v as? TextView)?.text}",
                x - gx >= b[0] + p.paddingLeft && y - gy >= b[1] + p.paddingTop && x + v.width + gx <= b[0] + p.width - p.paddingRight && y + v.height + gy <= b[1] + p.height - p.paddingBottom)
            // And no box a grown one passes the edges of, inside one that keeps its children in.
            if ((p.parent as? ViewGroup)?.clipChildren == true) assertTrue("the edge of ${p.javaClass.simpleName} cuts ${(v as? TextView)?.text}",
                x - gx >= b[0] && y - gy >= b[1] && x + v.width + gx <= b[0] + p.width && y + v.height + gy <= b[1] + p.height)
            child = p; p = p.parent as? ViewGroup
        }
    }

    @Test fun noWindowCutsItsButtons() {
        val a = page()
        val film = Pick(title = "Deneme", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "", imdb = 0.0, year = "2025", genres = emptyList(), runtime = 0, kind = "movie", id = 1)
        for ((name, show) in listOf<Pair<String, () -> Unit>>(
            "Evet" to { Dialogs.confirm(a, "Silinsin mi?", "Geri alınamaz.") {} },
            "Vazgeç" to { Dialogs.confirm(a, "Silinsin mi?", "Geri alınamaz.") {} },
            "Tamam" to { Dialogs.message(a, "Duyuru", "Bir satır.") },
            "Tamam" to { Ticket.show(a, film, System.currentTimeMillis()) },
        )) { show(); whole(window, words(window, name)); ShadowDialog.getLatestDialog().dismiss() }
    }

    @Test fun theFirstStepsButtonIsWholeAndItsMarkStandsByItsWord() {
        val a = Robolectric.buildActivity(SetupActivity::class.java).setup().get(); idle(400)
        val b = words(a.window.decorView, "Başla")
        whole(a.window.decorView, b)
        val gap = b.totalPaddingLeft + b.layout.getLineLeft(0) - (b.paddingLeft + b.compoundDrawables[0].bounds.width())
        assertEquals(b.compoundDrawablePadding.toFloat(), gap, 6f)
        a.finish()
    }

    /** "Güncelleme gerekli": a full page over the home screen. */
    @Test fun theUpdateWallsButtonIsWhole() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(ApplicationProvider.getApplicationContext<Application>()).setupDone = true
        val a = Robolectric.buildActivity(MainActivity::class.java).setup().get(); idle(400)
        MainActivity::class.java.getDeclaredMethod("showUpdateWall").apply { isAccessible = true }.invoke(a); idle(400)
        whole(a.window.decorView, words(a.window.decorView, "Şimdi güncelle"))
        a.finish()
    }

    @Test fun theGuidesCardsAreOfOneHeight() {
        val a = Robolectric.buildActivity(HomeGuideActivity::class.java).setup().get(); idle(400)
        val cards = views(a.window.decorView).filter { it.background is LiquidGlass && it.width > 300 && it.height > 150 }
        assertTrue("${cards.size}", cards.size >= 2)
        assertEquals("${cards.map { it.height }}", 1, cards.map { it.height }.distinct().size)
        whole(a.window.decorView, words(a.window.decorView, "Ayarları aç"))
        a.finish()
    }
}
