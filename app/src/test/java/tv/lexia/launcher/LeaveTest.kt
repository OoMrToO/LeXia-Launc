package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.media.AudioManager
import android.os.Looper
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** 27 Aralık: "Beğenmedim, bırak", and the TV's mute key wherever a trailer plays. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LeaveTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val min = 60_000L

    private fun film() = Pick(title = "Sıkıcı Film", meta = "", overview = "", backdrop = "/a.jpg", reason = "", trailer = "", logo = "", imdb = 7.0,
        year = "2025", genres = listOf("Korku"), runtime = 100, kind = "movie", id = 990_001, imdbId = "tt990001", poster = "/b.jpg")

    @Test fun aFilmLeftIsOutOfEverything_andBackWithOnePress() {
        val p = film()
        val prefs = Prefs(app)
        val store = MediaPlaybackStore(app)
        val history = WatchHistory(app)
        store.save(p.imdbId, 40 * min, 100 * min)
        store.saveLastPlayed(p.key, p.imdbId, 40 * min)
        history.played(p)
        fun going() = history.going(store, prefs.contOff).map { it.first.key }
        assertEquals(listOf(p.key), going())
        prefs.liked = mapOf(p.key to p.genres)

        val back = Leave.go(prefs, store, p)
        assertEquals(emptyList<String>(), going())
        assertTrue(p.key in prefs.disliked)
        assertFalse(p.key in prefs.liked)
        assertEquals("the place is kept", 40 * min, store.resumePositionMs(p.imdbId))

        back()
        assertEquals(listOf(p.key), going())
        assertFalse(p.key in prefs.disliked)
        assertTrue(p.key in prefs.liked)

        // Watched again another day: it waits half way again.
        Leave.go(prefs, store, p)
        store.saveLastPlayed(p.key, p.imdbId, 45 * min)
        assertEquals(listOf(p.key), going())
    }

    // ---------- The TV's sound ----------

    private fun pass(ms: Long) { repeat((ms / 50).toInt()) { Thread.sleep(4); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50)) } }
    private fun key(code: Int) { TvSilence.key(KeyEvent(KeyEvent.ACTION_DOWN, code)); TvSilence.key(KeyEvent(KeyEvent.ACTION_UP, code)) }
    private val am get() = app.getSystemService(AudioManager::class.java)
    private fun told(action: String) = app.sendBroadcast(Intent(action).putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC))

    @Test fun theMuteKeyIsHeard_whateverTheTvTells() {
        var silent = false
        val ear: (Boolean) -> Unit = { silent = it }
        am.setStreamVolume(AudioManager.STREAM_MUSIC, 7, 0)
        TvSilence.follow(app, ear)
        pass(600); assertFalse(silent)
        // A TV that tells nobody: the key alone.
        key(KeyEvent.KEYCODE_VOLUME_MUTE); pass(1_200); assertTrue("the key alone", silent)
        key(KeyEvent.KEYCODE_VOLUME_MUTE); pass(1_200); assertFalse(silent)
        key(KeyEvent.KEYCODE_VOLUME_MUTE); key(KeyEvent.KEYCODE_VOLUME_MUTE); pass(1_200); assertFalse("twice", silent)
        key(KeyEvent.KEYCODE_VOLUME_MUTE); pass(1_200); assertTrue(silent)
        key(KeyEvent.KEYCODE_VOLUME_UP); pass(1_200); assertFalse("turned up", silent)
        // One that keeps the key to itself and only tells.
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE, 0)
        if (am.isStreamMute(AudioManager.STREAM_MUSIC)) {
            told("android.media.STREAM_MUTE_CHANGED_ACTION"); pass(1_200); assertTrue("told", silent)
            am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, 0)
            // Both the key and the word: counted once.
            key(KeyEvent.KEYCODE_VOLUME_MUTE); told("android.media.STREAM_MUTE_CHANGED_ACTION"); pass(1_200); assertFalse(silent)
        } else error("the test's TV cannot be muted")
        TvSilence.unfollow(ear)
        pass(61_000)
    }

    @Test fun aSilentTvGetsItsOwnVolumeKey() {
        val keys = SaverSoundKeys { true }
        assertFalse(keys.onKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_MUTE), null))
        assertFalse(keys.onKey(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP), null))
    }

    // ---------- The five forgotten ones (27 Aralık) ----------

    @Test fun theListOfWhatWasNotLiked() {
        val prefs = Prefs(app)
        val store = MediaPlaybackStore(app)
        val p = film()
        store.saveLastPlayed(p.key, p.imdbId, 40 * min)
        // Turned down before names were kept: one in Listem, one the catalogue knows, one nobody does.
        val listed = Pick.from(p.toJson().put("title", "Listedeki").put("backdrop", "/l.jpg").put("id", 990_002).put("imdb_id", "tt990002"))
        val asked = Pick.from(p.toJson().put("title", "Sorulan").put("backdrop", "/s.jpg").put("id", 990_003).put("imdb_id", "tt990003"))
        prefs.watchlist = listOf(listed)
        TitleIds.init(app)
        TitleIds.remember(asked)
        prefs.disliked = mapOf(listed.key to listOf("Dram"), asked.key to listOf("Dram"), "/yok.jpg" to listOf("Korku"))
        Leave.go(prefs, store, p)
        val asks = ArrayList<Int>()
        val all = Leave.all(app) { _, id -> asks += id; if (id == 990_003) "Sorulan" else null }
        assertEquals(listOf("Sıkıcı Film", "Adı bulunamadı  ·  Korku", "Sorulan", "Listedeki"), all.map { it.second })
        Leave.all(app) { _, id -> asks += id; null }
        assertEquals("asked once", listOf(990_003), asks)

        Leave.again(prefs, store, all[0].first)
        assertFalse(p.key in prefs.disliked)
        assertFalse("half way again", store.isLeft(p.key))
        assertEquals(3, Leave.all(app) { _, _ -> null }.size)
    }

    @Test fun thePlayKeyIsOurs_unlessAnotherAppsMusicPlays() {
        val play = KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_PLAY)
        assertTrue(PlayKey.mine(app, play, false))
        assertFalse(PlayKey.mine(app, KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_MEDIA_NEXT), false))
        shadowOf(am).setIsMusicActive(true)
        assertFalse("the music's", PlayKey.mine(app, play, false))
        assertTrue("LeXia's own trailer is what is heard", PlayKey.mine(app, play, true))
        shadowOf(am).setIsMusicActive(false)
    }

    @Test fun theHeadphonesGone_untilAKey() {
        Unplugged.init(app)
        var told = 0
        val ear = { told++; Unit }
        Unplugged.follow(ear)
        app.sendBroadcast(Intent(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
        shadowOf(Looper.getMainLooper()).idle()
        assertEquals(1, told)
        assertTrue(Unplugged.quiet)
        Unplugged.key(KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_DOWN))
        assertFalse(Unplugged.quiet)
        Unplugged.unfollow(ear)
    }
}
