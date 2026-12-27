package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Bundle
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.data.repository.LeXiaProgress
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
import org.robolectric.shadows.ShadowDialog
import java.time.Duration

/**
 * Kullanıcı, 23 Aralık: "hafıza olaylarını kontrol et, izlediklerimizi düzgün şekillerde hafızaya alıyor mu".
 * The records driven as the TV drives them: by the player through the source page, and by hand on the pages.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class WatchMemoryTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = MediaPlaybackStore(app)
    private val history get() = WatchHistory(app)
    private val min = 60_000L
    private val number = ++count

    private companion object { var count = 0 }

    private val series = Pick(
        title = "Deneme Dizisi", meta = "", overview = "Bir dizi.", backdrop = "/dizi$number.jpg", reason = "", trailer = "", logo = "",
        imdb = 8.0, year = "2024", genres = listOf("Dram"), runtime = 45, kind = "tv", id = 770_000 + number, imdbId = "tt77$number"
    )
    private val film = Pick(
        title = "Deneme Filmi", meta = "", overview = "Bir film.", backdrop = "/film$number.jpg", reason = "", trailer = "", logo = "",
        imdb = 8.0, year = "2024", genres = listOf("Dram"), runtime = 120, id = 780_000 + number, imdbId = "tt78$number"
    )
    private val episodes = (1..8).map { MediaEpisode("tt77$number:1:$it", "Bölüm adı $it", 1, it, released = "2024-01-1$it", runtime = 45) }
    private fun ep(n: Int) = "tt77$number:1:$n"

    /** Frames come with the clock, or a page with an endless animation never opens. */
    @Before fun setUp() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After fun tearDown() {
        LeXiaPlayerActivity.progress = null
        DetailActivity.episodeSource = null
    }

    private fun idle(ms: Long = 50) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 8_000
        while (!ok()) {
            assertTrue(what, System.currentTimeMillis() < end)
            Thread.sleep(20)
            idle()
        }
    }

    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    /** Opens a page as the TV does, without Robolectric's own wait for the picture to rest (RaceToPlayerTest). */
    private fun <A : Activity> open(screen: Class<A>, intent: Intent, test: (A) -> Unit) {
        val page = Robolectric.buildActivity(screen, intent)
        page.create().start().postCreate(null).resume()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(page.get(), page.get().window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(page.get())
        idle(500)
        test(page.get())
        page.get().finish()
        page.pause().stop().destroy()
    }

    /** The source page with the player opened on [p] ([key]), and the record it handed to the player. */
    private fun playing(p: Pick, key: String, test: (MediaSourcePickerActivity, LeXiaProgress) -> Unit) {
        val intent = Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", p.toJson().toString())
        open(MediaSourcePickerActivity::class.java, intent) { a ->
            fun set(name: String, value: Any) =
                MediaSourcePickerActivity::class.java.getDeclaredField(name).apply { isAccessible = true }.set(a, value)
            if (p.isSeries) {
                set("episodes", episodes)
                set("episodeIndex", episodes.indexOfFirst { it.id == key })
            }
            set("mediaKey", key)
            // The player itself is not started: only what it is handed.
            val session = Class.forName(MediaSourcePickerActivity::class.java.name + "\$Session")
            val s = session.declaredConstructors.first { it.parameterCount == 5 }.apply { isAccessible = true }.newInstance(key, p,
                MediaStream("Site", "Site 1080p", "", "https://ornek.invalid/a.mp4", emptyMap(), emptyList()), store.resumePositionMs(key), store.isFinished(key))
            set("session", s)
            val record = MediaSourcePickerActivity::class.java.getDeclaredMethod("record", session).apply { isAccessible = true }.invoke(a, s)
            test(a, record as LeXiaProgress)
        }
    }

    private fun state(p: Pick) = WatchState.of(store, history.entries().firstOrNull { it.pick.key == p.key }, p)

    // ---------- What the player records ----------

    /** The next episode starts by itself; the viewer closes it a few seconds in. */
    @Test fun aNextEpisodeClosedAtOnceLeavesTheSeriesInYarimKalanlar() = playing(series, ep(5)) { _, record ->
        record.save(ep(5), 20 * min, 45 * min)
        record.save(ep(5), 44 * min, 45 * min)
        until("the finish is kept") { history.finishes().any { it.mediaKey == ep(5) } }
        record.save(ep(6), 9_000L, 45 * min)
        assertEquals("S1 · B6", WatchMarks.of(store, series)?.episode)
        assertEquals(WatchState.WATCHING, state(series))
    }

    /** As the TVs hold it from before: the last thing played is the episode seen for a moment. */
    @Test fun aRecordLeftOnAnEpisodeSeenForAMomentIsPutRight() {
        history.played(series)
        history.finished(series, ep(5))
        store.markFinished(ep(5))
        store.saveLast(series.key, ep(6))
        assertEquals("S1 · B6", WatchMarks.of(store, series)?.episode)
        assertEquals(WatchState.WATCHING, state(series))
        store.save(ep(6), 9_000L, 45 * min)
        assertEquals("S1 · B6", WatchMarks.of(store, series)?.episode)
    }

    @Test fun anotherEpisodeOpenedByMistakeDoesNotLoseThePlace() {
        playing(series, ep(3)) { _, record -> record.save(ep(3), 20 * min, 45 * min) }
        playing(series, ep(7)) { _, record -> record.save(ep(7), 12_000L, 45 * min) }
        assertEquals(ep(3), store.last(series.key))
        assertEquals("S1 · B3", WatchMarks.of(store, series)?.episode)
        // Watched on: that is where the series is now.
        playing(series, ep(7)) { _, record -> record.save(ep(7), 3 * min, 45 * min) }
        assertEquals(ep(7), store.last(series.key))
    }

    @Test fun aFilmStartedOverIsCountedAsWatchedToday() {
        store.save(film.imdbId, 60 * min, 120 * min)
        store.saveLast(film.key, film.imdbId)
        playing(film, film.imdbId) { a, record ->
            // Opened at the hour, taken back to the beginning and watched for twenty minutes.
            MediaSourcePickerActivity::class.java.getDeclaredField("session").apply { isAccessible = true }.get(a)!!.let { s ->
                s.javaClass.getDeclaredField("opened").apply { isAccessible = true }.set(s, System.currentTimeMillis() - 20 * min)
            }
            record.save(film.imdbId, 20 * min, 120 * min)
            until("İzlediklerim knows it") { history.entries().any { it.pick.key == film.key } }
        }
        assertEquals(20 * min, store.resumePositionMs(film.imdbId))
    }

    /** Android closed LeXia while the player was up and opens the player's page alone again. */
    @Test fun aPlayerWithNoRecordBehindItGoesBackToItsPage() {
        val intent = LeXiaPlayerActivity.intent(app, streamUrl = "https://ornek.invalid/a.mp4", title = film.title,
            contentId = film.imdbId, contentType = "movie", videoId = film.imdbId)
        LeXiaPlayerActivity.progress = null
        val page = Robolectric.buildActivity(LeXiaPlayerActivity::class.java, intent).create(Bundle()).get()
        assertTrue(page.isFinishing)
    }

    // ---------- By hand ----------

    private fun choose(row: String) {
        val dialog = ShadowDialog.getLatestDialog()!!
        val text = views(dialog.window!!.decorView).first { it is TextView && it.text.toString() == row }
        generateSequence(text) { it.parent as? View }.first { it.hasOnClickListeners() }.performClick()
        idle(500)
    }

    private fun hold(a: Activity, card: View) { card.performLongClick(); idle(300) }

    private fun history(tab: String, test: (WatchHistoryActivity) -> Unit) =
        open(WatchHistoryActivity::class.java, Intent(app, WatchHistoryActivity::class.java).putExtra("tab", tab)) { a ->
            until("the list comes") { cards(a).isNotEmpty() }
            test(a)
        }

    private fun cards(a: Activity) = views(a.window.decorView).filter { it.getTag(R.id.lexia_pick) is Pick && it.isLongClickable }

    @Test fun aFilmSaidWatchedByMistakeComesBackWhereItWas() {
        store.save(film.imdbId, 50 * min, 120 * min)
        store.saveLast(film.key, film.imdbId)
        history.played(film)
        history("left") { page -> hold(page, cards(page).single()); choose("İzlendi say") }
        assertEquals(WatchState.FINISHED, state(film))
        assertTrue(film.key in Prefs(app).watched)
        history("done") { page -> hold(page, cards(page).single()); choose("İzlendi işaretini geri al") }
        assertEquals(50 * min, store.resumePositionMs(film.imdbId))
        assertEquals(WatchState.RESUMABLE, state(film))
        assertFalse(film.key in Prefs(app).watched)
        // "Bu ay 1 film izledin" goes back too.
        assertEquals(0, history.finishes().count { it.key == film.key })
    }

    /** "İzledim" on the page of a film left half way: nothing is left to go on with. */
    @Test fun aFilmMarkedIzledimLeavesYarimKalanlar() {
        store.save(film.imdbId, 50 * min, 120 * min)
        store.saveLast(film.key, film.imdbId)
        history.played(film)
        val intent = Intent(app, DetailActivity::class.java).putExtra("film", film.toJson().toString()).putExtra("full", true)
        open(DetailActivity::class.java, intent) { page ->
            val press = { DetailActivity::class.java.getDeclaredMethod("toggleWatched").apply { isAccessible = true }.invoke(page); idle(200) }
            press()
            until("it is finished") { state(film) == WatchState.FINISHED }
            press()
            until("it is back") { state(film) == WatchState.RESUMABLE }
            assertEquals(50 * min, store.resumePositionMs(film.imdbId))
        }
    }

    private fun page(test: (DetailActivity) -> Unit) {
        DetailActivity.episodeSource = { episodes }
        val intent = Intent(app, DetailActivity::class.java).putExtra("film", series.toJson().toString()).putExtra("full", true)
        open(DetailActivity::class.java, intent) { a ->
            until("the episodes come") { a.window.decorView.findViewWithTag<View>("episode:${ep(4)}") != null }
            test(a)
        }
    }

    @Test fun episodesMarkedByHandMoveTheSeriesOn() {
        page { a ->
            hold(a, a.window.decorView.findViewWithTag("episode:${ep(4)}"))
            choose("1. sezonda buraya kadar izlendi")
        }
        assertEquals("S1 · B5", WatchMarks.of(store, series)?.episode)
        until("İzlediklerim knows the series") { history.entries().any { it.pick.key == series.key } }
        assertEquals(WatchState.WATCHING, state(series))
        // An earlier one marked later does not take the series back.
        page { a ->
            store.unmarkFinished(ep(2))
            hold(a, a.window.decorView.findViewWithTag("episode:${ep(2)}"))
            choose("İzlendi olarak işaretle")
        }
        assertEquals("S1 · B5", WatchMarks.of(store, series)?.episode)
    }

    @Test fun anEpisodeMarkedByMistakeLeavesNothingBehind() {
        page { a ->
            hold(a, a.window.decorView.findViewWithTag("episode:${ep(4)}"))
            choose("İzlendi olarak işaretle")
        }
        until("İzlediklerim knows the series") { history.entries().any { it.pick.key == series.key } }
        page { a ->
            hold(a, a.window.decorView.findViewWithTag("episode:${ep(4)}"))
            choose("İzlenmedi yap")
        }
        until("it is gone") { history.entries().none { it.pick.key == series.key } }
        assertEquals("", store.last(series.key))
        assertEquals(0, history.finishes().count { it.mediaKey == ep(4) })
        // Half way in the third, the fourth marked and taken back: the third is where it goes on.
        store.save(ep(3), 20 * min, 45 * min)
        store.saveLast(series.key, ep(3))
        history.played(series)
        for (row in listOf("İzlendi olarak işaretle", "İzlenmedi yap")) page { a ->
            hold(a, a.window.decorView.findViewWithTag("episode:${ep(4)}"))
            choose(row)
        }
        assertEquals("S1 · B3", WatchMarks.of(store, series)?.episode)
        assertTrue(history.entries().any { it.pick.key == series.key })
    }

    // ---------- What the pages make of it ----------

    /** One episode finished: the series is not "İzledin". */
    @Test fun aSeriesUnderWayIsNotAWatchedOne() {
        store.saveSeasons(series.key, mapOf(1 to 8))
        store.markFinished(ep(5))
        store.saveLast(series.key, ep(5))
        val home = Robolectric.buildActivity(MainActivity::class.java).get()
        fun field(name: String) = MainActivity::class.java.getDeclaredField(name).apply { isAccessible = true }
        field("ui").set(home, Ui(home))
        field("prefs").set(home, Prefs(home))
        field("allPicks").set(home, listOf(series, film))
        fun watched(): Set<*> {
            runCatching { MainActivity::class.java.getDeclaredMethod("refreshMarks").apply { isAccessible = true }.invoke(home) }
            return field("watchedNow").get(home) as Set<*>
        }
        assertFalse(series.key in watched())
        store.markFinished(ep(8))
        store.saveLast(series.key, ep(8))
        store.markFinished(film.imdbId)
        store.saveLast(film.key, film.imdbId)
        assertEquals(setOf(series.key, film.key), watched())
    }

    // ---------- "Diziyi bıraktım" ----------

    @Test fun aSeriesIsLetGoOfAndTakenUpInTheLibrary() {
        store.saveSeasons(series.key, mapOf(1 to 8))
        store.finish(ep(3)); store.saveLast(series.key, ep(3)); history.played(series)
        history("series") { page ->
            hold(page, cards(page).single()); choose("Diziyi bıraktım")
            assertTrue(store.isLeft(series.key))
            assertTrue(views(page.window.decorView).any { it is TextView && it.text.toString() == "Bıraktın" })
            hold(page, cards(page).single()); choose("Bırakmadım, izliyorum")
            assertFalse(store.isLeft(series.key))
        }
    }

    @Test fun theSeriesPageHasTheButtonOnceAnEpisodeWasOpened() {
        val intent = { p: Pick -> Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true) }
        fun button(page: Activity) = DetailActivity::class.java.getDeclaredField("leftBtn").apply { isAccessible = true }.get(page) as View
        fun words(v: View) = views(v).filterIsInstance<TextView>().map { it.text.toString() }
        open(DetailActivity::class.java, intent(series)) { page -> assertEquals(View.GONE, button(page).visibility) }
        store.finish(ep(3)); store.saveLast(series.key, ep(3))
        open(DetailActivity::class.java, intent(series)) { page ->
            assertEquals(View.VISIBLE, button(page).visibility)
            assertTrue("${words(button(page))}", "Diziyi bıraktım" in words(button(page)))
            button(page).performClick()
            assertTrue(store.isLeft(series.key) && "Bıraktın" in words(button(page)))
            button(page).performClick()
            assertFalse(store.isLeft(series.key))
        }
        // A film: only one left half way, with its own words (kullanıcı, 27 Aralık: "yarım bırakıp atmak istiyorum").
        open(DetailActivity::class.java, intent(film)) { page -> assertEquals("a film not begun", View.GONE, button(page).visibility) }
        store.save(film.imdbId, 50 * min, 120 * min); store.saveLast(film.key, film.imdbId)
        open(DetailActivity::class.java, intent(film)) { page ->
            assertEquals(View.VISIBLE, button(page).visibility)
            assertTrue("${words(button(page))}", Leave.LABEL in words(button(page)))
            button(page).performClick()
            assertTrue(store.isLeft(film.key) && "Bıraktın" in words(button(page)))
            button(page).performClick()
            assertFalse(store.isLeft(film.key))
        }
        store.finish(film.imdbId)
        open(DetailActivity::class.java, intent(film)) { page -> assertEquals("a film watched to its end", View.GONE, button(page).visibility) }
    }

    /** The player says "watched" from 90 % on; the page goes by what was kept. */
    @Test fun theLastScenesOfAFilmAreStillToWatch() = playing(film, film.imdbId) { page, record ->
        assertFalse(record.save(film.imdbId, 109 * min, 120 * min, 115 * min))
        assertEquals(109 * min, record.positionMs(film.imdbId))
        assertEquals(WatchState.RESUMABLE, state(film))
        assertTrue(record.save(film.imdbId, 115 * min, 120 * min, 115 * min))
        until("the finish is kept") { history.finishes().any { it.mediaKey == film.imdbId } }
        assertTrue(store.isFinished(film.imdbId))
    }
}
