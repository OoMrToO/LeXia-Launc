package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.graphics.Bitmap
import android.media.AudioManager
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.ui.screens.player.PlayerEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** The TV's sound off: Türkçe subtitle comes; on again: it goes (26 Aralık). The real player, the volume moved by the test. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class MuteSubtitleTest {
    private lateinit var st: PlayerStage
    private val turkish = Subtitle("1", "http://127.0.0.1:9/tr.srt", "tr", "Ek", null)
    private val english = Subtitle("2", "http://127.0.0.1:9/en.srt", "en", "Ek", null)

    /** The add-ons' own subtitles stay out: the build machine reaches the real ones when another test left them on. */
    private val source = com.nuvio.tv.LeXiaNuvio.subtitleSource

    private fun play(film: String) {
        com.nuvio.tv.LeXiaNuvio.subtitleSource = null
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), film = File(javaClass.getResource("/oynatma/$film")!!.toURI()))
        assertTrue("the film never played", st.plays())
    }

    private fun long() {
        play("uzun.mkv")
        // This TV says 0 from the first, as those whose volume is the sound system's: nothing is made of it.
        assertTrue("${on()}", st.until(15_000) { on() == "Türkçe Zorunlu" })
        volume(7)
    }

    @After fun close() {
        if (::st.isInitialized) { volume(7); st.close() }
        com.nuvio.tv.LeXiaNuvio.subtitleSource = source
    }

    private fun volume(to: Int) {
        val am = st.page.applicationContext.getSystemService(AudioManager::class.java)
        val was = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        am.setStreamVolume(AudioManager.STREAM_MUSIC, to, 0)
        // As Android tells it.
        st.page.sendBroadcast(Intent("android.media.VOLUME_CHANGED_ACTION").putExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC)
            .putExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", was).putExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", to))
        st.step(900)
    }

    /** What is on: the film's own by its name, an add-on's by its language. */
    private fun on() = st.now.selectedAddonSubtitle?.lang ?: st.now.subtitleTracks.getOrNull(st.now.selectedSubtitleTrackIndex)?.name

    /** The film has "Türkçe", "Türkçe Zorunlu" (its few foreign scenes) and "English" in it. */
    @Test fun itComesAndGoesWithTheSound() {
        long()
        assertEquals(listOf("Türkçe", "Türkçe Zorunlu", "English"), st.now.subtitleTracks.map { it.name })
        for (before in listOf(-1, 1)) {
            st.state { it.copy(selectedSubtitleTrackIndex = before) }; st.step(300)
            val was = on()
            repeat(2) {
                volume(0)
                assertTrue("${on()}", st.until(3000) { on() == "Türkçe" })
                // The film goes on with nothing over it.
                assertFalse(st.now.showSubtitleOverlay || st.now.showControls)
                assertTrue(st.now.isPlaying)
                volume(7)
                assertTrue("${on()}, was $was", st.until(3000) { on() == was })
                assertFalse(st.now.showSubtitleOverlay || st.now.showControls)
            }
        }
    }

    /** None in the film itself: an add-on's, found only after the sound was turned off. */
    @Test fun aSubtitleThatComesLaterIsPutOn() {
        play("betimleme.mkv")
        assertTrue("still looking for subtitles", st.until(15_000) { !st.now.isLoadingAddonSubtitles })
        assertEquals(emptyList<Any>(), st.now.subtitleTracks)
        volume(7)
        volume(0)
        assertNull(on())
        st.state { it.copy(addonSubtitles = listOf(english, turkish)) }
        assertTrue(st.until(3000) { on() == "tr" })
        volume(7)
        assertTrue("${on()}", st.until(3000) { on() == null })
    }

    /** What the viewer has on, or chooses meanwhile, is theirs. */
    @Test fun theViewersOwnChoiceStays() {
        long()
        st.state { it.copy(addonSubtitles = listOf(english, turkish)) }
        st.event(PlayerEvent.OnSelectAddonSubtitle(english)); st.step(300)
        volume(0)
        assertEquals("en", on())
        volume(7)
        assertEquals("en", on())
    }

    /** "Kapalı" chosen in the panel holds while there is sound, and again after. */
    @Test fun offInThePanelIsOffAgainAfter() {
        long()
        val panels = Class.forName("com.nuvio.tv.ui.screens.player.LeXiaPanels")
        val pin = Class.forName("com.nuvio.tv.ui.screens.player.SubtitlePin")
        panels.getDeclaredField("subtitlePin").apply { isAccessible = true }.set(
            panels.getDeclaredField("INSTANCE").get(null),
            pin.declaredConstructors.first { it.parameterCount == 2 }.apply { isAccessible = true }.newInstance("off", { st.event(PlayerEvent.OnDisableSubtitles) })
        )
        st.event(PlayerEvent.OnDisableSubtitles)
        st.step(300)
        assertNull(on())
        volume(0)
        assertTrue("${on()}", st.until(3000) { on() == "Türkçe" })
        st.step(2500)
        assertEquals("taken off while the TV is silent", "Türkçe", on())
        volume(7)
        assertTrue("${on()}", st.until(3000) { on() == null })
    }
}
