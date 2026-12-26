package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import com.nuvio.tv.LeXiaPlayerActivity
import com.nuvio.tv.LeXiaRescue
import com.nuvio.tv.data.repository.LeXiaLeft
import com.nuvio.tv.data.repository.LeXiaProgress
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The internet goes while a film plays, and comes back (25 Aralık): the player said "gelince film sürecek", and
 * nothing went on. The real player, its film from a real server whose line is cut and mended.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class LineBackTest {
    private val place = 20 * 60_000L
    private val line = PlayerStage.Line()
    private lateinit var st: PlayerStage

    /** LeXia's record of the film, as the source page keeps it: left at [place]. */
    private class Kept(var at: Long) : LeXiaProgress {
        override fun positionMs(key: String) = at
        override fun durationMs(key: String) = 45 * 60_000L
        override fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long): Boolean {
            if (positionMs >= 5_000L || at <= 60_000L) at = positionMs
            return false
        }
        override fun finished(key: String) = Unit
        override fun left(now: LeXiaLeft) = Unit
    }

    private fun play(byHand: Boolean = false) {
        // Half a minute from the place is there; the rest is still at the server.
        line.kept = 648_000..1_400_000
        LeXiaPlayerActivity.progress = Kept(place)
        st = PlayerStage(
            Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), film = File(javaClass.getResource("/oynatma/uzun.mkv")!!.toURI()), line = line
        ) { if (byHand) putExtra(LeXiaPlayerActivity.EXTRA_RESCUE, LeXiaPlayerActivity.RESCUE_MANUAL) }
        assertTrue("the film never played", st.plays())
        val at = st.exo!!.currentPosition
        assertTrue("it began at $at", at in place - 10_000..place + 10_000)
    }

    @After fun close() {
        LeXiaRescue.options = null
        LeXiaRescue.report = null
        if (::st.isInitialized) st.close()
        LeXiaPlayerActivity.progress = null
    }

    /** The line is gone until the player gives up and says so. */
    private fun cut(wifi: Boolean) {
        line.cut()
        if (!wifi) st.internet(on = false)
        val said = st.until(20_000) { st.now.error != null }
        // It is not the player's fault: the other engine would not reach the source either, and says no error.
        assertEquals("the engine it went over to", com.nuvio.tv.data.local.InternalPlayerEngine.EXOPLAYER, st.now.internalPlayerEngine)
        assertTrue("the player never said it", said)
    }

    private fun back() {
        line.kept = IntRange.EMPTY
        line.mend()
        st.internet(on = true)
    }

    private fun goesOn() {
        assertTrue("still: ${st.now.error}, loading ${st.now.isBuffering}", st.plays())
        val at = st.exo!!.currentPosition
        assertTrue("it went on from $at", at in place - 10_000..place + 60_000)
        assertFalse(st.page.isFinishing)
    }

    @Test fun theFilmGoesOnWhenTheInternetIsBack() {
        play()
        cut(wifi = false)
        // (The card gives a quick rescue a moment of real time first.)
        assertTrue("no card came", st.until(6_000) { st.texts().any { it.first == "Başka kaynak" } })
        assertTrue("${st.texts().map { it.first }}", st.texts().any { it.first == "İnternet bağlantısı yok" })
        assertFalse("${st.texts().map { it.first }}", st.texts().any { "Bu kaynak" in it.first })
        back()
        goesOn()
    }

    /** The modem has no internet but the TV still has its Wi-Fi: Android sees nothing. A source chosen by hand too. */
    @Test fun aSourceChosenByHandGoesOnToo() {
        play(byHand = true)
        cut(wifi = true)
        st.step(20_000)
        back()
        goesOn()
    }
}
