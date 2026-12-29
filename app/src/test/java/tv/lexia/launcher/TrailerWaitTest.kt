package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/**
 * kullanıcı, 24 Aralık (TV fotoğrafı): the trailer stuck, and YouTube's title, "Diğer videolar" and logo
 * stood on the screen. The page's part is in scripts/ (youtube_sim.js); here the film's picture covers
 * the player while it waits ("w"), goes when it is back ("c"), and the trailer is not taken for a dead one.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerWaitTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }

    @Before fun embedded() = blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
    @After fun tearDown() {
        blocked.setLong(YouTubeStreams, 0L)
        // A web engine lost here is not the next test's.
        for (n in listOf("lastGone", "restUntil")) HeroWeb::class.java.getDeclaredField(n).apply { isAccessible = true }.setLong(null, 0L)
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun pass(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun settle() = repeat(20) { Thread.sleep(10); pass(20) }

    private fun film(vararg keys: String) = Pick(
        title = "Ray Gunn", meta = "", overview = "", backdrop = "", reason = "", trailer = keys.first(), logo = "", imdb = 0.0, year = "2026",
        genres = emptyList(), runtime = 0, id = 1, trailers = keys.map { Video(it, "Fragman") }
    )

    private var said = 0
    private fun HeroTrailer.web() = HeroTrailer::class.java.getDeclaredField("web").apply { isAccessible = true }.get(this) as HeroWeb
    private fun HeroTrailer.says(what: String) {
        val v = web().view!!
        shadowOf(v).webChromeClient.onReceivedTitle(v, "$what#${++said}")
    }

    private val shows = ArrayList<Boolean>()
    private var finished = 0

    private fun hero(): HeroTrailer {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        val t = HeroTrailer(activity, stage)
        t.onShowing = { shows.add(it) }
        t.onFinished = { finished++ }
        val p = film("OYNAR000001", "OYNAR000002")
        t.start(p.trailer, film = p)
        settle()
        return t
    }

    // kullanıcı, 26 Aralık (koruyucu): "ekran kasıyor". The still picture went on moving and was drawn 60 times a second behind the trailer.
    @Test fun whatIsUnderTheTrailerRestsOnlyWhileItIsCovered() {
        // A frame every 16 ms, as on a TV.
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        fun frames(ms: Int) = repeat(ms / 50) { pass(50) }
        val t = hero()
        val covers = ArrayList<Boolean>()
        t.onCovering = { covers.add(it) }
        t.says("p|Netflix")
        frames(500)
        assertEquals("still seen through it", emptyList<Boolean>(), covers)
        frames(2_000)
        assertEquals(listOf(true), covers)
        t.says("w")
        assertEquals("the picture is there at once", listOf(true, false), covers)
        frames(3_000)
        t.says("c")
        frames(2_000)
        assertEquals(listOf(true, false, true), covers)
        t.says("end")
        assertEquals("and while the trailer melts away", listOf(true, false, true, false), covers)
        frames(3_000)
        assertEquals(4, covers.size)
    }

    @Test fun thePictureIsBackWhenTheWebEngineIsLost() {
        val t = hero()
        val covers = ArrayList<Boolean>()
        t.onCovering = { covers.add(it) }
        t.says("p|Netflix")
        pass(2_000)
        val v = t.web().view!!
        v.webViewClient.onRenderProcessGone(v, null)
        settle()
        assertEquals(listOf(true, false), covers)
        assertEquals("the screensaver's words and clock are back", listOf(true, false), shows)
    }

    @Test fun thePictureCoversTheTrailerWhileItWaits() {
        val t = hero()
        t.says("p|Netflix")
        pass(3_000)
        assertEquals(1f, t.web().view!!.alpha)
        t.says("t:12:hd1080")
        t.says("w")
        assertTrue(t.waiting)
        pass(400)
        assertEquals("nothing of YouTube's is seen", 0f, t.web().view!!.alpha)
        assertEquals(View.VISIBLE, t.web().view!!.visibility)
        assertTrue(t.active)
        assertEquals("picked up from there on its page", "OYNAR000001" to 12, t.where())
        pass(18_000)
        assertTrue("20 seconds after its start it is not taken for one that never showed", t.active)
        t.says("c")
        assertFalse(t.waiting)
        pass(1_000)
        assertEquals(1f, t.web().view!!.alpha)
        assertEquals(listOf(true, false, true), shows)
        assertEquals(0, finished)
        pass(60_000)
        assertTrue("it plays on", t.active)
    }

    @Test fun aWaitWithNoEndLeavesThePicture() {
        val t = hero()
        t.says("p|Netflix")
        pass(3_000)
        t.says("w")
        pass(44_000)
        assertTrue(t.active)
        pass(2_000)
        assertFalse(t.active)
        assertEquals("the screensaver goes on to its next film", 1, finished)
        assertEquals("said once", listOf(true, false), shows)
    }

    @Test fun oneThatBreaksOffWhileItWaitsIsNotReplaced() {
        val t = hero()
        t.says("p|Netflix")
        pass(3_000)
        t.says("w")
        pass(1_000)
        t.says("e:5")
        settle()
        assertFalse(t.active)
        assertEquals(1, finished)
    }

    @Test fun oneThatGathersItsFirstSecondsIsNotGivenUp() {
        val t = hero()
        pass(18_500)
        t.says("h")
        pass(4_000)
        assertTrue("it is on its way", t.active)
        t.says("p|Netflix")
        pass(30_000)
        assertTrue(t.active)

        val none = hero()
        none.says("h")
        pass(31_000)
        assertFalse("but not waited for forever", none.active)
    }

    // ---------- The trailer page ----------

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    private fun <T> TrailerActivity.field(name: String): T {
        @Suppress("UNCHECKED_CAST")
        return TrailerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
    }

    private fun page(body: (TrailerActivity, WebView, (String) -> Unit) -> Unit) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Prefs(app).trailerNative = false
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", "AAAAAAAAAA1").putExtra("title", "Ray Gunn")
        ActivityScenario.launch<TrailerActivity>(intent).use { scenario ->
            pass(3_000)
            scenario.onActivity { a ->
                val w = views(a.window.decorView).filterIsInstance<WebView>().single()
                body(a, w) { shadowOf(w).webChromeClient.onReceivedTitle(w, it) }
            }
        }
    }

    @Test fun theTrailerPageCoversItToo() = page { a, _, says ->
        val shield = a.field<View>("shield")
        val status = a.field<TextView>("status")
        says("p|Netflix|Ray Gunn")
        pass(5_000)
        assertEquals(0f, shield.alpha)
        assertEquals(0f, status.alpha)
        says("w")
        assertEquals("at once: YouTube's sign stands in the middle", 1f, shield.alpha)
        pass(1_000)
        assertEquals(1f, shield.alpha)
        assertEquals(1f, status.alpha)
        assertEquals("Fragman yükleniyor…", status.text.toString())
        assertFalse("not the viewer's pause", a.field("paused"))
        says("c")
        pass(1_500)
        assertEquals(0f, shield.alpha)
        assertEquals(0f, status.alpha)
        assertEquals(0f, a.field<ImageView>("still").alpha)
        assertFalse(a.isFinishing)
    }

    @Test fun aWaitRightAfterTheStartStaysCovered() = page { a, _, says ->
        says("p|Netflix|Ray Gunn")
        pass(300)
        says("w")
        pass(2_000)
        assertEquals(1f, a.field<View>("shield").alpha)
    }

    @Test fun okWhileItWaitsIsAPauseWithItsOwnLook() = page { a, _, says ->
        says("p|Netflix|Ray Gunn")
        pass(5_000)
        says("w")
        pass(1_000)
        says("pause")
        pass(1_000)
        assertTrue(a.field("paused"))
        assertEquals("the pause's own words stand there", 0f, a.field<TextView>("status").alpha)
        assertEquals(View.VISIBLE, a.field<View>("pauseBox").visibility)
        says("p|Netflix|Ray Gunn")
        pass(2_000)
        assertEquals(0f, a.field<View>("shield").alpha)
        assertFalse(a.field("paused"))
    }

    @Test fun theNextTrailerIsNotAWaitingOne() = page { a, _, says ->
        says("p|Netflix|Ray Gunn")
        pass(5_000)
        says("w")
        pass(1_000)
        says("end")
        pass(1_000)
        assertNotNull(a.field<Any?>("endCard"))
        assertFalse(a.field("waiting"))
        assertEquals("the end card's words, not the wait's", 0f, a.field<TextView>("status").alpha)
    }

    @Test fun thePageDoesNotGiveUpOnOneThatIsComing() = page { a, _, says ->
        // Opening the page took a good second of the test's clock already (the wait's words come in late).
        pass(9_000)
        says("h")
        pass(8_000)
        assertFalse("17 seconds after it was asked", a.isFinishing)
        assertFalse(a.field("done"))
        says("p|Netflix|Ray Gunn")
        pass(20_000)
        assertFalse(a.isFinishing)
    }

    /** What LeXia asks the page to do. */
    private class Heard(c: android.content.Context) : WebView(c) {
        val js = ArrayList<String>()
        override fun evaluateJavascript(script: String, resultCallback: android.webkit.ValueCallback<String>?) {
            js.add(script)
        }
    }

    /** A pause or start past the page's own functions would break its wait (scripts/test_trailerpage.js). */
    @Test fun theKeysAndLeavingAskThePagesOwnFunctions() = page { a, _, says ->
        says("p|Netflix|Ray Gunn")
        pass(5_000)
        val heard = Heard(a)
        TrailerActivity::class.java.getDeclaredField("web").apply { isAccessible = true }.set(a, heard)
        fun asked(what: () -> Unit): List<String> { heard.js.clear(); what(); return heard.js.filter { it != "place()" } }
        fun key(k: Int) = asked { a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, k)) }
        assertEquals(listOf("pauseNow()"), key(KeyEvent.KEYCODE_MEDIA_PAUSE))
        assertEquals(listOf("playNow()"), key(KeyEvent.KEYCODE_MEDIA_PLAY))
        assertEquals(listOf("toggle()"), key(KeyEvent.KEYCODE_DPAD_CENTER))
        val m = TrailerActivity::class.java.getDeclaredMethod("pausePlayer").apply { isAccessible = true }
        assertEquals(listOf("pauseNow()"), asked { m.invoke(a) })
        val leave = asked { shadowCall(a, "onPause") }
        assertTrue(leave.toString(), leave.any { "rest()" in it } && leave.none { "pauseVideo" in it })
        val back = asked { shadowCall(a, "onResume") }
        assertTrue(back.toString(), back.any { "goOn()" in it } && back.none { "playVideo" in it })
    }

    private fun TrailerActivity.awake() = window.attributes.flags and android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON != 0

    /** One still picture is not held on the screen all night. */
    @Test fun theScreenIsHeldOnlyWhileATrailerPlays() = page { a, _, says ->
        assertTrue("on its way", a.awake())
        says("p|Netflix|Ray Gunn")
        pass(2_000)
        assertTrue(a.awake())
        says("pause")
        assertFalse(a.awake())
        says("p|Netflix|Ray Gunn")
        assertTrue(a.awake())
        says("end")
        pass(1_000)
        assertNotNull(a.field<Any?>("endCard"))
        assertFalse(a.awake())
    }

    /** It said "0:10" after ▶ wherever the trailer was: the page tells where it led. */
    @Test fun aSkipSaysWhereItLed() = page { a, _, says ->
        says("p|Netflix|Ray Gunn")
        pass(5_000)
        val asked = ArrayList<String>()
        TrailerActivity::class.java.getDeclaredField("web").apply { isAccessible = true }.set(a, object : WebView(a) {
            override fun evaluateJavascript(script: String, resultCallback: android.webkit.ValueCallback<String>?) {
                asked.add(script)
                resultCallback?.onReceiveValue("\"74.4|140|1|2\"")
            }
        })
        a.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_RIGHT))
        assertTrue(asked.toString(), "seek(10);place()" in asked)
        assertEquals("1:12  ·  +10 sn", a.field<TextView>("tip").text.toString())
    }

    private fun shadowCall(a: TrailerActivity, name: String) {
        TrailerActivity::class.java.getDeclaredMethod(name).apply { isAccessible = true }.invoke(a)
    }

    // ---------- Pages whose own picture goes dark under the trailer ----------

    private fun wait(t: HeroTrailer, on: Boolean) =
        HeroTrailer::class.java.getDeclaredField("waiting").apply { isAccessible = true }.setBoolean(t, on)

    /** The page's picture ([level]: how strongly it shows it) under its trailer, while that waits, and after its end. */
    private fun comesBack(a: Activity, level: Float) {
        val t = a.javaClass.getDeclaredField("trailer").apply { isAccessible = true }.get(a) as HeroTrailer
        val behind = a.javaClass.getDeclaredField("behind").apply { isAccessible = true }.get(a) as Behind
        val turn = Behind::class.java.getDeclaredField("turn").apply { isAccessible = true }.get(behind) as Dissolve
        turn.to(android.graphics.drawable.BitmapDrawable(a.resources, android.graphics.Bitmap.createBitmap(32, 18, android.graphics.Bitmap.Config.ARGB_8888)))
        pass(1_500)
        val picture = turn.front
        assertEquals(level, picture.alpha)
        t.onShowing!!(true)
        pass(1_500)
        assertEquals(0f, picture.alpha)
        wait(t, true)
        t.onShowing!!(false)
        pass(1_500)
        assertEquals("the film's picture, not a dark page", level, picture.alpha)
        wait(t, false)
        t.onShowing!!(true)
        pass(1_500)
        assertEquals(0f, picture.alpha)
        t.onShowing!!(false)
        pass(1_500)
        assertEquals("nor when the trailer has ended", level, picture.alpha)
    }

    @Test fun theCalendarsPictureComesBackWhileItWaits() {
        val a = Robolectric.buildActivity(CalendarActivity::class.java).setup().get()
        comesBack(a, 0.55f)
        a.finish()
    }

    @Test fun theWeekendsPictureComesBackWhileItWaits() {
        val a = Robolectric.buildActivity(WeekendActivity::class.java).setup().get()
        fun f(n: String) = WeekendActivity::class.java.getDeclaredField(n).apply { isAccessible = true }
        fun make(name: String, vararg with: Any) = WeekendActivity::class.java.declaredClasses.first { it.simpleName == name }
            .declaredConstructors.first { it.parameterCount == with.size }.apply { isAccessible = true }.newInstance(*with)
        f("sections").set(a, listOf(make("Section", "", "", listOf(make("Item", film("OYNAR000001"), "")), false)))
        WeekendActivity::class.java.getDeclaredMethod("build").apply { isAccessible = true }.invoke(a)
        comesBack(a, 1f)
        a.finish()
    }
}
