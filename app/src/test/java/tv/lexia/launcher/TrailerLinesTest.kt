package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.widget.FrameLayout
import androidx.media3.common.text.Cue
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.ui.SubtitleView
import androidx.test.core.app.ApplicationProvider
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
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
import org.robolectric.shadows.ShadowChoreographer
import java.net.InetAddress
import java.time.Duration
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * A trailer's Turkish lines on the screens (24–25 Aralık): behind the home screen and in the screensaver
 * ([HeroTrailer]), and on the trailer page; in LeXia's own player with a real file, and in YouTube's
 * embedded one as its page tells. An original trailer's lines are always seen, a Turkish-speaking one's
 * only in the silence.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class TrailerLinesTest {
    private val blocked = YouTubeStreams::class.java.getDeclaredField("blockedUntil").apply { isAccessible = true }
    private val film = javaClass.getResourceAsStream("/oynatma/betimleme.mkv")!!.readBytes()
    private val server = MockWebServer()
    private val asked = Collections.synchronizedList(ArrayList<String>())
    /** While it is set no text is given out: what happens in the meantime can be looked at. */
    @Volatile private var held: CountDownLatch? = null
    /** The film waits for its text: a busy machine must not play a line before it is there. */
    @Volatile private var textFirst: CountDownLatch? = null

    @Before fun ready() {
        // The clock goes only as the test lets it: an animation run through in one step took it 2,2 s further, the
        // film ran after it, and a line of two seconds was over before anyone looked (pr-build, 25 Aralık).
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        blocked.setLong(YouTubeStreams, System.currentTimeMillis() + 3_600_000L)
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val path = request.path.orEmpty()
                asked += path
                held?.await(20, TimeUnit.SECONDS)
                // YouTube's own translation is refused, as it mostly is.
                if ("tlang" in path) return MockResponse().setResponseCode(429)
                if (path.startsWith("/film")) {
                    textFirst?.await(20, TimeUnit.SECONDS)
                    val from = Regex("bytes=(\\d+)-").find(request.getHeader("Range").orEmpty())?.groupValues?.get(1)?.toInt() ?: 0
                    return MockResponse().setResponseCode(if (from > 0) 206 else 200).setHeader("Accept-Ranges", "bytes")
                        .apply { if (from > 0) setHeader("Content-Range", "bytes $from-${film.lastIndex}/${film.size}") }
                        .setBody(Buffer().write(film, from, film.size - from))
                }
                textFirst?.countDown()
                return MockResponse().setBody("""{"events":[{"tStartMs":500,"dDurationMs":2000,"segs":[{"utf8":"Kim o?"}]},{"tStartMs":2500,"dDurationMs":60000,"segs":[{"utf8":"Benim."}]}]}""")
            }
        }
        server.start(InetAddress.getByName("127.0.0.1"), 0)
        TrailerWords.reset("http://127.0.0.1:1/", "http://127.0.0.1:1/", null)
        // The made-up films have only the trailers given here: nobody is asked for others.
        StreailerTrailers.clearForTests()
        StreailerTrailers.fetch = { null }
    }

    @After fun tearDown() {
        blocked.setLong(YouTubeStreams, 0L)
        server.shutdown()
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun until(ms: Long, done: () -> Boolean): Boolean {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10))
            if (done()) return true
            Thread.sleep(10)
        }
        return false
    }

    private val own get() = TrailerText("tr", false, server.url("/own").toString())
    private val heard get() = TrailerText("tr", true, server.url("/heard").toString())
    private fun source(title: String, vararg texts: TrailerText, sound: Boolean = false) =
        TrailerSource(server.url("/film.mkv").toString(), null, false, "deneme", texts.toList(), 1080, title, turkishAudio = sound)

    private fun pick(vararg trailers: Pair<String, String>, backdrop: String = "") = Pick(
        title = "Deneme", meta = "", overview = "", backdrop = backdrop, reason = "", trailer = trailers.first().first, logo = "", imdb = 0.0, year = "2026",
        genres = emptyList(), runtime = 0, id = 7, trailers = trailers.map { Video(it.first, it.second) }
    )

    @Suppress("UNCHECKED_CAST")
    private fun <T> Any.field(name: String): T = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this) as T
    private fun Any.call(name: String, vararg args: Any?): Any? =
        javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size }.apply { isAccessible = true }.invoke(this, *args)

    // ---------- Behind the pages, and the screensaver ----------

    private var lines = ""

    private fun hero(p: Pick, instead: String? = null, set: HeroTrailer.() -> Unit = {}): HeroTrailer {
        val activity = Robolectric.buildActivity(Activity::class.java).setup().get()
        val stage = FrameLayout(activity)
        activity.setContentView(stage)
        return HeroTrailer(activity, stage).also { t ->
            t.onCues = { cues: List<Cue> -> lines = cues.joinToString { it.text.toString() } }
            if (instead != null) t.turkishInstead = { instead }
            t.set()
            t.start(p.trailer, film = p)
            repeat(20) { Thread.sleep(5); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(10)) }
        }
    }

    private fun HeroTrailer.now(): String = field("current")
    /** [source] as if YouTube had given it: LeXia's own player. */
    private fun HeroTrailer.plays(source: TrailerSource) {
        field<HeroWeb>("web").stop()
        HeroTrailer::class.java.getDeclaredField("onWeb").apply { isAccessible = true }.setBoolean(this, false)
        call("play", source, field<Int>("token"))
    }

    @Test fun anOriginalTrailersLinesAreSeenWithTheSoundToo() {
        textFirst = CountDownLatch(1)
        val t = hero(pick("AAAAAAAAAA1" to "Orijinal fragman")) { soundOnKey = true }
        t.plays(source("F1 | Official Trailer", own))
        assertTrue("its line", until(20_000) { lines == "Kim o?" })
        assertFalse("a clean picture: the bands may come", t.wordsInPicture)
        t.setHeard(true)
        assertEquals("Kim o?", lines)
        assertTrue("the next one", until(8_000) { lines == "Benim." })
        t.stop()
        assertEquals("", lines)
    }

    /** kullanıcı, 25 Aralık: "dublajlı film fragmanında sessizdeyken … sesi açınca gelmesi mantıklı olmaz". */
    @Test fun aDubbedTrailersLinesAreForTheSilence() {
        textFirst = CountDownLatch(1)
        val t = hero(pick("AAAAAAAAAA2" to "Türkçe dublaj fragman")) { soundOnKey = true }
        t.plays(source("Deneme | Türkçe Dublajlı Fragman", own, heard))
        assertTrue("silent: its line", until(20_000) { lines == "Kim o?" })
        t.setHeard(true)
        assertEquals("", lines)
        t.setHeard(false)
        assertTrue("silent again", until(1_000) { lines.isNotEmpty() })
        t.stop()

        // Its sound comes by itself ("Fragman sesi: Açık").
        val loud = hero(pick("AAAAAAAAAA3" to "Türkçe dublaj fragman")) { sound = true }
        loud.plays(source("Deneme | Türkçe Dublajlı Fragman", own, heard))
        assertTrue(until(20_000) { loud.active && loud.field<ExoPlayer?>("player")?.isPlaying == true })
        until(1_500) { false }
        assertEquals("", lines)
        loud.stop()
    }

    @Test fun inTheEmbeddedPlayerItsPageTells() {
        val t = hero(pick("AAAAAAAAAA4" to "Orijinal fragman"))
        val web = t.field<HeroWeb>("web")
        web.onTrailer!!("BBBBBBBBBBB", TrailerFacts("Another film's", "", listOf(own)))
        assertFalse("not of the trailer before", until(300) { asked.any { "own" in it } })
        web.onTrailer!!("AAAAAAAAAA4", TrailerFacts("F1 | Official Trailer", "", listOf(own)))
        assertTrue(until(5_000) { asked.any { "own" in it } })
        assertTrue(until(5_000) { t.field<TrailerPrompter>("prompter").lines != null })
        web.onLine!!("AAAAAAAAAA4", 1)
        assertEquals("Benim.", lines)
        web.onLine!!("AAAAAAAAAA4", -1)
        assertEquals("", lines)
    }

    /** Nobody wrote it down, and its picture has no Turkish words: the film's Turkish trailer, if it has one. */
    @Test fun withNothingToReadTheFilmsTurkishTrailerPlays() {
        val film = pick("AAAAAAAAAA5" to "Orijinal fragman", "TURKCE00001" to "Türkçe altyazılı fragman")
        val t = hero(film, instead = "TURKCE00001")
        t.field<HeroWeb>("web").onTrailer!!("AAAAAAAAAA5", TrailerFacts("F1 | Official Trailer", "", emptyList()))
        assertEquals("TURKCE00001", t.now())
        // One that can be read stays, and one whose picture has the words.
        for ((title, texts) in listOf("F1 | Official Trailer" to listOf(TrailerText("en", true, server.url("/en").toString())), "F1 | Türkçe Altyazılı Fragman" to emptyList())) {
            val stays = hero(film, instead = "TURKCE00001")
            stays.field<HeroWeb>("web").onTrailer!!("AAAAAAAAAA5", TrailerFacts(title, "", texts))
            assertEquals(title, "AAAAAAAAAA5", stays.now())
        }
    }

    /** Written down, but no door would translate it, and it is not on the screen yet: the Turkish one after all. */
    @Test fun withNoTranslationTheFilmsTurkishTrailerPlays() {
        val t = hero(pick("AAAAAAAAAA7" to "Orijinal fragman", "TURKCE00004" to "Türkçe altyazılı fragman"), instead = "TURKCE00004")
        t.plays(source("F1 | Official Trailer", TrailerText("en", true, server.url("/en").toString())))
        assertTrue(until(8_000) { t.now() == "TURKCE00004" })
    }

    /**
     * The screensaver over another page (kullanıcı, 25 Aralık: "sesi kapalıyken altyazı gelsin, sese basınca
     * gitsin … orijinal dildekinde her türlü mantıklı").
     */
    @Test fun theScreensaverHasThemInTheSilence() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Prefs(app).apply { saverStyle = "trailers"; saverSound = 1 }
        fun saver(key: String, facts: TrailerFacts, test: (HeroTrailer, SubtitleView, () -> String) -> Unit) {
            PageSaver.films = listOf(pick(key to "Orijinal fragman", backdrop = "/b.jpg"))
            val screen = Robolectric.buildActivity(SaverActivity::class.java).setup()
            val page = screen.get()
            val t = page.field<HeroTrailer?>("trailer")!!
            val web = t.field<HeroWeb>("web")
            assertTrue("its trailer starts", until(8_000) { t.now() == key && web.onTrailer != null })
            web.onTrailer!!(key, facts)
            assertTrue(until(5_000) { t.field<TrailerPrompter>("prompter").lines != null })
            t.onShowing!!(true)
            web.onLine!!(key, 0)
            val view = page.field<SubtitleView>("captions")
            test(t, view) { if (view.visibility == android.view.View.VISIBLE) view.said else "" }
            page.finish()
            screen.pause().stop().destroy()
        }
        saver("AAAAAAAAAC1", TrailerFacts("Deneme | Türkçe Dublajlı Fragman", "", listOf(own, heard))) { t, view, said ->
            assertEquals("Kim o?", said())
            assertTrue("near the foot", view.field<Float>("bottomPaddingFraction") < 0.1f)
            t.setHeard(true)
            assertEquals("", said())
            t.setHeard(false)
            assertEquals("Kim o?", said())
            // The TV's own mute key while it is heard (27 Aralık), and again: as it was, heard at once.
            t.setHeard(true)
            until(500) { false }
            mute()
            assertTrue("the TV is silent", until(2_000) { said() == "Kim o?" })
            mute()
            assertTrue("heard again", until(2_000) { said() == "" })
        }
        saver("AAAAAAAAAC2", TrailerFacts("Decision to Leave | Official Trailer", "MUBI", listOf(own, own.copy(language = "ko", heard = true)))) { t, view, said ->
            assertEquals("Kim o?", said())
            t.setHeard(true)
            assertEquals("Kim o?", said())
            assertTrue("over the English lines in its picture", view.field<Float>("bottomPaddingFraction") > 0.25f)
        }
    }

    /** The bands and the slow move closer cut words the picture itself has at its foot. */
    @Test fun wordsInThePictureAreKnown() {
        fun words(label: String, facts: TrailerFacts?) = hero(pick("AAAAAAAAAA6" to label)).let { t ->
            facts?.let { t.field<HeroWeb>("web").onTrailer!!("AAAAAAAAAA6", it) }
            t.wordsInPicture to (t.captionLift > 0f)
        }
        assertEquals(true to false, words("Türkçe altyazılı fragman", null))
        assertEquals(false to false, words("Orijinal fragman", null))
        assertEquals("the video itself is believed first", false to false, words("Türkçe fragman", TrailerFacts("Invincible | Official Trailer", "Prime Video", listOf(TrailerText("en", true, "")))))
        assertEquals("English lines in it: ours stand above", true to true, words("Orijinal fragman", TrailerFacts("Decision to Leave | Official Trailer", "MUBI", listOf(TrailerText("ko", true, "")))))
    }

    /** A page in front of the viewer. */
    class Front : Activity() { override fun hasWindowFocus() = true }

    /** Keşfet's showcase: its trailer is heard there, and had no lines at all (27 Aralık). */
    @Test fun kesfetsShowcaseHasThemToo() {
        val a = Robolectric.buildActivity(Front::class.java).setup().get()
        val frame = FrameLayout(a)
        val stage = ExploreStage(a, Ui(a), frame)
        frame.addView(stage.panel, FrameLayout.LayoutParams(-1, 560))
        a.setContentView(frame)
        until(100) { false }
        fun plays(key: String, facts: TrailerFacts) {
            stage.feature(listOf(pick(key to "Orijinal fragman", backdrop = "/b.jpg")), "ÖNE ÇIKAN")
            val t = stage.field<HeroTrailer>("trailer")
            assertTrue("its trailer starts", until(12_000) { t.now() == key && t.field<HeroWeb>("web").onTrailer != null })
            val web = t.field<HeroWeb>("web")
            web.onTrailer!!(key, facts)
            assertTrue(until(5_000) { t.field<TrailerPrompter>("prompter").lines != null })
            web.onLine!!(key, 0)
        }
        val view = stage.field<SubtitleView>("captions")
        plays("AAAAAAAAAD1", TrailerFacts("F1 | Official Trailer", "", listOf(own)))
        assertEquals("Kim o?", view.said)
        stage.pause()
        assertEquals("", view.said)
        plays("AAAAAAAAAD2", TrailerFacts("Deneme | Türkçe Dublajlı Fragman", "", listOf(own, heard)))
        assertEquals("it is heard", "", view.said)
        until(500) { false }
        mute()
        assertTrue("the TV is silent", until(2_000) { view.said == "Kim o?" })
        mute()
        assertTrue("heard again", until(2_000) { view.said == "" })
        stage.release()
    }

    /** The headphones gone (27 Aralık): no trailer goes on aloud on the TV's own speakers. */
    @Test fun withoutTheHeadphonesItGoesSilent() {
        val t = hero(pick("AAAAAAAAAE1" to "Türkçe dublaj fragman")) { sound = true }
        t.plays(source("Deneme | Türkçe Dublajlı Fragman", own, heard))
        assertTrue(until(20_000) { t.active && t.field<ExoPlayer?>("player")?.isPlaying == true })
        // Its sound comes after a few seconds; the test's film is shorter.
        t.setHeard(true)
        assertTrue("heard", until(3_000) { t.heard })
        Unplugged.gone()
        assertTrue("silent", until(2_000) { !t.heard })
        assertFalse("the next one too", t.sound)
        Unplugged.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
        assertTrue("somebody is there", t.sound)
        t.stop()
    }

    @Test fun theTrailerPageWaitsThen() = page(pick("AAAAAAAAAE2" to "Orijinal fragman")) { page ->
        page.call("playNative", source("F1 | Official Trailer", own), 0, false)
        assertTrue(until(20_000) { page.field<ExoPlayer>("exo").isPlaying })
        Unplugged.gone()
        assertTrue("paused", until(3_000) { !page.field<ExoPlayer>("exo").playWhenReady })
        Unplugged.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_DOWN))
    }

    /** OK on the screensaver over another page opens the film its trailer is of, as the home screen's own. */
    @Test fun okOnTheScreensaversTrailerOpensTheFilm() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        Prefs(app).apply { saverStyle = "trailers"; saverSound = 1 }
        fun ok(shows: Boolean): Intent? {
            PageSaver.films = listOf(pick("AAAAAAAAAE3" to "Orijinal fragman", backdrop = "/b.jpg"))
            val screen = Robolectric.buildActivity(SaverActivity::class.java).setup()
            val page = screen.get()
            if (shows) page.field<HeroTrailer?>("trailer")!!.onShowing!!(true)
            page.dispatchKeyEvent(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_DPAD_CENTER))
            assertTrue("it ends", page.isFinishing)
            return shadowOf(page).nextStartedActivity.also { screen.pause().stop().destroy() }
        }
        assertEquals(DetailActivity::class.java.name, ok(shows = true)?.component?.className)
        assertEquals("a picture: it only wakes", null, ok(shows = false))
    }

    // ---------- The trailer page ----------

    private fun page(film: Pick, test: (TrailerActivity) -> Unit) {
        TrailerActivity::class.java.getDeclaredField("pendingFilms").apply { isAccessible = true }.set(null, listOf(film))
        val app = ApplicationProvider.getApplicationContext<Application>()
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", film.trailer).putExtra("title", film.title)
        val screen = Robolectric.buildActivity(TrailerActivity::class.java, intent).setup()
        test(screen.get())
        screen.get().finish()
        screen.pause().stop().destroy()
    }

    private val TrailerActivity.seen: String get() = field<SubtitleView>("captions").said
    /** What is written; a line on its way out ([TrailerCaptions.show]) no longer is. */
    private val SubtitleView.said: String get() = if (tag == true) field<List<Cue>>("cues").joinToString { it.text.toString() } else ""

    @Test fun theTrailerPageShowsThem() = page(pick("AAAAAAAAAB1" to "Orijinal fragman")) { page ->
        textFirst = CountDownLatch(1)
        page.call("playNative", source("F1 | Official Trailer", own), 0, false)
        assertTrue("its line", until(20_000) { page.seen == "Kim o?" })
        assertTrue(page.field("hasSubtitles"))
        assertEquals("FRAGMAN  ·  ORİJİNAL SES  ·  TÜRKÇE ALTYAZI", page.field<android.widget.TextView>("infoLabel").text.toString())
        page.field<TrailerPrompter>("prompter").off = true
        assertEquals("Altyazı: Kapalı", "", page.seen)
        page.field<TrailerPrompter>("prompter").off = false
        assertTrue(until(8_000) { page.seen == "Benim." })
        page.call("showEnd")
        assertEquals("nothing over the end card", "", page.seen)
    }

    /** The remote's mute key, on a TV that tells nobody. */
    private fun mute() {
        TvSilence.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_DOWN, android.view.KeyEvent.KEYCODE_VOLUME_MUTE))
        TvSilence.key(android.view.KeyEvent(android.view.KeyEvent.ACTION_UP, android.view.KeyEvent.KEYCODE_VOLUME_MUTE))
    }

    /** One that speaks Turkish is heard here: its lines are only for a silent TV (27 Aralık). */
    @Test fun aDubbedOneHasNoneThere() = page(pick("AAAAAAAAAB2" to "Türkçe dublaj fragman")) { page ->
        page.call("playNative", source("Deneme | Türkçe Dublajlı Fragman", own, heard), 0, false)
        assertTrue(until(20_000) { page.field<ExoPlayer>("exo").isPlaying })
        until(1_000) { false }
        assertEquals("", page.seen)
        assertFalse(page.field("hasSubtitles"))
        mute()
        assertTrue("the TV is silent", until(5_000) { page.seen.isNotEmpty() })
        assertFalse("not a choice of the page", page.field("hasSubtitles"))
        mute()
        assertTrue("heard again", until(2_000) { page.seen.isEmpty() })
    }

    /** The original one is on (the film's Turkish one was not known yet when the page opened). */
    private fun TrailerActivity.on(key: String) {
        javaClass.getDeclaredField("id").apply { isAccessible = true }.set(this, key)
        field<HashSet<String>>("switchedFor").clear()
    }

    @Test fun theEmbeddedPlayerTellsThePageToo() = page(pick("AAAAAAAAAB3" to "Orijinal fragman", "TURKCE00002" to "Türkçe dublaj fragman")) { page ->
        page.on("AAAAAAAAAB3")
        // Its text comes only once the place of the lines was seen: refused at once, the page had moved on before (25 Aralık).
        val hold = CountDownLatch(1).also { held = it }
        page.call("told", "AAAAAAAAAB3", TrailerFacts("Decision to Leave | Official Trailer", "MUBI", listOf(own.copy(language = "ko", heard = true))))
        assertEquals("AAAAAAAAAB3", page.field<String>("id"))
        assertTrue("over the picture's own English lines", until(10_000) { page.field<Float>("subtitleLift") > 0.25f })
        hold.countDown()
        // Neither door gives a translation, and it does not play yet: the film's Turkish trailer.
        assertTrue(until(8_000) { page.field<String>("id") == "TURKCE00002" })
    }

    @Test fun withNothingToReadThePageGoesToTheTurkishTrailerOnce() {
        val film = pick("AAAAAAAAAB4" to "Orijinal fragman", "TURKCE00003" to "Türkçe altyazılı fragman")
        page(film) { page ->
            page.on("AAAAAAAAAB4")
            page.call("told", "AAAAAAAAAB4", TrailerFacts("F1 | Official Trailer", "", emptyList()))
            assertEquals("TURKCE00003", page.field<String>("id"))
            // Its Turkish words are in its picture: nothing to look for.
            page.call("told", "TURKCE00003", TrailerFacts("F1 | Türkçe Altyazılı Fragman", "", emptyList()))
            assertEquals("TURKCE00003", page.field<String>("id"))
            assertFalse(page.field("hasSubtitles"))
            // Once for a film: the viewer may have gone back to the original one by hand.
            TrailerActivity::class.java.getDeclaredField("id").apply { isAccessible = true }.set(page, "AAAAAAAAAB4")
            page.call("told", "AAAAAAAAAB4", TrailerFacts("F1 | Official Trailer", "", emptyList()))
            assertEquals("AAAAAAAAAB4", page.field<String>("id"))
        }
    }
}
