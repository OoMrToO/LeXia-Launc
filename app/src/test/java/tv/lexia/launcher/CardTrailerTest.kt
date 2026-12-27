package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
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
import java.io.ByteArrayOutputStream
import java.io.File
import java.time.Duration

/**
 * The trailer in Keşfet's cards (kullanıcı, 27 Aralık: "biraz daha geliştirip özel bişeyler yapabilir miyiz", "Hepsi okey"):
 * the wide cards play it too, OK held carries it on over the whole screen, and at its end the card closes with the film's
 * name, score and platform.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class CardTrailerTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private var before: File? = null
    private val fetch = StreailerTrailers.fetch
    private lateinit var page: ActivityController<ExploreActivity>
    private val a get() = page.get()

    private fun film(n: Int, release: String = "2024-03-08", where: List<String> = emptyList(), based: List<String>? = null, trailers: List<Video> = emptyList()) = Pick(
        title = "Film $n", meta = "", overview = "Konu", backdrop = "/kart$n.jpg", reason = "", trailer = "KARTF0000${10 + n}", logo = "",
        imdb = 7.6, year = "2024", genres = listOf("Dram"), runtime = 100, poster = "/k$n.jpg", id = NOBODY + n, kind = "movie",
        release = release, where = where, based = based, trailers = trailers
    )

    @Before fun setUp() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        StreailerTrailers.fetch = { null }
        Net.together = Net.Together { addInterceptor { c ->
            Response.Builder().request(c.request()).protocol(Protocol.HTTP_1_1).code(404).message("").body("".toResponseBody()).build()
        } }
        Prefs(app).cardTrailer = true
        Fx.lite = false; Fx.slowOnly = false
        before = Net.diskCache
        Net.diskCache = File(app.cacheDir, "img").apply { mkdirs() }
        val films = List(6) { n -> film(100 + n, based = listOf("true")) }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", JSONArray().apply { films.forEach { put(it.toJson()) } }).toString())
    }

    @After fun tearDown() {
        page.pause().stop().destroy()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null; Net.diskCache = before
        Net.together = Net.Together(); StreailerTrailers.fetch = fetch
        blocked.setLong(YouTubeStreams, 0L)
    }

    private fun pass(ms: Long) = repeat((ms / 20).toInt()) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(2) }
    private fun views(v: View): List<View> = listOf(v) + ((v as? ViewGroup)?.let { g -> (0 until g.childCount).flatMap { views(g.getChildAt(it)) } } ?: emptyList())
    private fun held(o: Any, n: String): Any? = generateSequence<Class<*>>(o.javaClass) { it.superclass }.firstNotNullOf { c -> c.declaredFields.firstOrNull { it.name == n } }.apply { isAccessible = true }.get(o)
    private val opener get() = held(a, "opener") as OpenPoster
    private fun web() = views(a.window.decorView).filterIsInstance<WebView>().singleOrNull()

    /** Keşfet with the remote on a wide card: [make] makes the card out of the page's own hands ("wideCard", "sceneCard"). */
    private fun card(make: String, p: Pick, vararg more: Any?): ViewGroup {
        page = Robolectric.buildActivity(ExploreActivity::class.java).create()
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        page.start().postCreate(null).resume().visible()
        pass(100)
        page.topActivityResumed(true).windowFocusChanged(true)
        pass(1_500)
        val made = a.javaClass.declaredMethods.first { it.name == make }.apply { isAccessible = true }.invoke(a, p, *more) as View
        val line = LinearLayout(a).apply { clipChildren = false; addView(made) }
        (held(a, "grid") as ViewGroup).addView(GlideRow(a).apply { addView(line) }, 0)
        pass(60)
        val box = made.tag as? ViewGroup ?: views(made).first { it.getTag(R.id.lexia_pick) != null } as ViewGroup
        views(box).filterIsInstance<ImageView>().first().setImageBitmap(Bitmap.createBitmap(780, 439, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 140)) })
        box.isFocusableInTouchMode = true
        assertTrue(box.requestFocus())
        return box
    }

    /** The scene of [p] is on the TV already. */
    private fun kept(p: Pick) {
        val file = Net::class.java.declaredMethods.first { it.name == "diskFile" }.apply { isAccessible = true }
        val scene = ByteArrayOutputStream().also { o ->
            Bitmap.createBitmap(780, 439, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(40, 90, 140)) }.compress(Bitmap.CompressFormat.JPEG, 80, o)
        }.toByteArray()
        (file.invoke(Net, Net.diskCache, "https://image.tmdb.org/t/p/w780${p.backdrop}") as File).writeBytes(scene)
    }

    /** What YouTube's page says to LeXia. */
    private fun says(what: String) {
        val w = web()!!
        shadowOf(w).webChromeClient!!.onReceivedTitle(w, "$what#${++said}")
        pass(40)
    }
    private var said = 0

    private fun asked(film: Pick) = web()?.let { shadowOf(it).lastEvaluatedJavascript?.contains("go('${film.trailer}'") } == true
    private fun comesFor(film: Pick): Boolean {
        repeat(150) { if (asked(film)) return true; pass(20); Thread.sleep(16) }
        return asked(film)
    }

    private fun words(v: View) = views(v).filterIsInstance<TextView>().filter { t ->
        t.text.isNotEmpty() && generateSequence(t as View?) { it.parent as? View }.takeWhile { it !== v }.all { it.visibility == View.VISIBLE && it.alpha > 0.9f }
    }.map { it.text.toString() }

    @Test fun aWideCardPlaysItsTrailerInItself() {
        val p = film(1)
        val box = card("wideCard", p, null)
        pass(900)
        assertFalse("not at once: a card passed by stays a picture", asked(p))
        assertTrue("its trailer was not asked for", comesFor(p))
        assertNull("nothing opens over it", opener.open)
        says("p|Kanal")
        pass(1_600)
        val w = web()!!
        assertTrue("it plays in the card", generateSequence(w.parent) { it.parent }.any { it === box })
        assertEquals(1f, w.alpha, 0.01f)
        // Its name stays over the trailer, as over the picture.
        val stage = generateSequence(w as View) { it.parent as? View }.first { it.parent === box }
        val name = (0 until box.childCount).map { box.getChildAt(it) }.first { it is TextView && it.text == p.title }
        assertTrue(box.indexOfChild(stage) in 1 until box.indexOfChild(name))
        assertEquals("over the whole picture", box.width to box.height, stage.width to stage.height)
        // The remote goes on: the trailer with it.
        (held(held(a, "stage")!!, "playBtn") as View).run { isFocusableInTouchMode = true; requestFocus() }
        pass(1_000)
        assertFalse((held(opener, "trailer") as HeroTrailer).active)
        assertEquals(View.INVISIBLE, w.visibility)
    }

    @Test fun aWideCardStaysAPictureWithTheSettingOff() {
        Prefs(app).cardTrailer = false
        val p = film(2)
        card("wideCard", p, null)
        pass(3_000)
        assertFalse(asked(p))
    }

    /** Between its two black bands, the trailer in its own shape; the slow move of the picture under it ends. */
    @Test fun aSceneCardPlaysItBetweenItsBands() {
        val p = film(3)
        val box = card("sceneCard", p, {})
        assertTrue(comesFor(p))
        says("p|Kanal")
        pass(1_800)
        val stage = generateSequence(web()!! as View) { it.parent as? View }.first { it.parent === box }
        val picture = views(box).filterIsInstance<ImageView>().first()
        assertEquals("16:9", box.width * 9 / 16, stage.height)
        val seen = stage.clipBounds
        assertEquals("only between the bands", picture.top to picture.bottom, stage.top + seen.top to stage.top + seen.bottom)
        val at = picture.scaleX
        pass(500)
        assertEquals("the picture behind the trailer stands still", at, picture.scaleX, 0f)
    }

    @Test fun atItsEndTheCardClosesWithTheFilm() {
        val p = film(4, where = listOf("Netflix", "Prime Video"))
        val box = card("wideCard", p, null)
        assertTrue(comesFor(p))
        says("p|Kanal")
        pass(1_600)
        assertFalse(words(box).any { "Netflix" in it })
        says("end")
        pass(3_000)
        assertEquals("the closing card alone, over the scene", listOf(p.title, "IMDb", "7,6", "Netflix ve Prime Video'da"), words(box))
        // In the middle of the card, inside it.
        val col = (held(opener, "close") as ViewGroup).getChildAt(0) as ViewGroup
        assertEquals(box.height / 2f, col.top + col.height / 2f, 2f)
        assertTrue("${col.top} ${col.height} of ${box.height}", col.top > box.height / 10)
        for (v in listOf(col.getChildAt(1), col.getChildAt(2))) {
            assertEquals("centred", col.width / 2f, v.left + v.width / 2f, 2f)
            assertTrue(v.width in 1..col.width)
        }
        // OK held now: the trailer from its start, nothing to carry on.
        assertNull(opener.where(box))
        (held(held(a, "stage")!!, "playBtn") as View).run { isFocusableInTouchMode = true; requestFocus() }
        pass(600)
        assertEquals("the card is as it was", listOf(p.title), words(box))
    }

    /** One that never showed ended nothing: the card stays as it is. */
    @Test fun aTrailerThatWouldNotOpenLeavesTheCard() {
        val p = film(5)
        val box = card("wideCard", p, null)
        assertTrue(comesFor(p))
        says("e:150")
        pass(3_000)
        assertEquals(listOf(p.title), words(box))
    }

    @Test fun okHeldCarriesItOnOverTheWholeScreen() {
        val p = film(6)
        val box = card("wideCard", p, null)
        assertTrue(comesFor(p))
        says("p|Kanal")
        says("t:12:hd720")
        pass(1_600)
        assertEquals(p.trailer to 12, opener.where(box))
        assertTrue("OK held does something", box.performLongClick())
        var next: android.content.Intent? = null
        repeat(60) { if (next == null) { pass(20); next = shadowOf(a).nextStartedActivity } }
        assertEquals(TrailerActivity::class.java.name, next!!.component!!.className)
        assertEquals(p.trailer, next!!.getStringExtra("id"))
        // The page opens on the picture its card grew into, bright and with no curtain before it, and at that second.
        val t = Robolectric.buildActivity(TrailerActivity::class.java, next).create()
        val still = held(t.get(), "still") as ImageView
        assertNotNull(still.drawable)
        assertTrue(held(t.get(), "curtainOpen") as Boolean)
        for (half in listOf("curtainTop", "curtainLow")) assertTrue((held(t.get(), half) as View).run { kotlin.math.abs(translationY) >= layoutParams.height })
        t.start().resume().visible()
        assertTrue("its picture: ${still.alpha}", still.alpha > 0.4f)
        repeat(40) { pass(20) }
        val player = views(t.get().window.decorView).filterIsInstance<WebView>().first()
        val told = listOfNotNull(shadowOf(player).lastEvaluatedJavascript, shadowOf(player).lastLoadDataWithBaseURL?.data)
        assertTrue("from where the card had it: ${told.map { s -> s.lines().filter { p.trailer in it || "start" in it }.map { it.take(300) } }}",
            told.any { "'${p.trailer}',12)" in it })
        t.pause().stop().destroy()
    }

    /** The one that plays goes on, not the film's dubbed one from the same second ("Fragman" on the home screen, too). */
    @Test fun aTrailerCarriedOnStaysTheSame() {
        val p = film(9, trailers = listOf(Video("KARTDUBLAJ1", "Türkçe dublajlı fragman")))
        card("wideCard", p, null)
        assertEquals("KARTDUBLAJ1", TrailerActivity.bestTrailer(p))
        for ((at, plays) in listOf((p.trailer to 30) to "'${p.trailer}',30)", null to "'KARTDUBLAJ1',0)")) {
            TrailerActivity.open(a, p, at)
            val t = Robolectric.buildActivity(TrailerActivity::class.java, shadowOf(a).nextStartedActivity).create().start().resume().visible()
            pass(400)
            val player = views(t.get().window.decorView).filterIsInstance<WebView>().first()
            val told = listOfNotNull(shadowOf(player).lastEvaluatedJavascript, shadowOf(player).lastLoadDataWithBaseURL?.data)
            assertTrue(plays, told.any { plays in it })
            t.pause().stop().destroy()
        }
    }

    /** "En çok izlenenler": the big number fills where its outline stands, uncovered as one picture, and is whole at the end. */
    @Test fun theNumberFillsInItsPlace() {
        val poster = card("rankCard", film(10), 3)
        (held(held(a, "stage")!!, "playBtn") as View).run { isFocusableInTouchMode = true; requestFocus() }
        pass(1_200)
        val (fill, line) = views(poster.parent.parent as View).filter { it is TextView && it.text == "3" }.map { it as TextView }
        assertEquals("side by side", line.left + line.paddingLeft, fill.left + fill.paddingLeft)
        assertEquals("on one foot", line.top + line.baseline, fill.top + fill.baseline)
        poster.requestFocus()
        pass(120)
        assertEquals(View.LAYER_TYPE_HARDWARE, fill.layerType)
        assertTrue("its foot first", fill.clipBounds.top > fill.paddingTop)
        pass(800)
        assertEquals(View.LAYER_TYPE_NONE, fill.layerType)
        assertNull(fill.clipBounds)
        // Left while it fills: nothing of that stays.
        (held(held(a, "stage")!!, "playBtn") as View).requestFocus()
        pass(300)
        poster.requestFocus()
        pass(100)
        (held(held(a, "stage")!!, "playBtn") as View).requestFocus()
        pass(100)
        assertNull(fill.clipBounds)
        assertEquals(View.LAYER_TYPE_NONE, fill.layerType)
    }

    /** Held on a card whose trailer has not come: it is looked for, as with "Fragman". */
    @Test fun okHeldBeforeItPlaysOpensItFromTheStart() {
        val p = film(7)
        val box = card("wideCard", p, null)
        pass(100)
        assertTrue(box.performLongClick())
        pass(60)
        val next = shadowOf(a).nextStartedActivity
        assertEquals(p.trailer, next.getStringExtra("id"))
    }

    /** The upright poster's opened card has the same end. */
    @Test fun theOpenedPosterClosesTheSameWay() {
        val p = film(8)
        kept(p)
        val poster = card("card", p, null)
        assertTrue(comesFor(p))
        val o = opener
        assertNotNull("the poster is open", o.open)
        says("p|Kanal")
        pass(1_600)
        says("end")
        pass(3_000)
        val card = held(o, "card") as ViewGroup
        val close = held(o, "close") as View
        assertSame(card, close.parent)
        assertEquals(View.VISIBLE, close.visibility)
        assertEquals(0f, (held(o, "words") as View).alpha, 0.01f)
        o.leave(poster)
        pass(600)
        assertEquals(1f, (held(o, "words") as View).alpha, 0.01f)
        assertEquals(View.GONE, close.visibility)
    }

    @Test fun whereToWatchInWords() {
        page = Robolectric.buildActivity(ExploreActivity::class.java)
        assertEquals("", OpenPoster.watchAt(film(1)))
        assertEquals("Netflix'te", OpenPoster.watchAt(film(1, where = listOf("Netflix"))))
        assertEquals("Netflix ve Disney+'ta", OpenPoster.watchAt(film(1, where = listOf("Netflix", "Disney+", "TOD"))))
        assertEquals("Yakında vizyonda  ·  5 Şubat", OpenPoster.watchAt(film(1, release = "2099-02-05")))
        page.create().start().resume()
    }

    companion object {
        /** Numbers no other test's films have: what was read of a title stays for the whole run. */
        private const val NOBODY = 1_900_500_000
    }
}
