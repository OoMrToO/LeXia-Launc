package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaEndMemory
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.domain.model.Video
import com.nuvio.tv.ui.screens.player.PostPlayMode
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** "Öğrenen jenerik" in the real player: what it learns from, where it puts the credits, and when it lets go of them. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LearnedEndTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private lateinit var st: PlayerStage
    private val length = 60 * 60_000L
    private val season = "tt0000001:2"

    @After fun close() { if (::st.isInitialized) st.close() }

    private fun open() { st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), series = true) }
    private fun kept() = LeXiaEndMemory.samples(app, season).map { it.episode to it.left }
    private fun marks(): List<SkipInterval> {
        val c = PlayerStage::class.java.getDeclaredMethod("getController").apply { isAccessible = true }.invoke(st)
        @Suppress("UNCHECKED_CAST")
        return c.javaClass.methods.first { it.name.startsWith("getSkipIntervals") }.invoke(c) as List<SkipInterval>
    }
    private fun card(left: Long, up: Boolean, closed: Boolean = false) {
        st.time(length - left, length)
        st.playing { it.copy(postPlayMode = if (up) NEXT else null, postPlayDismissedForCurrentEpisode = closed) }
    }

    @Test fun goingOnByHandTeachesTheCardComingByItselfDoesNot() {
        open()
        st.step(3_000) { card(180_000, up = false) }
        // The card came by itself, 97 % in.
        st.step(300) { card(100_000, up = true) }
        assertEquals(emptyList<Pair<Int, Long>>(), kept())
        st.step(300) { card(170_000, up = false) }
        assertTrue("${kept()}", st.until(5_000, { card(170_000, up = true) }) { kept().isNotEmpty() })
        assertEquals(listOf(5 to 170_000L), kept())
    }

    @Test fun theCreditsStandWhereTwoEpisodesAgreeAndGoWhenTheCardIsSentAway() {
        LeXiaEndMemory.learn(app, season, LeXiaEndMemory.Sample(3, 175_000))
        LeXiaEndMemory.learn(app, season, LeXiaEndMemory.Sample(4, 170_000))
        Thread.sleep(200)
        open()
        assertTrue("${marks()}", st.until(10_000, { card(600_000, up = false) }) { marks().any { it.provider == LeXiaEndMemory.PROVIDER } })
        assertEquals((length - 170_000) / 1000.0, marks().single().startTime, 0.01)
        st.step(300) { card(169_000, up = true) }
        assertTrue("still there", marks().isNotEmpty())
        assertTrue("${kept()}", st.until(5_000, { card(165_000, up = false, closed = true) }) { kept().isEmpty() })
        assertEquals(emptyList<SkipInterval>(), marks())
    }

    private companion object {
        val NEXT = PostPlayMode.AutoPlay(com.nuvio.tv.ui.screens.player.NextEpisodeInfo(
            videoId = "tt0000001:2:6", season = 2, episode = 6, title = "Son", thumbnail = null, overview = null, released = null, hasAired = true, unairedMessage = null))
    }
}
