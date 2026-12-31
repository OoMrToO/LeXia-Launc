package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.widget.FrameLayout
import androidx.test.core.app.ApplicationProvider
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutorService
import java.util.concurrent.TimeUnit

/** 30 Aralık (fragman denetimi): what is asked of YouTube, how often, and what is remembered of its answers. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerAskingTest {
    private fun youTube(n: String) = YouTubeStreams::class.java.getDeclaredField(n).apply { isAccessible = true }
    private val real = YouTubeStreams.send
    /** The videos asked about, one for each question. */
    private val asked = java.util.Collections.synchronizedList(ArrayList<String>())
    @Volatile private var code = 200
    @Volatile private var retryAfter: String? = null
    @Volatile private var says: (Int) -> String = { GONE }

    private companion object {
        const val GONE = """{"playabilityStatus":{"status":"ERROR","reason":"Bu video kullanılamıyor"}}"""
        const val CLOSED = """{"playabilityStatus":{"status":"UNPLAYABLE"}}"""
        const val PLAYS = """{"playabilityStatus":{"status":"OK"},"streamingData":{"hlsManifestUrl":"https://manifest.googlevideo.com/x.m3u8"}}"""
    }

    @Suppress("UNCHECKED_CAST")
    private fun cache() = youTube("cache").get(YouTubeStreams) as MutableMap<String, Pair<Long, TrailerSource>>

    @Before fun ready() {
        youTube("blockedUntil").setLong(YouTubeStreams, 0L)
        youTube("visitor").set(YouTubeStreams, "v")
        youTube("visitorAt").setLong(YouTubeStreams, System.currentTimeMillis())
        YouTubeStreams.clearForTests()
        YouTubeStreams.send = { r ->
            asked.add(Regex("\"videoId\":\"([^\"]+)\"").find(Buffer().also { r.body!!.writeTo(it) }.readUtf8())!!.groupValues[1])
            Response.Builder().request(r).protocol(Protocol.HTTP_1_1).code(code).message("")
                .apply { retryAfter?.let { header("Retry-After", it) } }
                .body(says(asked.size).toResponseBody("application/json".toMediaType())).build()
        }
        OwnTrailers.clearForTests()
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
        StreailerTrailers.complete = { null }
    }

    @After fun tearDown() {
        YouTubeStreams.send = real
        YouTubeStreams.clearForTests()
        youTube("blockedUntil").setLong(YouTubeStreams, 0L)
        StreailerTrailers.clearForTests()
        StreailerTrailers.complete = { TmdbDiscover.complete(it) }
    }

    private fun find(id: String) = YouTubeStreams.find(id, 1080, { true })
    private fun left() = youTube("blockedUntil").getLong(YouTubeStreams) - System.currentTimeMillis()
    private fun settle(n: Int = 20) = repeat(n) { Thread.sleep(10); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)) }
    private fun film(vararg keys: String) = Pick(
        title = "Ray Gunn", meta = "", overview = "", backdrop = "", reason = "", trailer = keys.first(), logo = "", imdb = 0.0, year = "2026",
        genres = emptyList(), runtime = 0, id = 970001, trailers = keys.map { Video(it, "Orijinal fragman") }, imdbId = "tt99970001"
    )

    private fun hero(): HeroTrailer {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        return HeroTrailer(activity, stage)
    }

    // ---------- "Too many requests" ----------

    @Test fun askedTooOftenItStopsAskingAtOnce() {
        code = 429
        assertNull(find("AAAAAAAAAA1"))
        assertEquals("one question, not nine", 1, asked.size)
        assertTrue("YouTube's own player takes over", YouTubeStreams.blocked())
        assertNull(find("BBBBBBBBBB2"))
        assertEquals("the next trailer does not ask either", 1, asked.size)
    }

    @Test fun itWaitsAsLongAsYouTubeSays() {
        code = 429
        retryAfter = "600"
        find("AAAAAAAAAA1")
        assertTrue("${left()} ms", left() in 590_000L..600_000L)
        // Neither for ever nor for a blink, whatever it says.
        for ((says, wanted) in listOf("86400" to 20 * 60_000L, "0" to 60_000L, "Wed, 30 Dec 2026 10:00:00 GMT" to 5 * 60_000L)) {
            youTube("blockedUntil").setLong(YouTubeStreams, 0L)
            retryAfter = says
            find("AAAAAAAAAA1")
            assertTrue("$says: ${left()} ms", left() in wanted - 10_000L..wanted)
        }
    }

    /** 31 Aralık: YouTube took the calls and did not answer; Keşfet's showcase stood on one film for a minute and a half. */
    @Test fun whileYouTubeDoesNotAnswerThePageGoesOn() {
        val answered = java.util.concurrent.CountDownLatch(1)
        val inside = java.util.concurrent.CountDownLatch(1)
        YouTubeStreams.send = { inside.countDown(); answered.await(); throw java.io.IOException("late") }
        val t = hero()
        var over = 0
        t.onFinished = { over++ }
        try {
            t.start("aaaaaaaaaaa")
            assertTrue(inside.await(5, java.util.concurrent.TimeUnit.SECONDS))
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15))
            assertTrue("still looked for", t.active)
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(6))
            assertEquals(1, over)
            assertTrue(!t.active)
            // The next film's is not cut short by the last one's time.
            t.start("bbbbbbbbbbb")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15))
            assertTrue(t.active)
            // Left for another film meanwhile: only the one asked for last ends.
            t.start("ccccccccccc")
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(15))
            assertTrue(t.active)
            assertEquals(1, over)
        } finally {
            answered.countDown()
            t.release()
        }
    }

    @Test fun aTrailerAlreadyFoundStillPlaysWhenItsWordsAreRefused() {
        // The first app gives the stream without texts; the next one, asked for them, is told "too many".
        says = { PLAYS }
        val answer = YouTubeStreams.send
        YouTubeStreams.send = { r -> if (asked.size >= 1) code = 429; answer(r) }
        assertNotNull("it is here and plays", find("AAAAAAAAAA1"))
        assertEquals("the other two are left alone", 2, asked.size)
        assertTrue(YouTubeStreams.blocked())
        assertNotNull("kept", find("AAAAAAAAAA1"))
        assertNull(find("BBBBBBBBBB2"))
        assertEquals(2, asked.size)
    }

    // ---------- The block's time is over ----------

    /** 30 Aralık ("fragmanlar hızlı açılsın"): every twenty minutes one trailer waited to be refused anew. */
    @Test fun afterABlockNoTrailerWaitsToSeeWhetherItIsOver() {
        says = { """{"playabilityStatus":{"status":"LOGIN_REQUIRED","reason":"Bot olmadığınızı doğrulamak için oturum açın"}}""" }
        fun over() = youTube("blockedUntil").setLong(YouTubeStreams, System.currentTimeMillis() - 1)
        fun until(ok: () -> Boolean) {
            val end = System.currentTimeMillis() + 8_000
            while (!ok()) { assertTrue(System.currentTimeMillis() < end); Thread.sleep(20) }
        }
        over()
        assertTrue("YouTube's own player, at once", YouTubeStreams.blocked())
        until { left() > 60_000L }
        assertTrue("not asked about the viewer's trailer", "AAAAAAAAAA1" !in asked)
        // YouTube gives again: known in the background, LeXia's own player from the next one on.
        says = { PLAYS }
        over()
        assertNull("this one does not wait", find("AAAAAAAAAA1"))
        until { youTube("blockedUntil").getLong(YouTubeStreams) == 0L }
        assertFalse(YouTubeStreams.blocked())
        assertNotNull(find("AAAAAAAAAA1"))
    }

    // ---------- A video that is not there ----------

    @Test fun aVideoThatIsGoneIsAskedAboutOnce() {
        assertNull(find("AAAAAAAAAA1"))
        assertEquals("each of YouTube's four apps, once", 4, asked.size)
        assertNull(find("AAAAAAAAAA1"))
        assertEquals("known by now", 4, asked.size)
        assertFalse("the others still play", YouTubeStreams.blocked())
        says = { PLAYS }
        assertNotNull(find("BBBBBBBBBB2"))
    }

    @Test fun aRefusalThatIsNotAboutTheVideoIsAskedAgain() {
        // Not every app says it is gone: a new visitor id may bring it.
        says = { n -> if (n == 2) CLOSED else if (n <= 4) GONE else PLAYS }
        assertNotNull(find("AAAAAAAAAA1"))
        assertTrue(asked.size > 4)
    }

    // ---------- Behind the pages ----------

    @Test fun anAddressThatDoesNotPlayIsNotKept() {
        for (h in listOf(720, 1080, 1440, 2160))
            cache()["AAAAAAAAAA1|$h|false"] = System.currentTimeMillis() to TrailerSource("http://127.0.0.1:9/x.mp4", null, false, "ua", emptyList(), 1080)
        val t = hero()
        var over = 0
        t.onFinished = { over++ }
        t.start("AAAAAAAAAA1", film("AAAAAAAAAA1"))
        val end = System.currentTimeMillis() + 20_000
        while (over == 0 && System.currentTimeMillis() < end) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500)) }
        assertEquals("the player gave up", 1, over)
        assertTrue("kept: ${cache().keys}", cache().isEmpty())
        t.release()
    }

    @Test fun filmsPassedByAreNotLookedFor() {
        val t = hero()
        val finder = HeroTrailer::class.java.getDeclaredField("finder").apply { isAccessible = true }.get(t) as ExecutorService
        val gate = CountDownLatch(1)
        finder.execute { gate.await(5, TimeUnit.SECONDS) }
        for (k in listOf("AAAAAAAAAA1", "BBBBBBBBBB2", "CCCCCCCCCC3")) t.start(k, film(k))
        gate.countDown()
        settle(40)
        assertEquals(setOf("CCCCCCCCCC3"), asked.toSet())
        t.release()
    }

    // ---------- The trailer page ----------

    @Test fun altYaziliInTwoWordsIsNotCalledDubbedWhileItPlays() {
        youTube("blockedUntil").setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        val p = film("AAAAAAAAAA1")
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
        TrailerActivity::class.java.getDeclaredField("shownSource").apply { isAccessible = true }
            .set(screen.get(), TrailerSource("https://v", null, false, "ua", emptyList(), 1080, "Ray Gunn | Türkçe Alt Yazılı Fragman"))
        assertEquals("sub", TrailerActivity::class.java.getDeclaredMethod("trailerLanguage").apply { isAccessible = true }.invoke(screen.get()))
        screen.pause().stop().destroy()
    }

    @Test fun oneThatFailedIsNotTriedAgainAfterTheAddonsFailedToo() {
        youTube("blockedUntil").setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        val p = film("AAAAAAAAAA1", "BBBBBBBBBB2")
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(p))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, Intent(app, TrailerActivity::class.java).putExtra("id", p.trailer).putExtra("title", p.title)).setup()
        fun id() = TrailerActivity::class.java.getDeclaredField("id").apply { isAccessible = true }.get(screen.get())
        settle()
        assertEquals("AAAAAAAAAA1", id())
        StreailerTrailers.fetch = { """{"streams":[{"name":"🎬▶️ Trailer","title":"Ray Gunn | Türkçe Dublaj Fragman","ytId":"SSSSSSSSSS1"}]}""" }
        StreailerTrailers.lookup(p)
        TrailerActivity::class.java.getDeclaredMethod("tryOtherTrailer").apply { isAccessible = true }.invoke(screen.get())
        assertEquals("the add-on's", "SSSSSSSSSS1", id())
        TrailerActivity::class.java.getDeclaredMethod("leaveAddonTrailer", Pick::class.java).apply { isAccessible = true }.invoke(screen.get(), p)
        assertEquals("not the one that failed first", "BBBBBBBBBB2", id())
        screen.pause().stop().destroy()
    }
}
