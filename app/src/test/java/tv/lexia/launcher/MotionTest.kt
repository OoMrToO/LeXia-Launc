package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.graphics.Color
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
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
import java.io.File
import java.time.Duration
import kotlin.math.abs
import kotlin.random.Random

/**
 * Yaylı kumanda (kullanıcı, 24 Aralık, 6. madde): rows and cards hang on springs. Quick presses run into one
 * another, a row stops exactly where it did before, and the chosen card is never out of sight.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class MotionTest {
    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Fx.lite = false
        Fx.held = false
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun tearDown() {
        // Everything comes to rest before the next one.
        frames(80)
        Fx.lite = false
        Fx.held = false
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun frames(n: Int, each: () -> Unit = {}) = repeat(n) {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
        each()
    }

    // ---------- Rows and pages ----------

    private val right = KeyEvent.KEYCODE_DPAD_RIGHT
    private val left = KeyEvent.KEYCODE_DPAD_LEFT
    private val down = KeyEvent.KEYCODE_DPAD_DOWN

    /** A key as the TV sends it: what no view takes moves the focus. True: a view took it. */
    private fun Activity.press(key: Int, repeat: Int = 0): Boolean {
        val now = SystemClock.uptimeMillis()
        val used = window.decorView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, key, repeat))
        val dir = when (key) { right -> View.FOCUS_RIGHT; left -> View.FOCUS_LEFT; down -> View.FOCUS_DOWN; else -> View.FOCUS_UP }
        if (!used) window.decorView.findFocus()?.focusSearch(dir)?.requestFocus(dir)
        return used
    }

    private fun Activity.letGo(key: Int) {
        val now = SystemClock.uptimeMillis()
        window.decorView.dispatchKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, key, 0))
    }

    /** A page with one row of [n] cards, as LeXia's rows are: room at both ends, soft edges. */
    private fun <T : HorizontalScrollView> row(n: Int = 30, make: (Activity) -> T): Pair<Activity, T> {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val line = LinearLayout(a).apply { setPadding(80, 40, 80, 40); clipToPadding = false }
        repeat(n) { line.addView(View(a).apply { isFocusable = true }, LinearLayout.LayoutParams(230, 345).apply { rightMargin = 24 }) }
        val s = make(a)
        s.addView(line)
        if (s is GlideRow) Fx.softEdges(s, Ui(a)) else { s.isHorizontalFadingEdgeEnabled = true; s.setFadingEdgeLength(Ui(a).u(120)) }
        a.setContentView(FrameLayout(a).apply { addView(s, FrameLayout.LayoutParams(-1, -2)) })
        Press.attach(a)
        frames(3)
        line.getChildAt(0).requestFocus()
        frames(3)
        return a to s
    }

    private val HorizontalScrollView.line get() = getChildAt(0) as LinearLayout

    @Test fun quickPressesRunIntoOneAnother() {
        val (a, s) = row { GlideRow(it) }
        val steps = ArrayList<Int>()
        var at = s.scrollX
        repeat(16) {
            a.press(right)
            frames(6) { steps += s.scrollX - at; at = s.scrollX }
        }
        val going = steps.dropWhile { it == 0 }
        assertTrue("it goes: $steps", going.size > 40)
        assertTrue("no jump: $going", going.max() <= 80)
        // (The first press only needed a little of the way.)
        assertTrue("never stands between two presses: $going", going.drop(8).min() >= 15)
    }

    @Test fun aRowStopsWhereAndroidWouldPutIt() {
        val (a, s) = row { GlideRow(it) }
        val (b, plain) = row { HorizontalScrollView(it).apply { isSmoothScrollingEnabled = false } }
        val luck = Random(24)
        var way = right
        repeat(12) { round ->
            repeat(luck.nextInt(3, 14)) {
                if (luck.nextInt(5) == 0) way = if (way == right) left else right
                a.press(way)
                frames(luck.nextInt(0, 6))
                b.press(way)
                frames(30)
            }
            frames(40)
            assertEquals("round $round", s.line.indexOfChild(s.findFocus()), plain.line.indexOfChild(plain.findFocus()))
            assertEquals("round $round, card ${plain.line.indexOfChild(plain.findFocus())}", plain.scrollX, s.scrollX)
        }
        assertTrue(Motion.quiet)
    }

    @Test fun theChosenCardStaysInSightWhileTheKeyIsHeld() {
        val (a, s) = row(60) { GlideRow(it) }
        a.press(right)
        var n = 0
        val hidden = ArrayList<Int>()
        val steps = ArrayList<Int>()
        var at = s.scrollX
        while (n < 90) {
            frames(3) {
                val c = s.findFocus()
                val x = c.left - s.scrollX
                hidden += maxOf(0, -x, x + c.width - s.width)
                steps += s.scrollX - at
                at = s.scrollX
            }
            a.press(right, ++n)
        }
        a.letGo(right)
        assertTrue("card ${s.line.indexOfChild(s.findFocus())}", s.line.indexOfChild(s.findFocus()) > 35)
        assertTrue("hidden: $hidden", hidden.max() <= 230 / 4)
        assertTrue("an even run: $steps", steps.max() <= 100)
        frames(40)
        val x = s.findFocus().left - s.scrollX
        assertTrue("$x", x > 0 && x + 230 < s.width)
    }

    @Test fun aChoiceNotMadeWithTheRemoteStandsAtOnce() {
        val (_, s) = row { GlideRow(it) }
        s.line.getChildAt(20).requestFocus()
        val at = s.scrollX
        assertTrue("$at", at > 3_000)
        frames(20)
        assertEquals(at, s.scrollX)
    }

    @Test fun whereThePagePutsItItStays() {
        val (a, s) = row { GlideRow(it) }
        repeat(9) { a.press(right); frames(2) }
        assertTrue("${s.scrollX}", s.scrollX > 0)
        s.scrollTo(0, 0)
        frames(10)
        assertEquals(0, s.scrollX)
    }

    @Test fun atItsEndTheKeyGoesOnThoughItStillGlides() {
        val (a, s) = row { GlideRow(it) }
        repeat(8) { a.press(right); frames(2) }
        frames(40)
        repeat(8) { a.press(left) }
        frames(1)
        assertEquals(0, s.line.indexOfChild(s.findFocus()))
        assertTrue("still on its way: ${s.scrollX}", s.scrollX > 0)
        assertFalse(a.press(left))
        frames(40)
        assertEquals(0, s.scrollX)
    }

    /** Android hands the focus to the row itself when the chosen card is out of sight: on its way it only seems so. */
    @Test fun theChosenCardKeepsTheFocusThoughTheRowHasNotComeYet() {
        val (a, s) = row { GlideRow(it) }
        repeat(20) { a.press(right); frames(3) }
        frames(40)
        repeat(20) { a.press(left) }
        repeat(5) { a.press(left); frames(1) }
        assertSame(s.line.getChildAt(0), s.findFocus())
    }

    /** 25 Aralık: ▶ on the home screen's last app came out in the row of films under it. */
    @Test fun aRowsEndIsItsEnd() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        fun cards(n: Int) = LinearLayout(a).apply {
            repeat(n) { addView(View(a).apply { isFocusable = true }, LinearLayout.LayoutParams(200, 160).apply { rightMargin = 24 }) }
        }
        val apps = cards(3)
        val films = cards(8)
        val side = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        repeat(2) { side.addView(View(a).apply { isFocusable = true }, LinearLayout.LayoutParams(150, 90)) }
        val rows = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        rows.addView(apps)
        rows.addView(films)
        // A menu at the left, higher than what stands beside it: from there the key does go across.
        val page = LinearLayout(a).apply { addView(side); addView(rows, LinearLayout.LayoutParams(-2, -2).apply { topMargin = 200 }) }
        a.setContentView(page)
        Press.attach(a)
        frames(3)
        apps.getChildAt(2).requestFocus()
        a.press(right)
        assertSame(apps.getChildAt(2), a.window.decorView.findFocus())
        a.press(down)
        val under = a.window.decorView.findFocus()
        assertSame(films, under.parent)
        a.press(right)
        assertSame(films.getChildAt(films.indexOfChild(under) + 1), a.window.decorView.findFocus())
        side.getChildAt(0).requestFocus()
        a.press(right)
        assertSame(rows, a.window.decorView.findFocus().parent.parent)
        // One app only.
        val one = Pair(View(a).apply { isFocusable = true }, HorizontalScrollView(a))
        one.second.addView(LinearLayout(a).apply { addView(one.first, LinearLayout.LayoutParams(200, 160)) })
        rows.addView(one.second, 0)
        frames(3)
        one.first.requestFocus()
        a.press(right)
        assertSame(one.first, a.window.decorView.findFocus())
    }

    /** A row whose cards are not in yet, or a page of rows, is not a place for the remote: nothing would be seen chosen. */
    @Test fun anEmptyRowOrThePageItselfIsNotChosen() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val top = View(a).apply { isFocusable = true }
        val under = View(a).apply { isFocusable = true }
        val empty = GlideRow(a).apply { addView(LinearLayout(a), ViewGroup.LayoutParams(0, 160)) }
        val page = RowPage(a, 20).apply { addView(LinearLayout(a)) }
        a.setContentView(LinearLayout(a).apply {
            orientation = LinearLayout.VERTICAL
            addView(top, LinearLayout.LayoutParams(300, 90))
            addView(empty, LinearLayout.LayoutParams(-1, 160))
            addView(under, LinearLayout.LayoutParams(300, 90))
            addView(page, LinearLayout.LayoutParams(-1, 200))
        })
        Press.attach(a)
        frames(3)
        top.requestFocus()
        a.press(down)
        assertSame(under, a.window.decorView.findFocus())
        assertFalse(empty.requestFocus())
        assertFalse(page.requestFocus())
        assertSame(under, a.window.decorView.findFocus())
    }

    /** Words longer than the page under a button: the key reads on, and OK no longer presses what went out of sight. */
    @Test fun readingOnPastAButtonLeavesIt() {
        fun page(make: (Activity) -> ScrollView): Pair<Activity, ScrollView> {
            val a = Robolectric.buildActivity(Activity::class.java).setup().get()
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            col.addView(View(a).apply { isFocusable = true }, LinearLayout.LayoutParams(300, 90))
            col.addView(View(a), LinearLayout.LayoutParams(900, 3_000))
            val s = make(a).apply { addView(col) }
            a.setContentView(s)
            Press.attach(a)
            frames(3)
            col.getChildAt(0).requestFocus()
            return a to s
        }
        for (make in listOf<(Activity) -> ScrollView>({ ScrollView(it).apply { isSmoothScrollingEnabled = false } }, { GlidePage(it) })) {
            val (a, s) = page(make)
            repeat(2) { a.press(down); frames(2) }
            assertSame("${s.javaClass}", s, s.findFocus())
            repeat(8) { a.press(down); frames(2) }
            frames(40)
            assertEquals("${s.javaClass}", 3_090 - s.height, s.scrollY)
        }
    }

    /** The words over the next row are not cut in half by the screen's foot: the page stands so that they are under it, else whole over it (25 Aralık). */
    @Test fun theNextRowsWordsAreNotCutAtTheFoot() {
        for (nested in listOf(false, true)) for (over in 0..60 step 5) {
            val a = Robolectric.buildActivity(Activity::class.java).setup().get()
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
            col.addView(View(a).apply { isFocusable = true }, LinearLayout.LayoutParams(300, 90))
            val card = View(a).apply { isFocusable = true }
            // The remote's card ends [over] before the next row's words begin.
            col.addView(card, LinearLayout.LayoutParams(300, 200).apply { topMargin = 2_000 })
            val words = android.widget.TextView(a).apply { text = "BENZER FİLMLER" }
            val box = if (nested) LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }.also { col.addView(it, LinearLayout.LayoutParams(-1, -2).apply { topMargin = over }) } else null
            if (box != null) box.addView(words, LinearLayout.LayoutParams(-2, 30)) else col.addView(words, LinearLayout.LayoutParams(-2, 30).apply { topMargin = over })
            col.addView(View(a), LinearLayout.LayoutParams(300, 1_500).apply { topMargin = 20 })
            val s = SectionPage(a, 24).apply { addView(col) }
            a.setContentView(s)
            Press.attach(a)
            frames(3)
            for (from in listOf(0, 1_900, 2_600)) {
                s.scrollTo(0, from)
                s.glideTo(s.stand(android.graphics.Rect(0, card.top, 300, card.bottom), card.bottom + 14 - s.height))
                frames(60)
                val top = words.top + (box?.top ?: 0)
                val foot = s.scrollY + s.height
                val whole = "over $over from $from: words $top..${top + 30}, card ${card.top}..${card.bottom}, screen ${s.scrollY}..$foot"
                assertTrue(whole, top >= foot || top + 30 + 24 <= foot)
                assertTrue(whole, card.top >= s.scrollY && card.bottom <= foot)
            }
        }
    }

    @Test fun aPageOfWordsGlidesToo() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val s = GlidePage(a)
        s.addView(View(a).apply { setBackgroundColor(Color.DKGRAY); minimumHeight = 4_000 }, FrameLayout.LayoutParams(-1, 4_000))
        a.setContentView(s)
        Press.attach(a)
        frames(3)
        s.requestFocus()
        var at = 0
        val steps = ArrayList<Int>()
        repeat(20) { assertEquals("press $it at ${s.scrollY}", s.goal < 4_000 - s.height, a.press(down)); frames(6) { steps += s.scrollY - at; at = s.scrollY } }
        frames(40)
        assertEquals(4_000 - s.height, s.scrollY)
        assertTrue("$steps", steps.max() <= 200)
    }

    @Test fun aPageStopsWhereAndroidWouldPutItToo() {
        fun <T : ScrollView> page(make: (Activity) -> T): Pair<Activity, T> {
            val a = Robolectric.buildActivity(Activity::class.java).setup().get()
            val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(0, 60, 0, 60) }
            repeat(14) { col.addView(View(a).apply { isFocusable = true }, LinearLayout.LayoutParams(900, if (it % 3 == 0) 420 else 180).apply { bottomMargin = 30 }) }
            val s = make(a).apply { addView(col) }
            a.setContentView(s)
            Press.attach(a)
            frames(3)
            col.getChildAt(0).requestFocus()
            return a to s
        }
        val (a, s) = page { GlidePage(it) }
        // (Drawing nothing here, a smooth scroll of Android's own would never move.)
        val (b, plain) = page { ScrollView(it).apply { isSmoothScrollingEnabled = false } }
        val luck = Random(12)
        var way = down
        repeat(60) {
            if (luck.nextInt(4) == 0) way = if (way == down) KeyEvent.KEYCODE_DPAD_UP else down
            a.press(way); frames(luck.nextInt(0, 7))
            b.press(way); frames(30)
            if (it % 5 == 4) { frames(40); assertEquals("press $it", plain.scrollY, s.scrollY) }
        }
    }

    /** The card with the remote is taken away (a finished film): its neighbour gets it, though the row glided when it was chosen. */
    @Test fun whereTheRemoteWasIsWhereTheCardCameToRest() {
        val (a, s) = row { GlideRow(it) }
        FocusGuard.install(a)
        repeat(12) { a.press(right); frames(1) }
        frames(40)
        assertEquals(12, s.line.indexOfChild(s.findFocus()))
        // One after another, down to the row's last few.
        repeat(26) {
            val i = s.line.indexOfChild(s.findFocus())
            val near = listOf(s.line.getChildAt(i - 1), s.line.getChildAt(i + 1))
            s.line.removeViewAt(i)
            frames(4)
            assertTrue("card $it, at $i: ${s.line.indexOfChild(s.findFocus())}", s.findFocus() in near)
        }
    }

    /** At a row's last card ▶ stretches the row a little: pressed again and again, that far and no further. */
    @Test fun atTheEndTheRowStretchesAndComesBack() {
        val (a, s) = row(5) { GlideRow(it) }
        val ui = Ui(a)
        repeat(4) { a.press(right); frames(3) }
        frames(30)
        val end = KeyEvent(KeyEvent.ACTION_DOWN, right)
        val at = ArrayList<Float>()
        repeat(5) { Fx.edgeNudge(a, end, ui); frames(4) { at += s.line.translationX } }
        assertTrue("it gives: $at", at.min() in -ui.uf(34)..-ui.uf(22))
        frames(60)
        assertEquals(0f, s.line.translationX, 0f)
        assertTrue(Motion.quiet)
    }

    /** ▼ held on Afiş Duvarı: the posters come on the way (before, only once the wall had stood still a moment). */
    @Test fun theWallsPicturesComeWhileItGlides() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        val films = (1..200).map {
            Pick(title = "Film $it", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "", imdb = 7.5, year = "2025", genres = emptyList(),
                runtime = 100, poster = "/duvar$it.jpg", kind = "movie", id = 0)
        }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } }).toString())
        val c = Robolectric.buildActivity(PosterWallActivity::class.java).setup()
        try {
            val a = c.get()
            fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
            fun cards() = views(a.window.decorView).filter { it.getTag(R.id.lexia_pick) != null }
            repeat(200) { if (cards().size < 100) { frames(1); Thread.sleep(5) } }
            assertTrue("${cards().size} posters", cards().size >= 100)
            frames(20)
            cards().first().requestFocus()
            frames(20)
            a.press(down)
            val empty = ArrayList<Int>()
            for (n in 1..60) {
                frames(2)
                a.press(down, n)
                if (n < 20) continue
                val seen = android.graphics.Rect()
                empty += cards().count { it.getGlobalVisibleRect(seen) && seen.height() > it.height / 2 && (it as ViewGroup).getChildAt(1).tag == null }
            }
            a.letGo(down)
            assertTrue("without a picture on the way: $empty", empty.max() == 0)
        } finally {
            c.pause().stop().destroy()
            Net.onlyHosts = null
            File(app.filesDir, "pick.json").delete()
        }
    }

    // ---------- Cards ----------

    private fun page(vararg views: View, on: Activity) {
        on.setContentView(FrameLayout(on).apply { views.forEach { addView(it, FrameLayout.LayoutParams(230, 345)) } })
        frames(3)
    }

    @Test fun aCardLeftMidwayTurnsBackWithoutAStop() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = View(a)
        page(v, on = a)
        val ui = Ui(a)
        val sizes = arrayListOf(1f)
        ui.lift(v, true)
        frames(3) { sizes += v.scaleX }
        assertTrue("$sizes", v.scaleX > 1.02f)
        ui.lift(v, false)
        frames(40) { sizes += v.scaleX }
        assertEquals(1f, v.scaleX, 0f)
        assertEquals(1f, v.scaleY, 0f)
        assertEquals(0f, v.translationZ, 0f)
        val steps = sizes.zipWithNext { x, y -> y - x }
        val turns = steps.zipWithNext { x, y -> abs(y - x) }
        // It still comes on for a moment, then turns: nothing stops.
        assertTrue("its speed stays: $steps", steps[3] > 0.004f)
        assertTrue("its speed never jumps: $steps", turns.drop(1).max() <= 0.015f)
        assertEquals("its layer went with the move", View.LAYER_TYPE_NONE, v.layerType)
        assertTrue(Motion.quiet)
    }

    @Test fun aChosenCardGrowsAsBefore() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = View(a)
        page(v, on = a)
        Ui(a).lift(v, true, 1.08f, 30)
        val sizes = ArrayList<Float>()
        frames(40) { sizes += v.scaleX }
        assertTrue("at once on its way: $sizes", sizes[0] > 1.002f)
        assertTrue("grown in a blink: $sizes", sizes[9] > 1.07f)
        assertTrue("no bounce to be seen: $sizes", sizes.max() < 1.083f)
        assertEquals(1.08f, v.scaleX, 0f)
        assertEquals(Ui(a).uf(30), v.translationZ, 0f)
    }

    /** What moves the card itself (a page's own animation) is not fought over. */
    @Test fun aCardAnotherMoveTakesIsLeftToIt() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val v = View(a)
        page(v, on = a)
        Ui(a).lift(v, true)
        frames(2)
        v.scaleX = 0.5f
        v.scaleY = 0.5f
        frames(20)
        assertEquals(0.5f, v.scaleX, 0f)
        assertTrue(Motion.quiet)
    }

    /** A card with its picture, dressed as LeXia's are. */
    private fun dressed(a: Activity, wide: Int, tall: Int): Triple<FrameLayout, ImageView, (Boolean) -> Unit> {
        val card = FrameLayout(a)
        val pic = ImageView(a)
        card.addView(pic, FrameLayout.LayoutParams(-1, -1))
        a.setContentView(FrameLayout(a).apply { addView(card, FrameLayout.LayoutParams(wide, tall)) })
        val fx = Fx.decorate(Ui(a), card, 16)
        frames(3)
        return Triple(card, pic, fx)
    }

    @Test fun aCardLeansIntoTheMoveAndComesBack() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val (card, _, fx) = dressed(a, 230, 345)
        Fx.lastDir = 1
        val leans = arrayListOf(0f)
        fx(true)
        leans += card.rotationY
        frames(60) { leans += card.rotationY }
        assertTrue("it leans: $leans", leans.min() in -8f..-5f)
        assertTrue("softly: $leans", leans.zipWithNext { x, y -> abs(y - x) }.max() <= 3.2f)
        assertEquals(0f, card.rotationY, 0f)
        assertTrue(Motion.quiet)
    }

    @Test fun thePictureNeverUncoversItsCard() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        for ((wide, tall) in listOf(230 to 345, 400 to 225, 640 to 360)) for (way in listOf(1, -1, 2, -2)) for (stay in listOf(3, 6, 12)) {
            val (_, pic, fx) = dressed(a, wide, tall)
            Fx.lastDir = way
            fx(true)
            val bare = ArrayList<Float>()
            fun look() {
                bare += abs(pic.translationX) - (pic.scaleX - 1f) / 2f * wide
                bare += abs(pic.translationY) - (pic.scaleY - 1f) / 2f * tall
            }
            look()
            frames(stay) { look() }
            fx(false)
            frames(30) { look() }
            assertTrue("$wide × $tall, $way, $stay: ${bare.max()} of ${bare}", bare.max() <= 0.6f)
            assertEquals(1f, pic.scaleX, 0f)
        }
    }

    /** On every page: only two of them told the cards which way the remote went. */
    @Test fun everyPageTellsWhichWayTheRemoteWent() {
        val (a, _) = row { GlideRow(it) }
        Fx.lastDir = 0
        a.press(right)
        assertEquals(1, Fx.lastDir)
        a.press(left)
        assertEquals(-1, Fx.lastDir)
        a.press(down)
        assertEquals(2, Fx.lastDir)
        a.press(KeyEvent.KEYCODE_DPAD_CENTER)
        assertEquals("OK is no way", 2, Fx.lastDir)
    }

    // ---------- The words under a card ----------

    /** A chosen poster grew onto its own name: twelve points of room under it, twelve taken by its growing (25 Aralık). */
    @Test fun aCardsNameGivesWayToIt() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val ui = Ui(a)
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL }
        val card = View(a)
        val name = ui.text("Film Adı", 19, Color.WHITE)
        val facts = ui.text("2026", 16, Color.WHITE)
        val button = ui.text("Düğme", 19, Color.WHITE).apply { isFocusable = true }
        col.addView(card, LinearLayout.LayoutParams(200, 300))
        col.addView(name, LinearLayout.LayoutParams(200, -2).apply { topMargin = 12 })
        col.addView(facts, LinearLayout.LayoutParams(200, -2).apply { topMargin = 2 })
        col.addView(button, LinearLayout.LayoutParams(200, -2))
        a.setContentView(FrameLayout(a).apply { addView(col, FrameLayout.LayoutParams(400, 600).apply { topMargin = 200 }) })
        frames(2)
        fun gap() = name.top + name.translationY - (card.top + card.height / 2f + card.height * card.scaleY / 2f)
        assertEquals(12f, gap(), 0.01f)
        ui.lift(card, true, 1.08f)
        val seen = ArrayList<Float>()
        frames(40) { seen += gap() }
        assertTrue("never nearer: $seen", seen.all { it > 11f })
        assertEquals("$seen", 12f, seen.last(), 0.3f)
        assertEquals("the line under it goes with it", name.translationY, facts.translationY, 0.01f)
        assertEquals("a button keeps its place", 0f, button.translationY, 0f)
        ui.lift(card, false, 1.08f)
        frames(40)
        assertEquals(0f, name.translationY, 0f)
        assertEquals(0f, facts.translationY, 0f)
        // Rows of a list are no cards: the words between them stay.
        card.layoutParams = LinearLayout.LayoutParams(200, 60)
        frames(2)
        ui.lift(card, true, 1.08f)
        frames(40)
        assertEquals(0f, name.translationY, 0f)
        ui.lift(card, false, 1.08f)
    }
}
