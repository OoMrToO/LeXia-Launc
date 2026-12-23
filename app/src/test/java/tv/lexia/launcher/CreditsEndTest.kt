package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaCredits
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/**
 * What counts as watched to the end (kullanıcı, 23 Aralık): the real credits when the player knows them, a short tail
 * when it does not. Driven through the player's own keeping of places, which calls 90 % the end.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class CreditsEndTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val store get() = MediaPlaybackStore(app)
    private val min = 60_000L

    @After fun close() = PlayerStores.forget()

    private fun credits(from: Double, to: Double, type: String = "outro") = SkipInterval(from * 60, to * 60, type, "introdb")

    @Test fun theCreditsAreTheLastOnesAndOnlyWhenTheyCanBe() {
        val episode = 140 * min
        assertEquals(137 * min, LeXiaCredits.startMs(listOf(credits(0.0, 1.0, "intro"), credits(137.0, 140.0)), episode))
        assertEquals(104 * min, LeXiaCredits.startMs(listOf(credits(104.0, 119.0, "movie-credits")), 120 * min))
        // None known, of a longer cut, far too early, or the story goes on after them.
        assertEquals(0L, LeXiaCredits.startMs(emptyList(), episode))
        assertEquals(0L, LeXiaCredits.startMs(listOf(credits(141.0, 143.0)), episode))
        assertEquals(0L, LeXiaCredits.startMs(listOf(credits(60.0, 61.0)), episode))
        assertEquals(0L, LeXiaCredits.startMs(listOf(credits(110.0, 112.0)), episode))
        assertEquals(0L, LeXiaCredits.startMs(listOf(credits(137.0, 140.0)), 0L))
    }

    @Test fun aLongEpisodeIsNotOverElevenMinutesBeforeItsEnd() {
        assertFalse(store.save("tt9001:1:1", 130 * min, 140 * min))
        assertEquals(130 * min, store.resumePositionMs("tt9001:1:1"))
        assertFalse(store.atEnd("tt9001:1:1"))
        assertTrue(store.save("tt9001:1:1", 136 * min + 1, 140 * min))
        // As before for a short one, and a film's long roll of credits.
        assertFalse(store.save("tt9001:1:2", 41 * min, 45 * min))
        assertTrue(store.save("tt9001:1:2", 42 * min, 45 * min))
        assertFalse(store.save("tt9002", 169 * min, 180 * min))
        assertTrue(store.save("tt9002", 171 * min, 180 * min))
        // Known credits count, sooner or later than that.
        assertFalse(store.save("tt9003", 103 * min, 120 * min, 104 * min))
        assertTrue(store.save("tt9003", 104 * min, 120 * min, 104 * min))
        assertFalse(store.save("tt9001:1:3", 43 * min, 45 * min, 44 * min))
        assertTrue(store.save("tt9001:1:3", 44 * min, 45 * min, 44 * min))
    }

    /** Left in the last scenes, on every page: the film goes on from there, it was not watched. */
    @Test fun thePagesSayTheSame() {
        val film = Pick(title = "Uzun Film", meta = "", overview = "", backdrop = "/jenerik.jpg", reason = "", trailer = "", logo = "", imdb = 0.0,
            year = "2025", genres = emptyList(), runtime = 120, id = 9_004, imdbId = "tt9004")
        store.save("tt9004", 112 * min, 120 * min, 115 * min)
        store.saveLast(film.key, "tt9004")
        assertFalse(WatchMarks.of(store, film)!!.finished)
        assertEquals(WatchState.RESUMABLE, WatchState.of(store, null, film))
        // Not known where they start: its long roll of credits, as before (16 Aralık).
        store.save("tt9004", 109 * min, 120 * min)
        assertFalse(WatchMarks.of(store, film)!!.finished)
        store.save("tt9004", 110 * min + 1, 120 * min)
        assertTrue(WatchMarks.of(store, film)!!.finished)
    }

    private class Kept(val store: MediaPlaybackStore) : LeXiaProgress {
        val over = ArrayList<String>()
        override fun positionMs(key: String) = store.resumePositionMs(key)
        override fun durationMs(key: String) = store.durationMs(key)
        override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long): Boolean =
            store.save(key, positionMs, durationMs, creditsMs).also { if (it) finished(key) }
        override fun finished(key: String) { over.add(key); store.finish(key) }
    }

    private fun player(kept: LeXiaProgress): PlayerViewModel = LeXiaNuvio.playerViewModel(app, mapOf(
        "streamUrl" to "http://127.0.0.1:9/bolum.mkv", "title" to "Dizi", "contentName" to "Dizi", "contentId" to "tt9005",
        "contentType" to "series", "videoId" to "tt9005:1:1", "season" to "1", "episode" to "1"), kept)

    private fun PlayerViewModel.at(minute: Long, of: Long) {
        saveExternalPlayerProgress(minute * min, of * min)
        shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
    }

    private fun PlayerViewModel.knows(vararg skips: SkipInterval) {
        val controller = PlayerViewModel::class.java.methods.first { it.name.startsWith("getController") }.invoke(this)!!
        controller.javaClass.methods.first { it.name.startsWith("setSkipIntervals") }.invoke(controller, skips.toList())
    }

    @Test fun thePlayerKeepsThePlaceUntilTheEpisodeIsOver() {
        val kept = Kept(store)
        val vm = player(kept)
        vm.at(100, 140)
        vm.at(127, 140)
        assertEquals("90 % is not the end", 127 * min, store.resumePositionMs("tt9005:1:1"))
        vm.at(133, 140)
        assertEquals("and it is kept on from there", 133 * min, store.resumePositionMs("tt9005:1:1"))
        assertEquals(emptyList<String>(), kept.over)
        vm.at(137, 140)
        vm.at(138, 140)
        assertEquals("over once", listOf("tt9005:1:1"), kept.over)
        assertEquals(0L, store.resumePositionMs("tt9005:1:1"))
        runCatching { vm.exoPlayer?.release() }
    }

    @Test fun thePlayerGoesByTheCreditsItKnows() {
        val kept = Kept(store)
        val vm = player(kept)
        vm.knows(credits(117.0, 128.0))
        vm.at(116, 128)
        assertEquals(emptyList<String>(), kept.over)
        assertEquals(117 * min, store.creditsMs("tt9005:1:1"))
        // Before 90 % already, once however long they roll, and no place is kept in them.
        vm.at(117, 128)
        vm.at(118, 128)
        vm.at(127, 128)
        assertEquals(listOf("tt9005:1:1"), kept.over)
        assertEquals(0L, store.resumePositionMs("tt9005:1:1"))
        runCatching { vm.exoPlayer?.release() }
    }

    /** The very end, whatever the lengths say. */
    @Test fun theEndIsTheEnd() {
        val kept = Kept(store)
        val vm = player(kept)
        vm.at(140, 140)
        assertEquals(listOf("tt9005:1:1"), kept.over)
        runCatching { vm.exoPlayer?.release() }
    }
}
