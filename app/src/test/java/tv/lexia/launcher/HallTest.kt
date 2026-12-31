package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.PointF
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import kotlin.math.abs

/**
 * Salon ışığı (kullanıcı onayı, 24 Aralık): the row with the remote stays in the light while the page's others go a
 * little dark, and the chosen card's own colour lies behind it, going along with the remote.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class HallTest {
    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fx.lite = false
        Fx.held = false
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun tearDown() {
        frames(120)
        Fx.lite = false
        Fx.held = false
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun frames(n: Int, each: () -> Unit = {}) = repeat(n) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        each()
    }

    private lateinit var a: Activity
    /** The whole page: the button and the rows. */
    private lateinit var page: LinearLayout
    private lateinit var list: LinearLayout
    private lateinit var top: View
    private lateinit var hall: Hall

    private fun picture(colour: Int) = Bitmap.createBitmap(46, 69, Bitmap.Config.ARGB_8888).apply { eraseColor(colour) }

    /** A button on top, then rows of cards under their titles; the cards' pictures in [colours], in turn. */
    private fun page(rows: Int = 3, cards: Int = 12, dims: Boolean = true, colours: List<Int> = listOf(Color.rgb(200, 30, 20), Color.rgb(20, 60, 210))) {
        a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        list = ui.vbox().apply { clipChildren = false; clipToPadding = false }
        repeat(rows) {
            list.addView(TextView(a).apply { text = "SATIR $it" }, LinearLayout.LayoutParams(-2, 40).apply { topMargin = 60 })
            val line = ui.hbox().apply { clipChildren = false; clipToPadding = false }
            repeat(cards) { i ->
                val card = FrameLayout(a).apply { isFocusable = true; background = ui.round(C.CARD, D.CARD); clipToOutline = true }
                card.addView(ImageView(a).apply { scaleType = ImageView.ScaleType.CENTER_CROP; setImageDrawable(BitmapDrawable(resources, picture(colours[i % colours.size]))) }, FrameLayout.LayoutParams(-1, -1))
                val fx = Fx.decorate(ui, card, 16)
                card.setOnFocusChangeListener { v, f -> ui.lift(v, f, 1.08f, 30); fx(f) }
                line.addView(card, LinearLayout.LayoutParams(180, 270).apply { rightMargin = 26 })
            }
            list.addView(GlideRow(a).apply { clipChildren = false; clipToPadding = false; setPadding(60, 40, 60, 40); addView(line) }, LinearLayout.LayoutParams(-1, -2))
        }
        page = ui.vbox().apply { clipChildren = false; clipToPadding = false }
        top = View(a).apply { isFocusable = true }
        page.addView(top, LinearLayout.LayoutParams(300, 60))
        page.addView(GlidePage(a).apply { clipChildren = false; addView(list) }, LinearLayout.LayoutParams(-1, 0, 1f))
        hall = Hall(page, list, dims)
        a.setContentView(page)
        a.window.decorView.setBackgroundColor(Color.BLACK)
        Press.attach(a)
        frames(3)
    }

    private fun title(i: Int) = list.getChildAt(2 * i)
    private fun line(i: Int) = (list.getChildAt(2 * i + 1) as ViewGroup).getChildAt(0) as LinearLayout
    /** How lit row [i] is, its title and its cards. */
    private fun lit(i: Int) = title(i).alpha to line(i).alpha

    // ---------- The rows ----------

    @Test fun theChosenRowStaysInTheLight() {
        page()
        line(1).getChildAt(0).requestFocus()
        frames(60)
        assertEquals(1f to 1f, lit(1))
        for (i in listOf(0, 2)) {
            assertTrue("${lit(i)}", lit(i).first in 0.4f..0.6f && lit(i).second in 0.4f..0.6f)
            assertFalse("no layer of its own while it stands in the dark", line(i).hasOverlappingRendering && line(i).alpha < 1f)
        }
        // Up to the button: the lights come back.
        top.requestFocus()
        frames(60)
        for (i in 0..2) assertEquals("$i", 1f to 1f, lit(i))
        assertTrue(Motion.quiet)
    }

    /**
     * What the TV's graphics chip was told of [v]: it fades on a layer of its own, which costs, and cuts off what stands out
     * past its edges (Kütüphanem, Takvim, 25 Aralık: half a line under the chosen card, its rim only later).
     */
    private fun layered(v: View) = v.alpha < 1f &&
        (View::class.java.getDeclaredField("mRenderNode").apply { isAccessible = true }.get(v) as android.graphics.RenderNode).hasOverlappingRendering()

    @Test fun theyFadeOnNoLayerFromTheFirstFrameOn() {
        page()
        onScreen(a.window.decorView)
        line(0).getChildAt(0).requestFocus()
        frames(20) { onScreen(a.window.decorView); for (i in 0..2) assertFalse("row $i, ${line(i).alpha}", layered(line(i))) }
        assertTrue(line(1).alpha < 0.7f)
        line(1).getChildAt(0).requestFocus()
        frames(20) { onScreen(a.window.decorView); for (i in 0..2) assertFalse("row $i, ${line(i).alpha}", layered(line(i))) }
    }

    @Test fun theLightsGoDownSoftly() {
        page()
        line(0).getChildAt(0).requestFocus()
        frames(60)
        val was = arrayListOf(line(0).alpha)
        line(1).getChildAt(0).requestFocus()
        frames(5) { was += line(0).alpha }
        // Turned round halfway.
        line(0).getChildAt(0).requestFocus()
        frames(60) { was += line(0).alpha }
        assertEquals(1f, was.last(), 0f)
        assertTrue("$was", was.min() < 0.95f && was.zipWithNext { x, y -> abs(y - x) }.max() < 0.09f)
    }

    @Test fun lightModeLeavesTheLightsOn() {
        Fx.lite = true
        page()
        line(1).getChildAt(0).requestFocus()
        frames(30)
        for (i in 0..2) assertEquals(1f to 1f, lit(i))
        val (x, y) = over(line(1).getChildAt(0))
        assertEquals(Triple(0, 0, 0), shot().at(x, y))
    }

    /** A row that comes while the remote is in another one takes its place in the dark. */
    @Test fun aRowThatComesLaterStandsInTheDark() {
        page()
        line(0).getChildAt(0).requestFocus()
        frames(60)
        list.addView(TextView(a).apply { text = "YENİ" })
        list.addView(GlideRow(a).apply { addView(LinearLayout(a).apply { addView(View(a), LinearLayout.LayoutParams(180, 270)) }) })
        frames(60)
        assertTrue("${lit(3)}", lit(3).second < 0.6f)
        assertEquals(1f to 1f, lit(0))
    }

    // ---------- The light behind the chosen card ----------

    private fun shot(): Bitmap = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888).also { a.window.decorView.draw(Canvas(it)) }
    private fun Bitmap.at(x: Int, y: Int) = getPixel(x, y).let { Triple(Color.red(it), Color.green(it), Color.blue(it)) }

    /** The place just over a card of row [i], in its middle ([x], y). */
    private fun over(card: View): Pair<Int, Int> = IntArray(2).also { card.getLocationInWindow(it) }.let { (it[0] + card.width * card.scaleX / 2).toInt() to it[1] - 14 }

    @Test fun theFilmsColourLiesBehindTheChosenCard() {
        page()
        val red = line(0).getChildAt(0)
        val blue = line(0).getChildAt(1)
        red.requestFocus()
        frames(60)
        val (x, y) = over(red)
        val seen = shot()
        val (r, g, b) = seen.at(x, y)
        assertTrue("red light over it: ${seen.at(x, y)}", r > 25 && r > 2 * g && r > 2 * b)
        assertEquals("none far from it", Triple(0, 0, 0), seen.at(x + 900, y))
        // On to the next: the light goes along and turns blue on the way, no jump.
        blue.requestFocus()
        val way = ArrayList<Float>()
        frames(40) { way += hall.where.x }
        assertTrue("$way", way.first() - middle(red).x < 120f && way.zipWithNext { p, q -> q - p }.all { it >= -0.5f && it < 60f })
        assertEquals(middle(blue).x, way.last(), 0.5f)
        val after = shot()
        over(blue).let { (bx, by) -> after.at(bx, by).let { assertTrue("blue light: $it", it.third > 25 && it.third > 2 * it.first) } }
        assertTrue("at rest nothing is drawn again", Motion.quiet)
        // Up to the button: the light goes out.
        top.requestFocus()
        frames(60)
        over(blue).let { (bx, by) -> assertEquals(Triple(0, 0, 0), shot().at(bx, by)) }
        assertTrue(Motion.quiet)
    }

    /** Where [card]'s middle stands on the page. */
    private fun middle(card: View): PointF {
        val at = IntArray(2).also { card.getLocationInWindow(it) }
        val of = IntArray(2).also { page.getLocationInWindow(it) }
        return PointF(at[0] - of[0] + card.width * card.scaleX / 2, at[1] - of[1] + card.height * card.scaleY / 2)
    }

    /** From row to row, while the list glides up under it: it ends behind the chosen card, wherever that stands. */
    @Test fun theLightGoesFromRowToRow() {
        page()
        line(0).getChildAt(4).requestFocus()
        frames(60)
        for (i in 1..2) {
            line(i).getChildAt(4 + i).requestFocus()
            frames(60)
            val m = middle(line(i).getChildAt(4 + i))
            assertEquals(m.x, hall.where.x, 1f)
            assertEquals(m.y, hall.where.y, 1f)
        }
        assertTrue((list.parent as View).scrollY > 0)
        assertTrue(Motion.quiet)
    }

    /** The picture comes after the remote: the card's light takes the colour then. */
    @Test fun aPictureThatComesLaterBringsItsColour() {
        val was = Img.start to Img.fetch
        val jobs = ArrayList<Runnable>()
        try {
            Img.start = { _, job -> jobs += job }
            Img.fetch = { _, _, _, _ -> picture(Color.rgb(20, 60, 210)) }
            page()
            val card = line(0).getChildAt(0) as ViewGroup
            Img.load(a, "w500", "http://yok/afis.jpg", 180, card.getChildAt(0) as ImageView)
            card.requestFocus()
            frames(40)
            val (x, y) = over(card)
            shot().at(x, y).let { (r, _, b) -> assertTrue("no colour yet: $r $b", abs(r - b) < 25) }
            jobs.single().run()
            frames(60)
            shot().at(x, y).let { assertTrue("blue now: $it", it.third > 25 && it.third > 2 * it.first) }
            // Its ring stays white: where the remote is has one look on every film.
            val m = IntArray(2).also { card.getLocationInWindow(it) }
            shot().at(m[0] + 1, m[1] + (card.height * card.scaleY / 2).toInt()).let { assertTrue("white ring: $it", minOf(it.first, it.second, it.third) > 200) }
            assertTrue(Motion.quiet)
        } finally {
            Img.start = was.first
            Img.fetch = was.second
        }
    }

    /** The card moves in its row (one before it goes away): the light stays behind it. */
    @Test fun theLightStaysWithItsCard() {
        page()
        val card = line(0).getChildAt(3)
        card.requestFocus()
        frames(60)
        line(0).removeViewAt(0)
        frames(60)
        assertEquals(middle(card).x, hall.where.x, 1f)
        assertTrue(Motion.quiet)
    }

    /** Where the page shows one row at a time (the home screen), only the light. */
    @Test fun onlyTheLight() {
        page(dims = false)
        val red = line(1).getChildAt(0)
        red.requestFocus()
        frames(60)
        for (i in 0..2) assertEquals(1f to 1f, lit(i))
        over(red).let { (x, y) -> assertTrue(shot().at(x, y).first > 25) }
    }

    /** What stands in a row but is no card (a tab, a chip) gets no light, and a page's own ground stays. */
    @Test fun aChipHasNoLight() {
        page()
        val chip = TextView(a).apply { text = "2. Sezon"; isFocusable = true }
        line(0).addView(chip, 0, LinearLayout.LayoutParams(180, 60))
        frames(3)
        chip.requestFocus()
        frames(60)
        over(chip).let { (x, y) -> assertEquals(Triple(0, 0, 0), shot().at(x, y)) }
        assertEquals(1f to 1f, lit(0))
        assertTrue(lit(1).second < 0.6f)
        val ground = ColorDrawable(Color.DKGRAY)
        val own = FrameLayout(a).apply { background = ground }
        Hall(own)
        assertEquals(ground, own.background)
    }

    /** A tile with a colour of its own (a genre's, a channel's) is lit in that one, whatever picture it shows. */
    @Test fun aTileIsLitInItsOwnColour() {
        page()
        val tile = FrameLayout(a).apply { isFocusable = true; background = ColorDrawable(Color.DKGRAY); setTag(R.id.lexia_colour, Color.rgb(20, 60, 210)) }
        tile.addView(ImageView(a).apply { setImageDrawable(BitmapDrawable(resources, picture(Color.rgb(200, 30, 20)))) }, FrameLayout.LayoutParams(-1, -1))
        line(0).addView(tile, 0, LinearLayout.LayoutParams(320, 180))
        frames(3)
        tile.requestFocus()
        frames(60)
        over(tile).let { (x, y) -> shot().at(x, y).let { assertTrue("blue light: $it", it.third > 25 && it.third > 2 * it.first) } }
    }

    /** Held down, the light runs along under the passing cards. */
    @Test fun heldItRunsAlong() {
        page(cards = 40)
        line(0).getChildAt(0).requestFocus()
        frames(20)
        val now = android.os.SystemClock.uptimeMillis()
        for (n in 0..30) {
            val e = KeyEvent(now, now, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT, n)
            if (!a.window.decorView.dispatchKeyEvent(e)) a.window.decorView.findFocus()?.focusSearch(View.FOCUS_RIGHT)?.requestFocus(View.FOCUS_RIGHT)
            frames(6)
        }
        val card = a.window.decorView.findFocus()
        assertTrue(line(0).indexOfChild(card) > 20)
        assertTrue("${hall.where} ${middle(card)}", abs(hall.where.x - middle(card).x) < 260f)
    }
}
