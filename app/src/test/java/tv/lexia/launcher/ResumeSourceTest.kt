package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaRescue
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.data.repository.LeXiaLeft
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.ProxyHeaders
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.StreamBehaviorHints
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import org.robolectric.shadows.ShadowNetworkCapabilities
import java.io.File
import java.net.InetAddress
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Kullanıcı, 24 Aralık: "Devam ete basınca son kaldığım site yerine en uygun kaynaktan kaldığım yeri açsa".
 * What played well and still opens goes on at once; what stalled, or no longer opens, gives way to the
 * most suitable source. The real page, its searches answered by the test and its addresses by real servers.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class ResumeSourceTest {
    private companion object { var count = 0 }

    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val min = 60_000L
    private val place = 40 * min
    private val key = "tt${5_550_000 + ++count}"
    private val film = Pick(
        title = "Deneme Filmi", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2024", genres = listOf("Dram"), runtime = 120, id = 555_000 + count, imdbId = key
    )
    private val memory get() = SourceMemory(app)
    private val servers = mutableListOf<MockWebServer>()

    /** The TV's own connection, as Android checked it. */
    private fun internet(on: Boolean) {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = ShadowNetworkCapabilities.newInstance()
        if (on) for (c in listOf(NetworkCapabilities.NET_CAPABILITY_INTERNET, NetworkCapabilities.NET_CAPABILITY_VALIDATED)) shadowOf(caps).addCapability(c)
        shadowOf(cm).setNetworkCapabilities(cm.activeNetwork, caps)
    }

    @Before fun setUp() {
        internet(on = true)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        app.getSharedPreferences("media_addons", Application.MODE_PRIVATE).edit().putString("installed_v1",
            """[{"url":"http://127.0.0.1:9","id":"test","name":"Test","types":["movie"],"resources":["stream"],"enabled":true}]""").commit()
        LeXiaNuvio.streams = object : StreamRepository {
            override fun setLocalPluginSearchPaused(paused: Boolean) = Unit
            override fun getStreamsFromAllAddons(
                type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
                priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
            ): Flow<NetworkResult<List<AddonStreams>>> {
                anew += forceRefresh
                return found.takeWhile { it != null }.map { all ->
                    NetworkResult.Success(all!!.groupBy { it.addonName }.map { (site, of) -> AddonStreams(site, null, of) })
                }
            }
            override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
            override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> =
                NetworkResult.Success(emptyList())
        }
    }

    /** Each search: whether it was made anew, not joined to the one before. */
    private val anew = java.util.concurrent.CopyOnWriteArrayList<Boolean>()

    /** The next test in this JVM searches for itself. */
    private val before = LeXiaNuvio.streams

    @After fun tearDown() {
        LeXiaNuvio.streams = before
        LeXiaPlayerActivity.progress = null
        servers.forEach { runCatching { it.shutdown() } }
    }

    // ---------- The sites ----------

    private fun site(answer: () -> MockResponse): String {
        val s = MockWebServer()
        s.dispatcher = object : Dispatcher() { override fun dispatch(request: RecordedRequest) = answer() }
        s.start(InetAddress.getByName("127.0.0.1"), 0)
        servers += s
        return s.url("/film.mp4").toString()
    }

    private fun opens(afterMs: Long = 0) = site {
        MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4").setHeader("Content-Range", "bytes 0-0/9000")
            .setBody("x").setHeadersDelay(afterMs, TimeUnit.MILLISECONDS)
    }

    private fun gone(afterMs: Long = 0) = site { MockResponse().setResponseCode(403).setHeadersDelay(afterMs, TimeUnit.MILLISECONDS) }
    private fun silent() = site { MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE) }

    /** The search of the page to be opened next: each list is all that was found so far; null, it is over. */
    private var found = MutableSharedFlow<List<Stream>?>(replay = 16)

    private fun source(site: String, address: String, sound: String = "dublaj") = Stream(
        name = "$site - 1080p", title = "Deneme Filmi $sound", description = null, url = address, ytId = null, infoHash = null,
        fileIdx = null, externalUrl = null, addonName = site, addonLogo = null, behaviorHints = null
    )

    // ---------- Where the film was left ----------

    private fun left(site: String, address: String, daysAgo: Int = 0, sound: String = "dublaj") {
        MediaPlaybackStore(app).save(key, place, 120 * min)
        memory.playedFrom(key, MediaStream(site, "$site - 1080p", "Deneme Filmi $sound", address, emptyMap(), emptyList()))
        if (daysAgo > 0) File(app.filesDir, "last_source").listFiles()!!.maxBy { it.lastModified() }.let { f ->
            f.writeText(JSONObject(f.readText()).put("at", System.currentTimeMillis() - daysAgo * 24 * 60 * min).toString())
        }
    }

    // ---------- The page ----------

    private inner class Page(val activity: MediaSourcePickerActivity) {
        /** How long the page's own clock ran until the last [started]. */
        var took = 0L

        private fun turn(pace: Int): String? {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            took += 50
            Thread.sleep(50L / pace)
            return shadowOf(activity).nextStartedActivityForResult?.intent?.getStringExtra("streamUrl")
        }

        /** The address the player is opened with; the page's clock runs [pace] times as fast as the wall's. */
        fun started(pace: Int = 10): String {
            took = 0L
            val end = System.currentTimeMillis() + 30_000
            while (System.currentTimeMillis() < end) turn(pace)?.let { return it }
            throw AssertionError("no player was opened. ${stood()}")
        }

        private fun field(name: String): Any? =
            MediaSourcePickerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.get(activity)

        private fun stood() = listOf("auto", "searching", "resumeSite", "playing", "failed").joinToString { "$it=${field(it)}" } +
            ", sources=${(field("streams") as List<*>).size}, says: ${(field("status") as TextView).text}, threads: " +
            Thread.getAllStackTraces().filterKeys { !it.isDaemon || it.name.startsWith("DefaultDispatcher") }.values
                .mapNotNull { at -> at.firstOrNull { l -> "lexia" in l.className || "nuvio" in l.className }?.toString() }.distinct()

        /** The page comes to say [text]; no player is opened meanwhile. */
        fun comesToSay(text: String) {
            val end = System.currentTimeMillis() + 30_000
            while (!says(text)) {
                assertTrue("it never said so. ${stood()}", System.currentTimeMillis() < end)
                assertNull(turn(5))
            }
        }

        /** The page's clock runs for [ms] and no player is opened. */
        fun staysPut(ms: Long, pace: Int = 10) {
            val from = took
            while (took - from < ms) assertNull(turn(pace))
        }

        /** [n] sources are on the page (or wait behind the player). */
        fun has(n: Int) {
            fun of(name: String) = field(name) as List<*>?
            val end = System.currentTimeMillis() + 15_000
            while (of("streams").orEmpty().size < n && of("heldPart").orEmpty().size < n) {
                assertTrue("$n sources", System.currentTimeMillis() < end)
                assertNull(turn(1))
            }
        }

        /**
         * The player plays on for [minutes] (or [ms]) and is left: [home] with the Home key, which closes this page
         * too, else with Geri. [on]: the source it was on by then, if not the one it was opened with.
         */
        fun watched(minutes: Int = 0, stalls: Int = 0, on: Stream? = null, home: Boolean = false, ms: Long = minutes * min, elsewhere: String? = null) {
            val record = LeXiaPlayerActivity.progress!!
            record.save(elsewhere ?: key, place + ms, 120 * min, 0L)
            val waited = stalls * 6_000L
            record.left(LeXiaLeft(
                url = on?.url ?: "the first", name = on?.name.orEmpty(), addonName = on?.addonName.orEmpty(),
                headers = on?.behaviorHints?.proxyHeaders?.request.orEmpty(), changed = on != null, elsewhere = elsewhere,
                playedMs = ms, stalls = stalls, stallMs = waited, silent = home
            ))
            if (!home) MediaSourcePickerActivity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java)
                .apply { isAccessible = true }
                .invoke(activity, 41, Activity.RESULT_CANCELED, Intent()
                    .putExtra(LeXiaPlayerActivity.RESULT_START_MS, 1_200L)
                    .putExtra(LeXiaPlayerActivity.RESULT_PLAYED_MS, ms)
                    .putExtra(LeXiaPlayerActivity.RESULT_STALLS, stalls)
                    .putExtra(LeXiaPlayerActivity.RESULT_STALL_MS, waited))
            settle()
        }

        fun <T> its(name: String): T {
            @Suppress("UNCHECKED_CAST")
            return field(name) as T
        }

        fun press(key: Int) {
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, key))
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, key))
        }

        /** The player comes back: its source would not open. */
        fun wouldNotOpen() {
            MediaSourcePickerActivity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java)
                .apply { isAccessible = true }.invoke(activity, 41, PlayerActivity.RESULT_FAILED, Intent())
        }

        fun says(text: String): Boolean {
            fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
            return views(activity.window.decorView).any { it is TextView && text in it.text }
        }
    }

    /** What is written on other threads is written. */
    private fun settle() = repeat(15) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(20) }

    /** "Devam et" pressed: the source page as it opens on the TV. */
    private fun resume(test: Page.() -> Unit) = resume(film, {}, test)

    private fun resume(film: Pick, first: (MediaSourcePickerActivity) -> Unit, test: Page.() -> Unit) {
        val page = Robolectric.buildActivity(MediaSourcePickerActivity::class.java,
            Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", film.toJson().toString()))
        first(page.get())
        page.create().start().postCreate(null).resume()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(page.get(), page.get().window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(page.get())
        try {
            Page(page.get()).test()
        } finally {
            page.get().finish()
            page.pause().stop().destroy()
        }
    }

    private fun search(vararg all: Stream, over: Boolean = false) {
        if (all.isNotEmpty()) check(found.tryEmit(all.toList()))
        if (over) check(found.tryEmit(null))
    }

    private fun newSearch() { found = MutableSharedFlow(replay = 16) }

    // ---------- It played well ----------

    @Test fun whatPlayedWellGoesOnAtOnce() {
        val a = opens()
        left("SiteA", a)
        search(source("SiteB", opens()))
        resume {
            assertEquals(a, started())
            assertEquals(place, LeXiaPlayerActivity.progress!!.positionMs(key))
            watched(10)
        }
        newSearch()
        search(source("SiteA", a), source("SiteB", opens()))
        resume { assertEquals("a smooth evening changes nothing", a, started()) }
    }

    /** The other sources were found sooner than yesterday's address could answer. */
    @Test fun yesterdaysAddressThatStillOpensGoesOn() {
        val a = opens(afterMs = 700)
        left("SiteA", a, daysAgo = 1)
        search(source("SiteB", opens()), over = true)
        resume { assertEquals(a, started()) }
    }

    @Test fun yesterdaysAddressOpensThoughNothingElseWasFound() {
        val a = opens(afterMs = 700)
        left("SiteA", a, daysAgo = 1)
        search(over = true)
        resume { assertEquals(a, started()) }
    }

    /** "Ses gecikmesi" goes with the film and the site, "Sesi yükselt" with the film (26 Aralık: both were forgotten). */
    @Test fun theSoundSetInAFilmIsThereTheNextTime() {
        val a = opens()
        val b = opens()
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", b))
        resume {
            assertEquals(a, started())
            has(2)
            val record = LeXiaPlayerActivity.progress!!
            assertEquals(0, record.soundDelayMs(a))
            assertEquals(0, record.louderDb())
            record.keepSound(a, 75, null)
            record.keepSound(a, null, 4)
            watched(10)
        }
        newSearch()
        search(source("SiteA", a), source("SiteB", b))
        resume {
            started(); has(2)
            val record = LeXiaPlayerActivity.progress!!
            assertEquals(75, record.soundDelayMs(a))
            assertEquals("another copy", 0, record.soundDelayMs(b))
            assertNull("not one of this film's", record.soundDelayMs("http://127.0.0.1:9/baska.mp4"))
            assertEquals(4, record.louderDb())
            record.keepSound(a, 0, 0)
            assertEquals(0, record.soundDelayMs(a))
            assertEquals(0, record.louderDb())
        }
    }

    // ---------- It no longer opens ----------

    /** Its site has not answered, and some add-on is still looking: neither is waited for. */
    @Test fun aDeadAddressDoesNotHoldTheFilmUp() {
        val b = opens()
        left("SiteA", gone(), daysAgo = 1)
        search(source("SiteB", b))
        resume {
            assertEquals(b, started())
            assertEquals(place, LeXiaPlayerActivity.progress!!.positionMs(key))
        }
    }

    /** The film's page had found the sources already. */
    @Test fun withSourcesAtHandItOpensAtOnce() {
        val b = opens()
        left("SiteA", gone(), daysAgo = 1)
        memory.keep(key, listOf(MediaStream("SiteB", "SiteB - 1080p", "Deneme Filmi dublaj", b, emptyMap(), emptyList())))
        resume { assertEquals(b, started(pace = 1))
            assertTrue("no waiting for more answers: $took ms", took < 6_000) }
    }

    /** "Kaynağı kendiliğinden seç" is off: "Devam et" is still no choosing of sources. */
    @Test fun itGoesOnByItselfWhateverTheSetting() {
        Prefs(app).playAutoSource = false
        val b = opens()
        left("SiteA", gone(), daysAgo = 1)
        search(source("SiteB", b), over = true)
        resume { assertEquals(b, started()) }
    }

    @Test fun dubbedStaysDubbed() {
        val b = opens()
        left("SiteA", silent(), daysAgo = 1)
        search(source("SiteA", opens(), sound = "altyazılı"))
        resume {
            has(1)
            staysPut(500, pace = 1) // its subtitled copy is not what was watched
            search(source("SiteA", opens(), sound = "altyazılı"), source("SiteB", b))
            assertEquals(b, started(pace = 2))
        }
    }

    private fun choseByHand(what: String) = app.getSharedPreferences("media_source_picker", Application.MODE_PRIVATE).edit()
        .putString("choices", JSONObject().put(film.key, what).toString()).commit()

    /** Picked from the list though a dubbed copy was there: the film does not change its language half way. */
    @Test fun theOriginalChosenByHandStaysTheOriginal() {
        val c = opens()
        choseByHand("sitea|1080|Altyazılı")
        left("SiteA", gone(), daysAgo = 1, sound = "altyazılı")
        search(source("SiteB", opens()), source("SiteC", c, sound = "altyazılı"))
        resume { assertEquals(c, started()) }
    }

    /** Picked by hand, but nothing says what its sound is: Türkçe dublaj first, as always. */
    @Test fun aChoiceWithNoWordOfItsSoundIsNoChoiceOfTheOriginal() {
        val c = opens()
        choseByHand("sitea|1080|")
        left("SiteA", gone(), daysAgo = 1, sound = "")
        search(source("SiteB", opens(), sound = "altyazılı"), source("SiteC", c))
        resume { assertEquals(c, started()) }
    }

    /** A Hindi dub is neither Türkçe dublaj nor the original: the original goes first (26 Aralık). */
    @Test fun anotherLanguagesDubComesAfterTheOriginal() {
        val c = opens(afterMs = 400)
        left("SiteA", gone(), daysAgo = 1)
        search(source("SiteB", opens(), sound = "Hindi Dubbed"), source("SiteC", c, sound = ""), over = true)
        resume { assertEquals(c, started()) }
    }

    /** The same for one who watches it in the original. */
    @Test fun anotherLanguagesDubIsNoOriginal() {
        val c = opens(afterMs = 400)
        choseByHand("sitea|1080|Altyazılı")
        left("SiteA", gone(), daysAgo = 1, sound = "altyazılı")
        search(source("SiteB", opens(), sound = "Hindi Dubbed"), source("SiteC", c, sound = "altyazılı"), over = true)
        resume { assertEquals(c, started()) }
    }

    /** LeXia had found no dubbed copy then; now there is one. */
    @Test fun theOriginalPlayedForWantOfADubbedOneGivesWay() {
        val b = opens()
        left("SiteA", gone(), daysAgo = 1, sound = "altyazılı")
        search(source("SiteC", opens(), sound = "altyazılı"), source("SiteB", b))
        resume { assertEquals(b, started()) }
    }

    @Test fun nothingAtAllIsSaidPlainly() {
        left("SiteA", gone(afterMs = 700), daysAgo = 1)
        search(over = true)
        resume {
            comesToSay("Oynatılabilir kaynak bulunamadı")
        }
    }

    /** A key while yesterday's address is asked: the viewer looks for themselves, nothing starts. */
    @Test fun aKeyMeansTheViewerChooses() {
        val pressed = CountDownLatch(1)
        left("SiteA", site {
            pressed.await(2, TimeUnit.SECONDS)
            MockResponse().setResponseCode(206).setHeader("Content-Type", "video/mp4").setBody("x")
        }, daysAgo = 1)
        search(source("SiteB", opens()), over = true)
        resume {
            has(1)
            staysPut(200, pace = 1)
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
            activity.dispatchKeyEvent(KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DPAD_DOWN))
            pressed.countDown()
            staysPut(12_000, pace = 5)
            // Once the search is over, which on a busy machine is later than this page's twelve seconds (pr-build, 25 Aralık).
            comesToSay("Bir kaynak seç")
        }
    }

    // ---------- It gave trouble ----------

    @Test fun whatStalledLastTimeGivesWay() {
        val a = opens()
        val b = opens(afterMs = 400)
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", b))
        resume {
            assertEquals(a, started())
            watched(10, stalls = 6)
        }
        newSearch()
        search(source("SiteA", a), source("SiteB", b))
        resume {
            assertEquals(b, started())
            assertEquals(place + 10 * min, LeXiaPlayerActivity.progress!!.positionMs(key))
            watched(10)
        }
        // The new one played well: it is the one now.
        newSearch()
        search(source("SiteA", a), source("SiteB", b))
        resume { assertEquals(b, started()) }
    }

    /** Given up on within the first minute. */
    @Test fun whatStalledRightAwayGivesWay() {
        val a = opens()
        val b = opens(afterMs = 400)
        left("SiteA", a)
        search(source("SiteA", a))
        resume {
            assertEquals(a, started())
            watched(ms = 20_000L, stalls = 3)
        }
        newSearch()
        search(source("SiteA", a), source("SiteB", b))
        resume { assertEquals(b, started()) }
    }

    /** Left with the Home key: Android closes the source page with the player, and it hears of nothing else. */
    @Test fun whatStalledGivesWayAfterTheHomeKeyToo() {
        val a = opens()
        val b = opens(afterMs = 400)
        left("SiteA", a)
        search(source("SiteA", a))
        resume { assertEquals(a, started()); watched(10, stalls = 6, home = true) }
        newSearch()
        search(source("SiteA", a), source("SiteB", b))
        resume { assertEquals(b, started()) }
    }

    /** ...and the site's record learns of it, so another film does not begin there. */
    @Test fun theSitesRecordIsKeptAfterTheHomeKeyToo() {
        val a = opens()
        left("SiteA", a)
        search(source("SiteA", a))
        resume { assertEquals(a, started()); watched(20, home = true) }
        assertTrue("it played", memory.lastPlayedAt("SiteA") > 0)
        assertEquals("a smooth play", false, memory.shaky("SiteA"))
        repeat(2) {
            newSearch()
            left("SiteA", a)
            search(source("SiteA", a))
            resume { assertEquals(a, started()); watched(20, stalls = 9, home = true) }
        }
        assertTrue("two evenings of stops", memory.shaky("SiteA"))
    }

    /** The TV slept in the middle; the rest of the film played without a stop. */
    @Test fun aSmoothRestMakesUpForABadStart() {
        val a = opens()
        left("SiteA", a)
        search(source("SiteA", a))
        resume {
            assertEquals(a, started())
            val record = LeXiaPlayerActivity.progress!!
            record.save(key, place + 5 * min, 120 * min, 0L)
            record.left(LeXiaLeft("the first", "", "", emptyMap(), false, null, 5 * min, 5, 30_000L, silent = false))
            settle()
            watched(70, stalls = 5)
        }
        newSearch()
        search(source("SiteB", opens()))
        resume { assertEquals(a, started()) }
    }

    @Test fun aLostConnectionIsNotTheSourcesFault() {
        val a = opens()
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", opens()))
        resume {
            assertEquals(a, started())
            internet(on = false)
            watched(10, stalls = 6)
        }
        internet(on = true)
        newSearch()
        search(source("SiteB", opens()))
        resume { assertEquals(a, started()) }
    }

    /** Every site stopped that evening: the line, not the source. */
    @Test fun aSlowEveningIsNotTheSourcesFault() {
        val a = opens()
        left("SiteA", a)
        memory.playback("SiteC", 20 * min, 8, 60_000L)
        search(source("SiteA", a), source("SiteB", opens()))
        resume {
            assertEquals(a, started())
            watched(10, stalls = 6)
        }
        newSearch()
        search(source("SiteB", opens()))
        resume { assertEquals(a, started()) }
    }

    @Test fun aSiteThatKeepsFailingGivesWay() {
        val b = opens(afterMs = 400)
        left("SiteA", opens())
        repeat(2) { memory.failed("SiteA") }
        search(source("SiteA", opens()), source("SiteB", b))
        resume { assertEquals(b, started()) }
    }

    /** "Bu siteyi önerme", said after the film was left there. */
    @Test fun aSitePutAwayDoesNotComeBack() {
        val b = opens()
        left("SiteA", opens())
        Prefs(app).sitesOff = setOf("SiteA")
        search(source("SiteA", opens()), source("SiteB", b))
        resume { assertEquals(b, started()) }
    }

    /** One that stops is better than one that does not open: the other site has been failing for days. */
    @Test fun aSiteThatDoesNotOpenIsNotTriedFirst() {
        val a = opens()
        left("SiteA", a)
        search(source("SiteA", a))
        resume { assertEquals(a, started()); watched(10, stalls = 6) }
        repeat(4) { memory.failed("SiteB") }
        newSearch()
        search(source("SiteB", opens()), source("SiteA", a), over = true)
        resume { assertEquals(a, started()) }
    }

    /** Türkçe dublaj comes before that: the only dubbed copy is the one that stalled. */
    @Test fun aSubtitledCopyDoesNotReplaceTheDubbedOne() {
        val a = opens()
        left("SiteA", a)
        repeat(2) { memory.failed("SiteA") }
        search(source("SiteA", a), source("SiteB", opens(), sound = "altyazılı"), over = true)
        resume { assertEquals(a, started()) }
    }

    /** Only what stalled is there so far: a while longer for another; none comes, so it plays after all. */
    @Test fun whatStalledStillPlaysWhenNothingElseIsLeft() {
        val a = opens()
        val b = opens(afterMs = 400)
        fun stalled() {
            newSearch()
            left("SiteA", a)
            search(source("SiteA", a))
            resume { assertEquals(a, started()); watched(10, stalls = 6) }
            newSearch()
        }
        stalled()
        search(source("SiteA", a))
        resume {
            has(1)
            staysPut(8_000)
            search(source("SiteA", a), source("SiteB", b))
            assertEquals("the other came late", b, started())
        }
        stalled()
        search(source("SiteA", a), over = true)
        resume { assertEquals(a, started()) }
    }

    // ---------- Changed while it played ----------

    @Test fun theSourceLeXiaSwitchedToIsTheLast() {
        val a = opens()
        val b = opens()
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", b))
        resume {
            assertEquals(a, started())
            has(2)
            LeXiaPlayerActivity.progress!!.save(key, place + min, 120 * min, 0L)
            LeXiaRescue.report!!(LeXiaRescue.Option(b, emptyMap(), "SiteB - 1080p", "SiteB", ""), true, "", 900L)
            settle()
            assertEquals(b, memory.lastPlayed(key)!!.url)
            // The stops were the first one's.
            watched(20, stalls = 6, on = source("SiteB", b))
        }
        newSearch()
        search(source("SiteA", a))
        resume { assertEquals(b, started()) }
    }

    @Test fun theSourceTheViewerSwitchedToIsTheLast() {
        val a = opens()
        val b = opens()
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", b))
        resume {
            assertEquals(a, started())
            has(2)
            watched(20, on = source("SiteB", b))
            assertEquals(b, memory.lastPlayed(key)!!.url)
        }
        newSearch()
        search(source("SiteA", a))
        resume { assertEquals(b, started()) }
    }

    /** The player's own list looks again after a quarter of an hour: the same source has a new address then. */
    @Test fun aSourceFoundAfreshInThePlayerIsTheLast() {
        val a = opens()
        val b = opens()
        val login = mapOf("Referer" to "https://site.example/")
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", "https://eski.example/b.mp4"))
        resume {
            assertEquals(a, started())
            has(2)
            watched(40, stalls = 6, on = source("SiteB", b).copy(behaviorHints = StreamBehaviorHints(null, null, null, ProxyHeaders(login, null))))
        }
        val last = memory.lastPlayed(key)!!
        assertEquals(listOf(b, "SiteB", "SiteB - 1080p", "Dublaj", login), listOf(last.url, last.addonName, last.name, last.tags.turkish, last.headers))
        newSearch()
        search(source("SiteA", a))
        resume { assertEquals(b, started()) }
    }

    /** The next episode played on in the player: "Devam et" of that one goes on from what it played from. */
    @Test fun anotherEpisodeGoneOnToInThePlayerKeepsItsOwn() {
        val a = opens()
        val b = opens()
        left("SiteA", a)
        search(source("SiteA", a), source("SiteB", opens()))
        resume {
            assertEquals(a, started())
            has(2)
            watched(10, stalls = 6, on = source("SiteB", b), elsewhere = "$key:1:2")
        }
        assertEquals(b, memory.lastPlayed("$key:1:2")!!.url)
        assertEquals(a, memory.lastPlayed(key)!!.url)
    }

    // ---------- 28 Aralık: the page's speed and its keys ----------

    private fun kept(site: String, address: String) = MediaStream(site, "$site - 1080p", "Deneme Filmi dublaj", address, emptyMap(), emptyList())

    /** SiteA and SiteC have answered in two seconds until now, both with dubbed copies. */
    private fun known() {
        repeat(SourceMemory.ANSWER_SEARCHES) { memory.answered("tt1$it", setOf("SiteA", "SiteC")) }
        repeat(4) { memory.addonsAnswered(mapOf("SiteA" to Triple(2_000L, 3, true), "SiteC" to Triple(2_000L, 1, true))) }
        // The page's clock starts again with each test; so does what is counted by it.
        LeXiaNuvio.pauseSearches(app, true)
        LeXiaNuvio.pauseSearches(app, false)
    }

    private fun Page.sinceTheFirst() = android.os.SystemClock.uptimeMillis() - its<Long>("firstAt")

    /** An add-on that finds nothing never says so: the film stood seven seconds more for it. */
    @Test fun anAddonThatFindsNothingIsNotWaitedForLong() {
        known()
        val a = opens()
        search(source("SiteA", a))
        resume {
            assertEquals(a, started(pace = 2))
            assertTrue("${sinceTheFirst()} ms", sinceTheFirst() <= 3_200)
        }
    }

    /** Türkçe dublaj first: with only the original there, a dubbed copy that is a little late is still waited for. */
    @Test fun aLateDubbedCopyIsStillWaitedFor() {
        known()
        val c = opens()
        val original = source("SiteA", opens(), sound = "altyazılı")
        search(original)
        resume {
            has(1)
            staysPut(4_000 - sinceTheFirst(), pace = 2)
            search(original, source("SiteC", c))
            assertEquals(c, started(pace = 2))
        }
    }

    /** The better of the two refuses, the other is slow: not the one that refused. */
    @Test fun theOneThatRefusedDoesNotWinTheRace() {
        repeat(3) { memory.played("SiteA") }
        val b = opens(afterMs = 4_000)
        search(source("SiteA", gone()), source("SiteB", b), over = true)
        resume { assertEquals(b, started(pace = 1)) }
    }

    /** The same on a TV whose page falls behind: both questions are over before its own clock says so. */
    @Test fun norWhenThePageIsBusy() {
        repeat(3) { memory.played("SiteA") }
        val b = opens(afterMs = 9_000)
        search(source("SiteA", gone()), source("SiteB", b), over = true)
        resume {
            val end = System.currentTimeMillis() + 10_000
            while (!its<Boolean>("racing")) { assertTrue(System.currentTimeMillis() < end); staysPut(50) }
            Thread.sleep(4_000)
            assertEquals(b, started())
        }
    }

    /** "Devam et" with a quick, proven site at hand: both were opened, one player on the other. */
    @Test fun devamEtOpensOnePlayer() {
        val a = opens()
        repeat(3) { memory.played("SiteB") }
        memory.started("SiteB", 1_000)
        left("SiteA", a)
        memory.keep(key, listOf(kept("SiteB", opens())))
        resume {
            assertEquals(a, started())
            has(1)
            staysPut(8_000)
        }
    }

    /** Its source would not open and the others take their time: the film still starts by itself. */
    @Test fun whatComesLateStillStarts() {
        val b = opens()
        left("SiteA", opens())
        resume {
            started()
            wouldNotOpen()
            staysPut(20_000)
            assertNull("not a dark page all this while", its<View?>("curtain"))
            search(source("SiteB", b))
            assertEquals(b, started())
        }
    }

    @Test fun louderIsNoChoosing() {
        val a = opens()
        search(source("SiteA", a))
        resume {
            has(1)
            press(KeyEvent.KEYCODE_VOLUME_UP)
            press(KeyEvent.KEYCODE_VOLUME_MUTE)
            assertEquals(a, started())
        }
    }

    /** "En hızlı kaynak seçiliyor…": a key still means the viewer chooses. */
    @Test fun aKeyEndsTheRace() {
        search(source("SiteA", opens(afterMs = 1_500)), source("SiteB", opens(afterMs = 1_500)), over = true)
        resume {
            comesToSay("En hızlı kaynak seçiliyor…")
            press(KeyEvent.KEYCODE_DPAD_DOWN)
            staysPut(4_000, pace = 1)
            assertTrue(says("Bir kaynak seç"))
        }
    }

    /** Looked for again after nothing opened: really asked again, and what would not open does not start again. */
    @Test fun lookedForAgainIsAskedAgain() {
        val a = opens()
        val b = opens()
        search(source("SiteA", a), over = true)
        resume {
            assertEquals(a, started())
            newSearch()
            search(source("SiteA", a), source("SiteB", b), over = true)
            wouldNotOpen()
            assertEquals(b, started())
        }
        assertEquals(listOf(false, true), anew.toList())
    }

    /** The only one found would not open while the search still ran: looked for again as well, once it is over. */
    @Test fun whatWouldNotOpenBeforeTheSearchEndedIsLookedForAgain() {
        val a = opens()
        val b = opens()
        val first = found
        search(source("SiteA", a))
        resume {
            assertEquals(a, started())
            wouldNotOpen()
            newSearch()
            search(source("SiteA", a), source("SiteB", b), over = true)
            check(first.tryEmit(null))
            assertEquals(b, started())
        }
        assertEquals(listOf(false, true), anew.toList())
    }

    private fun age(minutes: Int) = File(app.cacheDir, "sources").listFiles()!!.maxBy { it.lastModified() }.let { f ->
        val o = JSONObject(f.readText())
        val at = System.currentTimeMillis() - minutes * min
        val all = o.getJSONArray("streams")
        for (i in 0 until all.length()) all.getJSONObject(i).put("at", at)
        f.writeText(o.put("at", at).toString())
    }

    /** Kept three hours, whatever is written of the others meanwhile. */
    @Test fun anOldAddressDoesNotBecomeNew() {
        memory.keep(key, listOf(kept("SiteA", "http://x/1"), kept("SiteB", "http://x/2"), kept("SiteC", "http://x/3")))
        age(170)
        memory.drop(key, "http://x/1")
        memory.keep(key, listOf(kept("SiteB", "http://x/2"), kept("SiteC", "http://x/3"), kept("SiteD", "http://x/4")), old = setOf("http://x/2"))
        assertEquals(3, memory.kept(key).size)
        val f = File(app.cacheDir, "sources").listFiles()!!.maxBy { it.lastModified() }
        val all = JSONObject(f.readText()).getJSONArray("streams")
        val ages = (0 until all.length()).map { (System.currentTimeMillis() - all.getJSONObject(it).getLong("at")) / min }
        assertEquals(listOf(170L, 0L, 0L), ages)
        // Kept by the LeXia before: as old as its file.
        f.writeText(JSONObject().put("at", System.currentTimeMillis() - 181 * min).put("streams", all).toString())
        assertEquals(0, memory.kept(key).size)
    }

    /** The site answered with a new address: the old one is gone, from the list and from what is kept. */
    @Test fun aNewAddressTakesTheOldOnesPlace() {
        Prefs(app).playAutoSource = false
        val fresh = opens()
        memory.keep(key, listOf(kept("SiteA", opens()), kept("SiteB", "http://127.0.0.1:9/b.mp4")))
        search(source("SiteA", fresh), over = true)
        resume {
            comesToSay("Bir kaynak seç")
            val urls = its<List<MediaStream>>("streams").map { it.url }
            assertEquals(setOf(fresh, "http://127.0.0.1:9/b.mp4"), urls.toSet())
            settle()
            assertEquals(urls.toSet(), memory.kept(key).map { it.url }.toSet())
        }
    }

    // ---------- The source changed inside the player (28 Aralık) ----------

    private fun told(on: Stream, elsewhere: String? = null) = LeXiaLeft(
        url = on.url!!, name = on.name.orEmpty(), addonName = on.addonName, headers = emptyMap(), changed = true, elsewhere = elsewhere,
        playedMs = 0, stalls = 0, stallMs = 0, silent = false
    )

    /** The player comes back with [result]; what it says of the source it was on is in [extra]. */
    private fun Page.back(result: Int, extra: Intent.() -> Unit = {}) {
        MediaSourcePickerActivity::class.java.getDeclaredMethod("onActivityResult", Int::class.java, Int::class.java, Intent::class.java)
            .apply { isAccessible = true }.invoke(activity, 41, result, Intent().putExtra(LeXiaPlayerActivity.RESULT_START_MS, 1_200L).apply(extra))
        settle()
    }

    private fun Intent.on(s: Stream, at: String? = null) = putExtra("lexia.player.onUrl", s.url).putExtra("lexia.player.onName", s.name)
        .putExtra("lexia.player.onAddon", s.addonName).apply { at?.let { putExtra("lexia.player.at", it) } }

    private fun Intent.refused() = putExtra(LeXiaPlayerActivity.RESULT_REASON, "HTTP 403 [ERROR_CODE_IO_BAD_HTTP_STATUS]")

    /** SiteA opens and plays for five minutes; then [test]: the player is on SiteB. */
    private fun changed(test: Page.(Stream, Stream) -> Unit) {
        val a = source("SiteA", opens()); val b = source("SiteB", opens())
        left("SiteA", a.url!!); search(a, b, over = true)
        resume {
            assertEquals(a.url, started()); has(2)
            LeXiaPlayerActivity.progress!!.save(key, place + 5 * min, 120 * min, 0L)
            test(a, b)
        }
    }

    private fun choices() = app.getSharedPreferences("media_source_picker", 0).all.values.map { "$it" }

    /** The next episode went back to the site that had been left. */
    @Test fun theNextEpisodeStaysWithTheSourceThatPlays() = changed { _, b ->
        LeXiaPlayerActivity.progress!!.plays(told(b))
        back(LeXiaPlayerActivity.RESULT_NEXT)
        assertTrue("${choices()}", choices().any { "siteb|1080" in it })
        assertTrue("${choices()}", choices().none { "sitea|1080" in it })
    }

    @Test fun theNextEpisodeInThePlayerStaysWithItToo() = changed { _, b ->
        LeXiaPlayerActivity.progress!!.plays(told(b))
        settle()
        val rows = com.nuvio.tv.LeXiaSources.read!!(listOf("SiteA", "SiteB").map { com.nuvio.tv.LeXiaSources.Given(it, "$it - 1080p", "Deneme Filmi dublaj", "http://x/$it", "", 0L) })
        assertEquals(1, rows.first().at)
    }

    @Test fun aSubtitleTimingIsKeptForTheSiteItWasSetOn() {
        repeat(2) { n ->
            newSearch()
            changed { _, b ->
                LeXiaPlayerActivity.progress!!.plays(told(b))
                back(Activity.RESULT_CANCELED) { on(b).putExtra(LeXiaPlayerActivity.RESULT_SUB_DELAY, 3_000 + n) }
            }
        }
        assertEquals(0, memory.usualSubtitleDelay("SiteA"))
        assertTrue("${memory.usualSubtitleDelay("SiteB")}", memory.usualSubtitleDelay("SiteB") in 3_000..3_001)
    }

    /** SiteB would not open, and SiteA, which had played, was put away for it; SiteB was opened again by itself. */
    @Test fun theOneThatFailedIsTheOneLeft() = changed { a, b ->
        back(LeXiaPlayerActivity.RESULT_FAILED) { on(b).refused() }
        assertEquals(setOf(b.url), its<Map<String, String>>("failed").keys)
        assertEquals(setOf("siteb"), its<Set<String>>("failedSites"))
        assertEquals("what had played goes on", a.url, started())
    }

    /** The player had fetched SiteA's link anew before it gave up: the old one is not opened again for it. */
    @Test fun aRenewedLinkIsTheSameSource() = changed { a, b ->
        back(LeXiaPlayerActivity.RESULT_FAILED) { on(source("SiteA", "http://x/anew.mp4")).refused() }
        assertEquals(setOf(a.url), its<Map<String, String>>("failed").keys)
        assertEquals(b.url, started())
    }

    /** The player had left SiteA for SiteB because it broke: it is not gone back to. */
    @Test fun whatBrokeInTheMiddleIsNotTriedAgain() = changed { a, b ->
        LeXiaRescue.report!!(LeXiaRescue.Option(a.url!!, emptyMap(), a.name!!, a.addonName, ""), false, LeXiaRescue.REASON_LEFT, 0L)
        settle()
        assertEquals(setOf(a.url), its<Map<String, String>>("failed").keys)
        assertEquals("it had played: nothing against the site", emptySet<String>(), its<Set<String>>("failedSites"))
        back(LeXiaPlayerActivity.RESULT_FAILED) { on(b).refused() }
        assertEquals(setOf(a.url, b.url), its<Map<String, String>>("failed").keys)
    }

    // ---------- The next episode, gone on to inside the player (28 Aralık) ----------

    private val shows = (1..3).map { MediaEpisode("$key:1:$it", "Bölüm $it", 1, it, released = "2024-01-0$it", runtime = 45) }

    /** The first episode opens from SiteA; the second one's only source, [Page] in hand, is SiteC. */
    private fun series(test: Page.(Stream, Stream) -> Unit) {
        val a = source("SiteA", opens()); val c = source("SiteC", opens())
        memory.keep("$key:1:2", listOf(kept("SiteC", c.url!!)))
        search(a, over = true)
        val show = Pick(
            title = "Deneme Dizisi", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
            imdb = 7.0, year = "2024", genres = listOf("Dram"), runtime = 45, kind = "tv", id = film.id, imdbId = key
        )
        resume(show, { page ->
            MediaSourcePickerActivity::class.java.getDeclaredField("episodes").apply { isAccessible = true }.set(page, shows)
        }) {
            val load = MediaSourcePickerActivity::class.java.declaredMethods.first { it.name == "loadEpisodeStreams" }.apply { isAccessible = true }
            load.invoke(activity, 0, load.parameterTypes[1].enumConstants.first { "$it" == "BEST" })
            assertEquals(a.url, started())
            LeXiaPlayerActivity.progress!!.save("$key:1:1", 44 * min, 45 * min, 0L)
            test(a, c)
        }
    }

    /** The first episode's sources were offered for the second one: another episode would have gone on under its name. */
    @Test fun theRescueKnowsWhichEpisodePlays() = series { a, c ->
        val answer = java.util.concurrent.atomic.AtomicReference<List<String>?>()
        fun ask(at: String): List<String> {
            answer.set(null)
            LeXiaRescue.at = at
            Thread { answer.set(LeXiaRescue.options!!("http://x/now", emptySet()).map { it.url }) }.start()
            val end = System.currentTimeMillis() + 10_000
            while (answer.get() == null && System.currentTimeMillis() < end) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(20)); Thread.sleep(10) }
            return answer.get()!!
        }
        assertEquals(listOf(a.url), ask("1:1"))
        assertEquals(listOf(c.url), ask("1:2"))
        assertEquals("nothing known of it: nothing is offered", emptyList<String>(), ask("1:3"))
    }

    /** The second episode would not open, and the page opened the first one again. */
    @Test fun anEpisodeThatWouldNotOpenIsTheOneTriedAgain() = series { a, c ->
        newSearch(); search(over = true)
        val dead = source("SiteD", "http://127.0.0.1:9/d.mp4")
        back(LeXiaPlayerActivity.RESULT_FAILED) { on(dead, at = "$key:1:2").refused() }
        assertEquals("$key:1:2", its<String>("mediaKey"))
        assertEquals(c.url, started())
        assertTrue("${its<Map<String, String>>("failed")}", a.url !in its<Map<String, String>>("failed"))
    }

    /** Watched on to the end of the second one: the list opens on the third, not on the second again. */
    @Test fun theListOpensAfterTheEpisodeWatchedLast() = series { _, c ->
        LeXiaPlayerActivity.progress!!.plays(told(c, elsewhere = "$key:1:2"))
        LeXiaPlayerActivity.progress!!.finished("$key:1:2")
        back(Activity.RESULT_OK) { on(c, at = "$key:1:2") }
        assertTrue("${choices()}", choices().any { "$key:1:3" in it })
    }
}
