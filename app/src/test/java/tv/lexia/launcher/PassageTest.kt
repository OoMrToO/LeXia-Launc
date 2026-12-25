package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.os.Looper
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * Kararmadan geçiş: a poster grows over the screen and turns into its film's scene on the way, the film's
 * page opens on that very picture, and on the way back it goes into its card again. The screen is never dark.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PassageTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val card = Rect(600, 500, 780, 770)
    private val realFetch = Img.fetch

    /** Orange, darker to the right. */
    private val poster = picture(342, 513) { x, y -> Color.rgb(230 - 60 * x / 342, 140 - 40 * y / 513, 40) }
    /** Blue, with a lighter band every so often: a shift of a few pixels can be seen in it. */
    private val scene = picture(1920, 1080) { x, y -> if (x / 120 % 4 == 0 || y / 90 % 5 == 0) Color.rgb(120, 170, 235) else Color.rgb(60, 100, 200) }
    private val address get() = "https://image.tmdb.org/t/p/${Img.backdropSize(1920)}/b7.jpg"
    private val film = Pick(
        title = "Deneme Filmi", meta = "", overview = "Bir hikâye.", backdrop = "/b7.jpg", reason = "", trailer = "", logo = "", imdb = 7.8,
        year = "2026", genres = listOf("Dram"), runtime = 120, poster = "/p7.jpg", id = 7, release = "2026-01-01"
    )

    private fun picture(w: Int, h: Int, at: (Int, Int) -> Int): Bitmap =
        Bitmap.createBitmap(IntArray(w * h) { at(it % w, it / w) }, w, h, Bitmap.Config.ARGB_8888)

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Fx.lite = false
        // The screen's frames follow the clock the test moves, 16 ms each.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun tearDown() {
        Img.fetch = realFetch
        Img.clear()
        Net.onlyHosts = null
        Fx.lite = false
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private lateinit var host: ActivityController<Activity>
    private lateinit var box: FrameLayout

    /** A page with one poster on it. */
    private fun page(picture: Bitmap? = poster): Activity {
        host = Robolectric.buildActivity(Activity::class.java).setup()
        val a = host.get()
        val root = FrameLayout(a)
        root.setBackgroundColor(Color.rgb(90, 90, 90))
        box = FrameLayout(a)
        box.isFocusable = true
        val img = ImageView(a)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        picture?.let { img.setImageBitmap(it) }
        box.addView(img, FrameLayout.LayoutParams(-1, -1))
        root.addView(box, FrameLayout.LayoutParams(card.width(), card.height()).apply { leftMargin = card.left; topMargin = card.top })
        a.setContentView(root)
        step(2)
        return a
    }

    private fun step(frames: Int = 1) = repeat(frames) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }

    /** What the other threads have for the main one. */
    private fun settle(done: () -> Boolean): Boolean {
        repeat(200) {
            step()
            if (done()) return true
            Thread.sleep(10)
        }
        return false
    }

    private fun look(a: Activity): Bitmap {
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        a.window.decorView.draw(Canvas(b))
        return b
    }

    private fun light(c: Int) = (0.299 * Color.red(c) + 0.587 * Color.green(c) + 0.114 * Color.blue(c))

    /** The mean light of [r] of the screen. */
    private fun light(b: Bitmap, r: Rect = Rect(0, 0, 1920, 1080)): Double {
        var sum = 0.0
        var n = 0
        for (y in r.top until r.bottom step 18) for (x in r.left until r.right step 24) { sum += light(b.getPixel(x, y)); n++ }
        return sum / n
    }

    /** How far apart two screens are, mean over the pixels looked at. */
    private fun apart(a: Bitmap, b: Bitmap): Double {
        var sum = 0.0
        var n = 0
        for (y in 4 until 1080 step 16) for (x in 4 until 1920 step 16) {
            val p = a.getPixel(x, y)
            val q = b.getPixel(x, y)
            sum += (abs(Color.red(p) - Color.red(q)) + abs(Color.green(p) - Color.green(q)) + abs(Color.blue(p) - Color.blue(q))) / 3.0
            n++
        }
        return sum / n
    }

    /** The film's scene over the whole screen, as the film page grades it. */
    private fun whole(): Bitmap {
        val b = Bitmap.createBitmap(1920, 1080, Bitmap.Config.ARGB_8888)
        val v = ImageView(app)
        Fx.grade(v)
        Canvas(b).drawBitmap(scene, 0f, 0f, Paint().apply { colorFilter = v.colorFilter })
        return b
    }

    private fun opened(a: Activity): Intent? = shadowOf(a).nextStartedActivity

    /** Presses OK on the card and goes on until the film's page is asked for; [each] sees every frame on the way. */
    private fun press(a: Activity, each: (Bitmap) -> Unit = {}): Intent {
        DetailActivity.grow(a, film, box)
        var out: Intent? = null
        var frames = 0
        while (out == null && frames < 60) {
            step()
            frames++
            each(look(a))
            out = opened(a)
        }
        assertNotNull("the film page does not open", out)
        assertTrue("it takes too long: ${frames * 16} ms", frames * 16 <= 480)
        return out!!
    }

    private fun filmPage(i: Intent): ActivityController<DetailActivity> =
        Robolectric.buildActivity(DetailActivity::class.java, i).also {
            it.create().start().postCreate(null).resume()
            // On the screen, as it is drawn the first time.
            it.visible()
            val v = it.get().window.decorView
            v.measure(View.MeasureSpec.makeMeasureSpec(1920, View.MeasureSpec.EXACTLY), View.MeasureSpec.makeMeasureSpec(1080, View.MeasureSpec.EXACTLY))
            v.layout(0, 0, 1920, 1080)
        }

    @Test fun thePosterTurnsIntoTheSceneAndIsNeverDark() {
        Img.keep(address, scene, 1920)
        val a = page()
        val before = light(look(a))
        val low = minOf(before, light(whole()))
        val seen = ArrayList<Int>()
        var last: Bitmap? = null
        press(a) { b ->
            seen += light(b).toInt()
            // Where the card was there is a lit picture in every frame.
            assertTrue("the picture went dark: ${light(b, card)} $seen", light(b, card) > 70)
            last = b
        }
        assertTrue("the screen went dark: $seen", seen.min() > low * 0.6)
        // At the end the film's scene fills the screen (a touch closer, as the page's own picture begins).
        assertEquals("$seen", light(whole()), light(last!!), 12.0)
        assertTrue("it is the scene, not the poster", Color.blue(last!!.getPixel(960, 540)) > Color.red(last!!.getPixel(960, 540)))
    }

    @Test fun theFilmPageOpensOnThatVeryPicture() {
        Img.keep(address, scene, 1920)
        val a = page()
        var last: Bitmap? = null
        val i = press(a) { last = it }
        val p = filmPage(i)
        val first = look(p.get())
        assertTrue("the page opens dark: ${light(first)}", light(first) > light(last!!) * 0.95)
        assertTrue("the picture jumps: ${apart(first, last!!)}", apart(first, last!!) < 3.0)
        // Then its words and its shades come in, and the picture settles.
        step(120)
        assertTrue("its shades are in", light(look(p.get())) < light(first) * 0.8)
        p.pause().stop().destroy()
    }

    @Test fun aSceneNotThereYetIsNotWaitedFor() {
        val open = CountDownLatch(1)
        val asked = AtomicInteger()
        Img.fetch = { url, _, _, _ ->
            if (url == address) { asked.incrementAndGet(); open.await(20, TimeUnit.SECONDS); scene } else null
        }
        val a = page()
        val seen = ArrayList<Int>()
        var last: Bitmap? = null
        val i = press(a) { seen += light(it).toInt(); last = it }
        assertTrue("dark: $seen", seen.min() > 50)
        // The poster's own colours, melted: no shapes of it left.
        val melted = last!!.getPixel(960, 540)
        assertTrue(Color.red(melted) > Color.blue(melted))
        val p = filmPage(i)
        val first = look(p.get())
        assertTrue("the page opens on it: ${apart(first, last!!)}", apart(first, last!!) < 4.0)
        // The scene comes: over what stands there, never through black.
        open.countDown()
        val low = ArrayList<Int>()
        assertTrue(settle {
            val b = look(p.get())
            low += light(b, Rect(100, 100, 700, 300)).toInt()
            val c = b.getPixel(300, 200)
            Color.blue(c) > Color.red(c) + 40
        })
        assertTrue("dark while it comes: $low", low.min() > 40)
        step(60)
        assertEquals("read once, for both", 1, asked.get())
        p.pause().stop().destroy()
    }

    @Test fun backItGoesIntoItsCard() {
        Img.keep(address, scene, 1920)
        val a = page()
        val before = look(a)
        val p = filmPage(press(a))
        host.pause().stop()
        step(5)
        // The row moved a little meanwhile: it goes where its card is now.
        (box.layoutParams as FrameLayout.LayoutParams).leftMargin = card.left + 90
        box.requestLayout()
        host.start().resume()
        val first = look(a)
        assertTrue("the page under it is not there with the same picture: ${apart(first, whole())}", apart(first, whole()) < 3.0)
        val root = a.findViewById<FrameLayout>(android.R.id.content)
        val seen = ArrayList<Int>()
        repeat(12) {
            step()
            val b = look(a)
            seen += light(b).toInt()
            assertTrue("$seen", light(b, Rect(card).apply { offset(90, 0) }) > 70)
        }
        assertTrue("dark on the way back: $seen", seen.min() > light(before) * 0.5)
        step(40)
        assertEquals("nothing of it is left on the page", 1, root.childCount)
        (box.layoutParams as FrameLayout.LayoutParams).leftMargin = card.left
        box.requestLayout()
        step(2)
        assertTrue(apart(look(a), before) < 0.5)
        p.pause().stop().destroy()
    }

    /** ▶ on the film's page goes to the row's next film: back, it is that one's card, not the one pressed long ago (25 Aralık). */
    @Test fun afterTheNextFilmItGoesIntoThatOnesCard() {
        val next = Pick.from(film.toJson().put("id", 8).put("title", "Sıradaki Film").put("backdrop", "/b8.jpg"))!!
        val green = picture(1920, 1080) { _, _ -> Color.rgb(30, 160, 60) }
        Img.keep(address, scene, 1920)
        Img.keep(address.replace("b7", "b8"), green, 1920)
        val a = page()
        val other = FrameLayout(a)
        other.isFocusable = true
        val img = ImageView(a)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        img.setImageBitmap(picture(342, 513) { _, _ -> Color.rgb(200, 200, 60) })
        other.addView(img, FrameLayout.LayoutParams(-1, -1))
        (box.parent as FrameLayout).addView(other, FrameLayout.LayoutParams(card.width(), card.height()).apply { leftMargin = card.left + 260; topMargin = card.top })
        for ((v, p) in listOf(box to film, other to next)) { v.setTag(R.id.lexia_pick, p); v.isFocusableInTouchMode = true }
        box.requestFocus()
        step(2)
        DetailActivity.grow(a, film, box, DetailActivity.rowAround(box))
        var out: Intent? = null
        repeat(40) { if (out == null) { step(); out = opened(a) } }
        val p = filmPage(out!!)
        host.pause().stop()
        p.get().dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_CHANNEL_UP))
        assertEquals("the next film's page", "Sıradaki Film", Pick.from(org.json.JSONObject(opened(p.get())!!.getStringExtra("film")!!))?.title)
        host.start().resume()
        assertTrue("the remote stands on it", other.isFocused)
        val first = look(a)
        val middle = first.getPixel(300, 300)
        assertTrue("its own scene, not the first film's: ${Integer.toHexString(middle)}", Color.green(middle) > Color.blue(middle) + 40)
        step(24)
        val near = look(a)
        assertTrue("on the way into its card", Color.green(near.getPixel(card.centerX() + 260, card.centerY())) > 120)
        step(40)
        assertEquals("nothing of it is left on the page", 1, a.findViewById<FrameLayout>(android.R.id.content).childCount)
        p.pause().stop().destroy()
    }

    @Test fun twoPressesOpenOnePage() {
        Img.keep(address, scene, 1920)
        val a = page()
        DetailActivity.grow(a, film, box)
        step(3)
        DetailActivity.grow(a, film, box)
        step(60)
        assertNotNull(opened(a))
        assertNull("a second page", opened(a))
    }

    /** A "Detaylar" button: the film's scene is on the screen already, and stays; only the words go. */
    @Test fun fromAButtonTheSceneStays() {
        val a = page()
        // Some page shows it (the home screen's film): found without being read again.
        Img.made(address, scene, 1920)
        Passage.open(a, film, full = true)
        var out: Intent? = null
        var last: Bitmap? = null
        var frames = 0
        while (out == null && frames++ < 40) { step(); last = look(a); out = opened(a) }
        assertTrue("${frames * 16} ms", frames * 16 <= 300)
        assertTrue(apart(last!!, whole()) < 25)
        val p = filmPage(out!!)
        assertTrue(apart(look(p.get()), last!!) < 3.0)
        p.pause().stop().destroy()
    }

    /** One picture coming in over another was half see-through on the way, and the dark under both showed. */
    @Test fun aPictureComingOverAnotherIsNeverDarker() {
        val a = page()
        val v = box.getChildAt(0) as ImageView
        fun solid(c: Int) = Bitmap.createBitmap(90, 135, Bitmap.Config.ARGB_8888).also { it.eraseColor(c); it.setHasAlpha(false) }
        box.setBackgroundColor(Color.BLACK)
        v.setImageBitmap(solid(Color.WHITE))
        Fx.fadeIn(v, solid(Color.rgb(250, 250, 250)))
        val seen = ArrayList<Int>()
        repeat(24) { step(); seen += Color.red(look(a).getPixel(card.centerX(), card.centerY())) }
        assertTrue("$seen", seen.min() >= 249)
        assertEquals(250, seen.last())
    }

    /** Back on the opening card closes the page: it only fades off the one under it, which stands still. */
    @Test fun thePageClosesOverTheOneItCameFrom() {
        fun left(i: Intent): Pair<Int, Int> {
            val p = filmPage(i)
            step(90)
            @Suppress("DEPRECATION") p.get().onBackPressed()
            assertTrue(p.get().isFinishing)
            val s = shadowOf(p.get())
            return (s.pendingTransitionEnterAnimationResourceId to s.pendingTransitionExitAnimationResourceId).also { p.pause().stop().destroy() }
        }
        Img.keep(address, scene, 1920)
        assertEquals(0 to R.anim.lx_fade, left(press(page())))
        // Opened from elsewhere (the bell): the usual cut, both ways.
        val a = page()
        Img.clear()
        Passage.open(a, film)
        assertEquals(R.anim.lx_in, shadowOf(a).pendingTransitionEnterAnimationResourceId)
        assertEquals(R.anim.lx_in to R.anim.lx_out, left(opened(a)!!))
    }

    /** Light mode, or a card whose picture has not come: the page opens at once, without a wait in the dark. */
    @Test fun lightModeOpensAtOnce() {
        Fx.lite = true
        val a = page()
        DetailActivity.grow(a, film, box)
        assertNotNull(opened(a))
        assertEquals(1, a.findViewById<FrameLayout>(android.R.id.content).childCount)
    }
}
