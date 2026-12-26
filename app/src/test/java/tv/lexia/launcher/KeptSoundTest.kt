package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaSoundNow
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.ui.screens.player.PlayerEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * "Ses gecikmesi" and "Sesi yükselt" were gone with the film they were set in (26 Aralık): the lips put right,
 * the film closed, and out of time again the next evening. The real player, its record played by the test.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class KeptSoundTest {
    private lateinit var st: PlayerStage

    /** The record of a film whose lips are late on the site of [late] only. */
    private class Kept(val late: Int, val louder: Int) : LeXiaProgress {
        @Volatile var kept = listOf<Triple<String, Int?, Int?>>()
        override fun positionMs(key: String) = 0L
        override fun durationMs(key: String) = 0L
        override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long) = false
        override fun finished(key: String) = Unit
        override fun soundDelayMs(url: String) = if (url.endsWith("/film.mkv")) late else 0
        override fun louderDb() = louder
        override fun keepSound(url: String, delayMs: Int?, louderDb: Int?) { kept = kept + Triple(url.substringAfterLast('/'), delayMs, louderDb) }
    }

    private fun play(record: Kept) {
        LeXiaPlayerActivity.progress = record
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), film = File(javaClass.getResource("/oynatma/uzun.mkv")!!.toURI()))
        assertTrue("the film never played", st.plays())
    }

    @After fun close() {
        if (::st.isInitialized) st.close()
        LeXiaPlayerActivity.progress = null
    }

    @Test fun theFilmSoundsAsItWasLeft() {
        play(Kept(late = 75, louder = 6))
        assertEquals(75, st.now.audioDelayMs)
        assertEquals(6, st.now.audioAmplificationDb)
        // A stereo sound, so that it is worked on here.
        st.event(PlayerEvent.OnSelectAudioTrack(1))
        assertTrue("not heard: ${st.soundWork()}", st.until(8000) { st.soundWork().any { "Loudness" in it } })
        // Another site's copy has its lips elsewhere; how loud the film is, is the viewer's.
        st.event(PlayerEvent.OnSourceStreamSelected(st.source("Baska")))
        assertTrue("${st.now.audioDelayMs}", st.until(15_000) { st.now.currentStreamName == "Baska" && st.now.isPlaying && !st.now.isBuffering })
        assertEquals(0, st.now.audioDelayMs)
        assertEquals(6, st.now.audioAmplificationDb)
    }

    @Test fun whatTheViewerSetsIsKept() {
        val record = Kept(late = 0, louder = 0)
        play(record)
        assertEquals(0, st.now.audioDelayMs)
        assertEquals(0, st.now.audioAmplificationDb)
        for (ms in listOf(25, 50, 75)) LeXiaSoundNow.delay(ms) { st.event(it) }
        assertTrue("${record.kept}", st.until(4000) { record.kept.isNotEmpty() })
        // Once, as it rested.
        assertEquals(listOf(Triple("film.mkv", 75, null)), record.kept)
        // Left at once after a change: kept all the same.
        LeXiaSoundNow.louder(st.page, 4) { st.event(it) }
        st.away()
        assertEquals(Triple("film.mkv", null, 4), record.kept.last())
        st.back()
    }
}
