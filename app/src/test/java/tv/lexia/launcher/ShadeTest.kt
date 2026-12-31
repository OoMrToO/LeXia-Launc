package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.os.Looper
import android.view.View
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import kotlin.math.abs

/**
 * 24 Aralık ("görselliği ileri taşı, TV'yi kastırma"): the four to six shades every page laid over the
 * film's picture are one now. Here they are, each drawn over the screen as before, held against the one
 * that replaced them: the viewer must not see a difference. Since 25 Aralık each falls in one soft curve
 * through its steps: with straight lines between them its end showed as a line on a bright sky.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ShadeTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val ui by lazy { Ui(app) }
    private val w = 1920
    private val h = 1080

    /** One of the old layers: what it drew, where, and how lit it was. */
    private class Old(val d: Drawable, val l: Int, val t: Int, val r: Int, val b: Int, val alpha: Float = 1f)

    /** The [steps] from the edge inward in one curve (cubic Hermite; at a step the harmonic mean of the falls beside it, at its end flat), as [n] colours. */
    private fun soft(steps: IntArray, rgb: Int, n: Int = 33): IntArray {
        val falls = steps.toList().zipWithNext { a, b -> (b - a).toDouble() }
        val slopes = steps.indices.map { k ->
            if (k == steps.lastIndex) 0.0 else if (k == 0) falls[0] else falls[k - 1].let { a -> falls[k].let { b -> if (a * b <= 0) 0.0 else 2 / (1 / a + 1 / b) } }
        }
        return IntArray(n) {
            val at = it * (steps.size - 1.0) / (n - 1)
            val k = at.toInt().coerceAtMost(steps.size - 2)
            val t = at - k
            val a = (2 * t * t * t - 3 * t * t + 1) * steps[k] + (t * t * t - 2 * t * t + t) * slopes[k] +
                (3 * t * t - 2 * t * t * t) * steps[k + 1] + (t * t * t - t * t) * slopes[k + 1]
            Color.argb(Math.round(a).toInt(), Color.red(rgb), Color.green(rgb), Color.blue(rgb))
        }
    }

    /** From the edge the shade stands on ([o]'s first side) inward. */
    private fun g(o: GradientDrawable.Orientation, vararg a: Int, rgb: Int = 0) = GradientDrawable(o, soft(a, rgb))

    private fun round(x: Float, y: Float, reach: Float, vararg a: Int) = GradientDrawable().apply {
        gradientType = GradientDrawable.RADIAL_GRADIENT
        colors = soft(a, 0)
        gradientRadius = w * reach
        setGradientCenter(x, y)
    }

    private fun screen(ground: Int, draw: (Canvas) -> Unit): Bitmap =
        Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888).also { Canvas(it).apply { drawColor(ground); draw(this) } }

    private fun old(ground: Int, layers: List<Old>) = screen(ground) { c ->
        for (o in layers) {
            o.d.setBounds(o.l, o.t, o.r, o.b)
            o.d.alpha = (o.alpha * 255).toInt()
            o.d.draw(c)
        }
    }

    private fun laid(s: Shade): Shade = s.apply {
        measure(View.MeasureSpec.makeMeasureSpec(w, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(h, View.MeasureSpec.EXACTLY))
        layout(0, 0, w, h)
    }

    /** The largest and the average difference of the two pictures, in steps of 255 (six layers one by one round six times: up to 0.8). */
    private fun apart(a: Bitmap, b: Bitmap, rim: Int = 2): Pair<Int, Double> {
        var most = 0
        var sum = 0L
        var n = 0
        for (y in rim until h - rim + 2 step 7) for (x in rim until w - rim + 2 step 7) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            for (d in intArrayOf(abs(Color.red(p) - Color.red(q)), abs(Color.green(p) - Color.green(q)), abs(Color.blue(p) - Color.blue(q)))) {
                if (d > most) most = d
                sum += d
                n++
            }
        }
        return most to sum.toDouble() / n
    }

    private fun same(what: String, layers: List<Old>, s: Shade) {
        for (ground in intArrayOf(Color.WHITE, Color.rgb(120, 90, 60))) {
            val (most, mean) = apart(old(ground, layers), screen(ground) { laid(s).draw(it) })
            assertTrue("$what, zemin ${Integer.toHexString(ground)}: en çok $most, ortalama $mean", most <= 4 && mean <= 1.0)
        }
    }

    // The home screen's: the edge, the side where the words stand, the foot, the top, and more for a bright picture.
    private fun home(edge: Float, side: Float, foot: Float, top: Float, more: Float) = listOf(
        Old(round(0.62f, 0.32f, 0.78f, 0, 0, 150), 0, 0, w, h, edge),
        Old(g(GradientDrawable.Orientation.RIGHT_LEFT, 205, 150, 55, 0, 0), w - (w * 0.72f).toInt(), 0, w, h, side),
        Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 245, 150, 0), 0, h - (h * 0.6f).toInt(), w, h, foot),
        Old(g(GradientDrawable.Orientation.TOP_BOTTOM, 130, 0), 0, 0, w, 240, top),
        Old(g(GradientDrawable.Orientation.RIGHT_LEFT, 200, 180, 125, 25, 0), 0, 0, w, h, more)
    )

    @Test fun theHomeScreensShadesLookAsBefore() {
        same("ana ekran", home(1f, 1f, 1f, 1f, 0f), Shade(app, Shades.HOME))
    }

    @Test fun aBrightPicturesDeeperShadeToo() {
        same("parlak resim", home(1f, 1f, 1f, 1f, 0.6f), Shade(app, Shades.HOME).also { it.set(Shades.BRIGHT, 0.6f) })
    }

    @Test fun theTrailersLighterShadeToo() {
        val s = Shade(app, Shades.HOME)
        s.set(Shades.EDGE, 0f); s.set(Shades.SIDE, 0.7f); s.set(Shades.FOOT, 0.8f); s.set(Shades.TOP, 0.3f)
        same("fragman", home(0f, 0.7f, 0.8f, 0.3f, 0f), s)
    }

    @Test fun theColourWashOverItToo() {
        val sand = Color.rgb(200, 140, 60)
        val s = Shade(app, Shades.HOME)
        s.tone(Shades.WASH, sand)
        s.set(Shades.WASH, 120 / 255f)
        same("renk", home(1f, 1f, 1f, 1f, 0f) + Old(g(GradientDrawable.Orientation.BL_TR, 42, 12, 0, rgb = sand), 0, 0, w, h), s)
    }

    /** Down a white sky the shade's end is no line: from one row to the next its fall never turns by a jump. */
    @Test fun itsEndIsNoLineOnABrightSky() {
        val s = Shade(app, listOf(Shade.Side(Shade.From.TOP, 0.5f, 200, 0)))
        val b = screen(Color.WHITE) { laid(s).draw(it) }
        val light = (0 until h step 27).map { Color.red(b.getPixel(960, it)) }
        val turns = light.windowed(3) { (a, c, e) -> abs(e - 2 * c + a) }
        assertTrue("$light", turns.max() <= 4 && light.zipWithNext().all { (a, c) -> c >= a } && light.first() < 60 && light[21] == 255)
    }

    @Test fun nothingIsDrawnWhenEveryPartIsOut() {
        val s = Shade(app, Shades.HOME)
        for (i in 0 until s.size) s.set(i, 0f)
        val drawn = screen(Color.rgb(120, 90, 60)) { laid(s).draw(it) }
        assertEquals(0 to 0.0, apart(screen(Color.rgb(120, 90, 60)) { }, drawn))
    }

    /** Frames come only as the clock goes on, as on the TV (else an animation is over at once here). */
    private fun moving(on: Boolean) {
        ShadowChoreographer.setPaused(on)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(if (on) 16 else 1))
    }

    private fun wait(ms: Int) = repeat(ms / 20) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }

    @After fun tearDown() = moving(false)

    @Test fun aPartGoesSoftlyToItsNewStrengthAndTheOthersStay() {
        moving(true)
        val s = Shade(app, Shades.HOME)
        s.to(Shades.SIDE, 0f, 400)
        wait(200)
        assertTrue("yolda: ${s[Shades.SIDE]}", s[Shades.SIDE] in 0.05f..0.95f)
        assertEquals(1f, s[Shades.FOOT], 0f)
        wait(300)
        assertEquals(0f, s[Shades.SIDE], 0f)
        // A new wish takes over from where the last one stands.
        s.to(Shades.FOOT, 0.5f, 1000)
        wait(300)
        val here = s[Shades.FOOT]
        s.to(Shades.FOOT, 1f, 200)
        assertEquals(here, s[Shades.FOOT], 0.02f)
        wait(300)
        assertEquals(1f, s[Shades.FOOT], 0f)
    }

    /** 31 Aralık ("Çok kasıyor"): on the way it is worked out at a quarter of the places: nobody can tell, and it stands in full again. */
    @Test fun onTheWayItLooksTheSameForAQuarterOfTheWork() {
        moving(true)
        val ground = Color.WHITE
        for ((name, parts, i) in listOf(Triple("ana ekran", Shades.HOME, Shades.BRIGHT), Triple("film", Shades.FILM, Shades.FILM_BRIGHT), Triple("Keşfet", Shades.EXPLORE, 0))) {
            val s = laid(Shade(app, parts))
            if (name == "ana ekran") { s.tone(Shades.WASH, Color.rgb(200, 140, 60)); s.set(Shades.WASH, 0.4f) }
            val aim = if (s[i] == 0f) 1f else 0f
            s.to(i, aim, 600)
            repeat(4) {
                wait(100)
                val still = laid(Shade(app, parts))
                if (name == "ana ekran") { still.tone(Shades.WASH, Color.rgb(200, 140, 60)); still.set(Shades.WASH, 0.4f) }
                still.set(i, s[i])
                val full = screen(ground) { c -> still.draw(c) }
                val now = screen(ground) { c -> s.draw(c) }
                val (most, mean) = apart(full, now, 14)
                assertTrue("$name yolda: en çok $most, ortalama $mean", most <= 3 && mean <= 0.5)
                // On the outermost few pixels the last small place stands still: a touch more there.
                assertTrue("$name yolda, kenarda: ${apart(full, now).first}", apart(full, now).first <= 6)
            }
            wait(400)
            val there = laid(Shade(app, parts))
            if (name == "ana ekran") { there.tone(Shades.WASH, Color.rgb(200, 140, 60)); there.set(Shades.WASH, 0.4f) }
            there.set(i, aim)
            assertEquals(name, 0 to 0.0, apart(screen(ground) { c -> there.draw(c) }, screen(ground) { c -> s.draw(c) }))
        }
    }

    /** While the trailer has the stage a part is held back; the page may light it meanwhile, and it is there again afterwards. */
    @Test fun aPartHeldBackStaysAwayUntilItIsLetGo() {
        val ground = Color.rgb(120, 90, 60)
        val s = laid(Shade(app, Shades.HOME))
        fun seen() = screen(ground) { s.draw(it) }
        val whole = seen()
        s.set(Shades.FOOT, 0f)
        val without = seen()
        assertTrue(apart(whole, without).first > 40)
        s.set(Shades.FOOT, 1f)
        s.hold(Shades.FOOT, 0f, 0)
        assertEquals(0 to 0.0, apart(without, seen()))
        s.set(Shades.FOOT, 0.4f)
        s.set(Shades.FOOT, 1f)
        assertEquals(0 to 0.0, apart(without, seen()))
        assertEquals(1f, s[Shades.FOOT], 0f)
        s.hold(Shades.FOOT, 1f, 0)
        assertEquals(0 to 0.0, apart(whole, seen()))
    }

    /** Half lit, a plain view costs the TV a screen-sized layer of its own besides; this one does not. */
    @Test fun halfLitItNeedsNoLayerOfItsOwn() {
        assertFalse(Shade(app, Shades.HOME).hasOverlappingRendering())
    }

    @Test fun theOtherPagesShadesLookAsBefore() {
        val edge = Old(round(0.5f, 0.42f, 0.8f, 0, 0, 120), 0, 0, w, h)
        val right = Old(g(GradientDrawable.Orientation.RIGHT_LEFT, 205, 150, 55, 0, 0), 0, 0, w, h)
        val left = Old(g(GradientDrawable.Orientation.LEFT_RIGHT, 242, 212, 150, 60, 0), 0, 0, w, h)
        val fall = Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 255, 235, 175, 70, 0), 0, h - (h * 0.6f).toInt(), w, h)
        val ink = Color.rgb(8, 9, 13)
        val pages: Map<String, Pair<List<Old>, List<Shade.Part>>> = mapOf(
            "Kütüphanem" to (listOf(edge, right,
                Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 245, 170, 0), 0, h - 640, w, h),
                Old(g(GradientDrawable.Orientation.TOP_BOTTOM, 190, 0), 0, 0, w, 300)) to Shades.LIBRARY),
            "Hafta sonu" to (listOf(edge, right, Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 235, 0), 0, h - 560, w, h)) to Shades.WEEKEND),
            "Takvim" to (listOf(right, Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 255, 255, 255, 255, 222, 160, 95, 35, 0), 0, h - (h * 0.72f).toInt(), w, h)) to Shades.CALENDAR),
            "Platformlar" to (listOf(right,
                Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 240, 150, 0, rgb = ink), 0, h - 520, w, h),
                Old(g(GradientDrawable.Orientation.TOP_BOTTOM, 170, 0, rgb = ink), 0, 0, w, 260)) to Shades.PLATFORMS),
            "Kişi" to (listOf(edge, left, fall) to Shades.PERSON),
            "Sinema gecesi" to (listOf(edge, left, Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 255, 200, 70, 0), 0, h - 560, w, h)) to Shades.NIGHT),
            "Resmini seç" to (listOf(edge, Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 235, 150, 0), 0, h - (h * 0.55f).toInt(), w, h)) to Shades.LOOK),
            "Keşfet" to (listOf(edge,
                Old(g(GradientDrawable.Orientation.LEFT_RIGHT, 235, 150, 20), 0, 0, w, h),
                Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 255, 235, 120, 0), 0, h - 760, w, h),
                Old(g(GradientDrawable.Orientation.TOP_BOTTOM, 170, 0), 0, 0, w, 220)) to Shades.EXPLORE),
        )
        for ((name, p) in pages) same(name, p.first, Shade(app, p.second))
    }

    /** The film page has two faces: the opening card's shade on the right, the page's own on the left. */
    @Test fun theFilmPagesTwoFacesLookAsBefore() {
        val edge = Old(round(0.5f, 0.42f, 0.8f, 0, 0, 120), 0, 0, w, h)
        val card = Shade(app, Shades.FILM)
        for (i in Shades.FILM_PAGE) card.set(i, 0f)
        same("açılış kartı", listOf(edge,
            Old(g(GradientDrawable.Orientation.RIGHT_LEFT, 205, 150, 55, 0, 0), 0, 0, w, h),
            Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 150, 0), 0, h - (h * 0.3f).toInt(), w, h)), card)
        val page = Shade(app, Shades.FILM)
        for (i in Shades.FILM_CARD) page.set(i, 0f)
        same("sayfa", listOf(edge,
            Old(g(GradientDrawable.Orientation.LEFT_RIGHT, 242, 212, 150, 60, 0), 0, 0, w, h),
            Old(g(GradientDrawable.Orientation.TOP_BOTTOM, 110, 0), 0, 0, w, (h * 0.22f).toInt()),
            Old(g(GradientDrawable.Orientation.BOTTOM_TOP, 255, 235, 175, 70, 0), 0, h - (h * 0.6f).toInt(), w, h)), page)
    }
}
