package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.view.KeyEvent
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.ui.screens.player.PlayerEvent
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/**
 * The remote in the real player while a real film plays (25 Aralık, "çalışmayan yanlış çalışan şeyler var mı": every
 * key, list and card gone through). The film: 45 minutes, dubbed in Türkçe, with a subtitle of its own for the
 * scenes in another language, and six named scenes.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class, shadows = [RaceToPlayerTest.Speaker::class])
class PlayerKeysTest {
    private lateinit var st: PlayerStage

    @Before fun open() {
        st = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(0xFF606870.toInt()) }, film = File(javaClass.getResource("/oynatma/uzun.mkv")!!.toURI()))
        assertTrue("the film never played", st.plays())
        alone()
    }

    @After fun close() = st.close()

    private val OK = KeyEvent.KEYCODE_DPAD_CENTER
    private val BACK = KeyEvent.KEYCODE_BACK
    private val UP = KeyEvent.KEYCODE_DPAD_UP
    private val DOWN = KeyEvent.KEYCODE_DPAD_DOWN
    private val LEFT = KeyEvent.KEYCODE_DPAD_LEFT
    private val RIGHT = KeyEvent.KEYCODE_DPAD_RIGHT

    /** What of the player's own is open over the film. */
    private fun over(): String = st.now.run {
        listOf("kumanda" to showControls, "duraklatma" to showPauseOverlay, "ses paneli" to showAudioOverlay, "altyazı penceresi" to showSubtitleOverlay,
            "kaynaklar" to showSourcesPanel, "bölümler" to showEpisodesPanel, "sahneler" to showChaptersPanel, "bilgi" to showStreamInfoOverlay,
            "diğer" to showMoreDialog, "hız" to showSpeedDialog, "kaynak notu" to showStreamSourceIndicator, "ekran notu" to showDisplayModeInfo, "motor notu" to showPlayerEngineSwitchInfo)
            .filter { it.second }.joinToString { it.first }
    }
    /** The film plays at its full sound, nothing over it. */
    private fun alone() {
        assertTrue("the film was not left alone: ${over()} vol ${st.exo?.volume}", st.until(20_000) { st.now.isPlaying && !st.now.isBuffering && over().isEmpty() && st.exo?.volume == 1f })
        st.step(300) // what was over it has faded away
    }
    private fun at() = st.now.run { pendingPreviewSeekPosition ?: pendingSeekPosition } ?: st.exo!!.currentPosition

    /** It came on with the subtitle window over the film as the film began, and the window stayed until Geri. */
    @Test fun theSubtitleForForeignScenesComesOnAlone() {
        assertTrue("never put on", st.until(15_000) { st.now.selectedSubtitleTrackIndex == 1 })
        st.step(1500)
        assertEquals("", over())
    }

    /** The controls had the remote a quarter of a second after they came: a key in that time only woke them, or was lost. */
    @Test fun aKeyRightAfterTheControlsCameDoesItsWork() {
        for (frames in intArrayOf(1, 3, 8)) {
            alone(); st.key(DOWN); repeat(frames) { st.frame() }; st.key(OK)
            assertTrue("OK $frames frames after ▼ was lost", st.until(1500) { !st.now.isPlaying })
            st.step(400); st.key(OK)
            assertTrue("OK did not go on", st.until(1500) { st.now.isPlaying })
        }
        alone(); st.exo!!.seekTo(600_000); alone()
        val from = at(); st.key(DOWN); repeat(3) { st.frame() }; st.key(RIGHT); repeat(3) { st.frame() }
        // (It lands on the nearest whole picture of the film, a few seconds to either side.)
        assertTrue("▶ right after ▼ was lost: ${at() - from}", at() - from > 4_000)
        alone(); st.key(DOWN); repeat(3) { st.frame() }; st.key(UP)
        // Longer than the quarter of a second on the wall's clock: what was chosen stays chosen.
        repeat(45) { st.frame(); Thread.sleep(16) }
        assertEquals("▲ right after ▼", "Durdur", st.chosen())
    }

    /** Geri with the button up darkened the screen and took the sound away, only to close the button and bring the film back. */
    @Test fun geriOnlyTakesTheSkipButtonAway() {
        intro()
        var least = 1f; var dark = false
        st.key(BACK)
        repeat(60) { st.frame(); least = minOf(least, st.exo?.volume ?: 0f); dark = dark || "Deneme Filmi" in st.texts().map { it.first } }
        assertFalse("the button stayed", button())
        assertFalse(st.page.isFinishing)
        assertFalse("the leaving dark came", dark)
        assertEquals("the sound went", 1f, least)
        st.key(BACK)
        assertTrue("Geri over the film alone did not leave", st.until(5_000) { st.page.isFinishing })
    }

    /** The button goes by itself after ten seconds; the remote was then nowhere until the beginning was over. */
    @Test fun theRemoteIsTheFilmsAgainWhenTheSkipButtonGoes() {
        intro()
        assertTrue("the button never went", st.until(30_000) { !button() })
        st.step(300)
        val from = at(); st.key(RIGHT); repeat(4) { st.frame() }
        assertTrue("▶ did nothing: ${at() - from}", at() - from > 4_000)
        alone(); st.key(OK)
        var least = 1f
        assertTrue("OK did nothing", st.until(1500) { if (st.now.isPlaying) least = minOf(least, st.exo!!.volume); !st.now.isPlaying })
        assertTrue("the film stopped at once, not softly: $least", least < 0.3f)
    }

    private fun button() = st.texts().any { it.first.contains("atla", true) }
    private fun intro() {
        st.marks(SkipInterval(0.0, 240.0, "intro", "deneme"))
        assertTrue("no button", st.until { button() })
        assertEquals("Girişi atla", st.texts().first { it.first.contains("atla", true) }.first)
        st.step(500)
        assertEquals("Girişi atla", st.chosen())
    }

    /** From the bar down to the buttons, right to "Diğer", open, and to the line of this name. */
    private fun other(name: String) {
        alone(); st.key(DOWN); st.step(300); st.key(DOWN); st.step(200)
        assertEquals("Durdur", st.chosen())
        for (i in 0 until 9) { if (st.chosen() == "Diğer") break; st.key(RIGHT); st.step(120) }
        assertEquals("Diğer", st.chosen())
        st.key(OK)
        assertTrue("the list did not take the remote: ${st.chosen()}", st.until(2000) { st.chosen().startsWith("Hız") })
        go(name)
    }
    private fun go(name: String) {
        for (way in intArrayOf(DOWN, UP)) for (i in 0 until 12) { if (st.chosen().startsWith(name)) return; st.key(way); st.step(150) }
        assertEquals("not on the list: ${st.texts().map { it.first }}", name, st.chosen())
    }

    /** The film's own scenes were read from every file and never shown: the switch for them was off. */
    @Test fun theFilmsScenesAreOnTheList() {
        assertTrue("never read", st.until(15_000) { st.now.chapters.size == 6 })
        other("Sahneler"); st.key(OK); st.step(500)
        assertEquals("", over().replace("kumanda", ""))
        // Where the film is now is the one chosen; each with its time.
        assertTrue(st.chosen(), st.chosen().startsWith("Açılış"))
        val seen = st.texts().map { it.first }
        assertTrue("$seen", listOf("Açılış", "Karşılaşma", "Fırtına", "25:00", "Jenerik").all { it in seen })
        go("Fırtına"); st.key(OK)
        assertTrue("not there: ${at()}", st.until(6000) { at() in 1_500_000L..1_510_000L })
        // ⏭ ⏮ go from scene to scene.
        alone(); st.key(KeyEvent.KEYCODE_MEDIA_NEXT)
        assertTrue("⏭: ${at()}", st.until(6000) { at() in 2_100_000L..2_110_000L })
        alone(); st.key(DOWN); st.step(400)
        assertTrue("${st.texts().map { it.first }}", st.texts().any { it.first == "Dönüş" })
    }

    /** The one reading at the film's start had failed: the line was not there at all. The list asks the file again. */
    @Test fun scenesNotReadAtFirstComeWithTheList() {
        assertTrue("never read", st.until(15_000) { st.now.chapters.size == 6 })
        st.state { it.copy(chapters = emptyList()) }
        other("Sahneler")
        assertTrue("not asked again: ${st.chosen()}", st.until(15_000) { st.chosen() == "Sahneler | 6" })
        st.key(OK); st.step(500)
        assertTrue(st.chosen(), st.chosen().startsWith("Açılış"))
    }

    /** A file without scenes says so, and shows the way to another source. */
    @Test fun aFileWithoutScenesSaysSo() {
        assertTrue("never read", st.until(15_000) { st.now.chapters.size == 6 })
        other("Sahneler")
        val none = { st.state { it.copy(chapters = emptyList()) } }
        st.step(400, none)
        assertEquals("Sahneler | Bu dosyada yok", st.chosen())
        st.key(OK); st.step(500, none)
        assertTrue("${st.texts().map { it.first }}", st.texts().any { it.first.contains("bu dosyada yok") })
        assertEquals("Başka kaynak seç", st.chosen())
        st.key(LEFT); st.step(500, none)
        assertTrue(st.chosen(), st.chosen().startsWith("Hız"))
        go("Sahneler"); st.key(OK); st.step(500, none)
        st.key(OK)
        assertTrue("the sources never came", st.until(5000) { st.now.showSourcesPanel })
    }

    /** Nameless scenes are called so by the file's maker, in English: "Chapter 05". */
    @Test fun aNamelessSceneHasItsNumber() {
        assertTrue("never read", st.until(15_000) { st.now.chapters.size == 6 })
        st.state { s -> s.copy(chapters = s.chapters.mapIndexed { i, c -> c.copy(title = listOf("Chapter 01", "chapter 2", "00:15:00.000", "4", "", "Kapitel 6")[i]) }) }
        other("Sahneler"); st.key(OK); st.step(500)
        val seen = st.texts().map { it.first }
        assertTrue("$seen", (1..6).all { "$it. sahne" in seen })
        assertTrue("$seen", seen.none { it.contains("chapter", true) || it.contains("Kapitel") })
    }

    /**
     * "Bilgi" and "Teknik bilgi" were two lines for one thing, the first a page of the provider's own; Geri from it
     * left a list open that nobody saw (the controls stayed for good). Now LeXia's one card, over the film until it is
     * closed; the remote's own information key does the same.
     */
    @Test fun theInformationIsOneCard() {
        fun card() = st.texts().any { it.first == "BİLGİ" }
        other("Bilgi")
        assertEquals(1, st.texts().count { it.first.contains("ilgi") })
        st.key(OK)
        assertTrue("no card", st.until(3000) { card() })
        fun seen() = st.texts().map { it.first }
        // What it says comes in once the film's own streams are read.
        assertTrue("${seen()}", st.until(3000) { seen().let { s -> listOf("Kaynak", "Dosya", "Görüntü", "Ses", "Altyazı").all { it in s } && s.any { it.contains("film.mkv") } } })
        assertEquals("kumanda", over())
        assertEquals("Diğer", st.chosen())
        assertTrue("the controls stayed: ${over()}", st.until(8000) { over().isEmpty() })
        assertTrue("the card went with them", card())
        st.key(KeyEvent.KEYCODE_INFO)
        assertTrue("the key did not close it", st.until(2000) { !card() })
        st.key(KeyEvent.KEYCODE_INFO)
        assertTrue("the key did not open it", st.until(3000) { card() })
        assertEquals("", over())
        // It lay across the lists and the question that came over it.
        st.key(KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK)
        assertTrue("under the panel", st.until(2000) { !card() })
        st.key(BACK)
        assertTrue("did not come back", st.until(3000) { card() })
        assertTrue(st.until(8000) { over().isEmpty() })
        // Geri takes the card away, not the film.
        st.key(BACK)
        assertTrue("Geri did not close it", st.until(2000) { !card() })
        st.step(600)
        assertFalse(st.page.isFinishing)
        assertTrue(st.now.isPlaying && st.exo?.volume == 1f)
    }

    /** The question had been left empty: nothing came, nothing happened, and the controls stayed for good. */
    @Test fun theOtherPlayerIsAskedAbout() {
        fun asked() = st.texts().any { it.first == "Diğer oynatıcıyla denensin mi?" }
        other("Diğer oynatıcıyla dene"); st.key(OK)
        assertTrue("nothing was asked", st.until(2000) { asked() && st.chosen() == "Dene" })
        st.key(RIGHT); st.step(200)
        assertEquals("Vazgeç", st.chosen())
        st.key(OK); st.step(400)
        assertFalse("the question stayed", asked())
        assertEquals("Diğer", st.chosen())
        st.key(OK); st.step(300); go("Diğer oynatıcıyla dene"); st.key(OK)
        assertTrue(st.until(2000) { asked() }); st.key(BACK); st.step(400)
        assertFalse("Geri did not close the question", asked())
        assertEquals("kumanda", over())
        assertTrue("the controls stayed: ${over()}", st.until(8000) { over().isEmpty() })
        assertFalse(st.page.isFinishing)
    }

    /** "Ses ayarları" was a page of the provider's own, in the words of its makers ("PCM", "Downmix"). */
    @Test fun theSoundsSettingsAreInThePanel() {
        alone(); st.key(KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK)
        assertTrue(st.until(2000) { st.chosen().startsWith("Türkçe") })
        go("Ses ayarları"); st.key(OK)
        assertTrue(st.chosen(), st.until(2000) { st.chosen().startsWith("Ses tarzı") })
        go("Ses gecikmesi")
        val seen = st.texts().map { it.first }
        assertTrue("$seen", seen.none { w -> listOf("PCM", "FFmpeg", "Downmix", "kHz", " ch").any { it in w } })
        repeat(3) { st.key(RIGHT); st.step(100) }
        assertEquals(75, st.now.audioDelayMs)
        assertTrue(st.chosen(), "75 ms" in st.chosen())
        repeat(4) { st.key(LEFT); st.step(100) }
        assertEquals(-25, st.now.audioDelayMs)
        st.key(OK); st.step(100)
        assertEquals(0, st.now.audioDelayMs)
        go("İnce ayar"); st.key(OK)
        assertTrue(st.chosen(), st.until(2000) { st.chosen().startsWith("TV hoparlörü modu") })
        go("Gece sesi")
        val was = st.now.nightMode
        st.key(RIGHT); st.step(300)
        assertTrue("$was", st.until(3000) { st.now.nightMode != was })
        st.key(LEFT); st.step(300)
        assertTrue(st.until(3000) { st.now.nightMode == was })
        // Geri: a page at a time, each on the line it was left on.
        st.key(BACK); st.step(500)
        assertTrue(st.chosen(), st.chosen().startsWith("İnce ayar"))
        st.key(BACK); st.step(500)
        assertTrue(st.chosen(), st.chosen().startsWith("Ses ayarları"))
        assertTrue("ses paneli" in over())
        st.key(BACK); st.step(500)
        assertFalse("ses paneli" in over())
    }

    /** Turned on or off while the film played, "Gece sesi" and "Sesi yükselt" made the film stop and load again. */
    @Test fun aSoundSettingIsHeardWhileTheFilmGoesOn() {
        settings()
        val stops = stops()
        fun quiet() = st.soundWork().none { "Loudness" in it }
        go("Sesi yükselt")
        assertTrue("already: ${st.soundWork()}", quiet())
        st.key(RIGHT)
        assertTrue("not heard: ${st.soundWork()}", st.until(4000) { !quiet() })
        st.key(LEFT)
        assertTrue("stayed: ${st.soundWork()}", st.until(4000) { quiet() })
        details(); go("Gece sesi")
        st.key(RIGHT)
        assertTrue("not heard: ${st.soundWork()}", st.until(4000) { !quiet() })
        st.key(LEFT)
        assertTrue("stayed: ${st.soundWork()}", st.until(4000) { quiet() })
        st.step(1000)
        assertEquals("the film stopped", 0, stops.get())
        assertTrue(st.now.isPlaying)
    }

    /** OK did nothing on three lines that were off (26 Aralık): it goes on to the next step, and round to "Kapalı". */
    @Test fun okTakesTheNextStep() {
        settings()
        fun steps(row: String, n: Int) = List(n) { st.key(OK); st.step(200); on(row) }
        go("Sesi yükselt")
        assertEquals(listOf("+2", "+4", "+6", "+8", "+10", "Kapalı"), steps("Sesi yükselt", 6))
        details(); go("Diyalog netleştirme")
        assertEquals(listOf("Hafif", "Güçlü", "Kapalı"), steps("Diyalog netleştirme", 3))
        go("Gece sesi")
        assertEquals(listOf("Hafif", "Orta", "Güçlü", "Kapalı"), steps("Gece sesi", 4))
    }

    /** "Ses tarzı" and what is under it, without going to Ayarlar: heard at once, and kept for the next film. */
    @Test fun theStyleOfTheSoundIsInThePanel() {
        settings()
        val stops = stops()
        val kept = Prefs(ApplicationProvider.getApplicationContext())
        val rows = listOf("TV hoparlörü modu", "Filme göre ses", "Salon hissi", "Diyalog netleştirme", "Gece sesi")
        fun says(w: String) = st.texts().any { w in it.first }
        assertEquals("Filmdeki gibi", on("Ses tarzı"))
        assertTrue(says("Sese hiç dokunulmaz"))
        st.key(OK)
        assertTrue("not heard: ${st.soundWork()}", st.until(4000) { st.soundWork().any { "SoundCharacter" in it } })
        assertEquals("Sinema", on("Ses tarzı"))
        // Its words change with it, the remote still on the line.
        assertTrue("${st.texts().map { it.first }}", says("Salon gibi"))
        assertTrue(st.until(3000) { kept.playSpeakerMode && kept.playSoundCharacter })
        // The film's own character (an action film's): not only the next one's.
        assertEquals("wide", com.nuvio.tv.LeXiaSoundCharacter.mode)
        assertEquals("wide", com.nuvio.tv.LeXiaSoundCharacter.hall)
        st.key(RIGHT); st.step(200)
        assertEquals("Net konuşma", on("Ses tarzı"))
        st.key(RIGHT); st.step(200)
        assertEquals("Gece", on("Ses tarzı"))
        assertTrue(st.until(3000) { com.nuvio.tv.LeXiaSoundCharacter.mode == "" && st.soundWork().any { "Loudness" in it } })
        details()
        assertEquals(listOf("Açık", "Kapalı", "Kapalı", "Hafif", "Orta"), rows.map(::on))
        // None of the four now: the viewer's own, which stays among them.
        go("Filme göre ses"); st.key(OK); st.step(200)
        st.key(BACK); st.step(500)
        assertEquals("Kendi ayarın", on("Ses tarzı"))
        repeat(2) { st.key(UP); st.step(100) }
        go("Ses tarzı")
        st.key(OK); st.step(200)
        assertEquals("Filmdeki gibi", on("Ses tarzı"))
        st.key(LEFT); st.step(200)
        assertEquals("Kendi ayarın", on("Ses tarzı"))
        // Heard: said by the sound itself, under the heading. "Farkı dinle" takes all of it away and back.
        assertTrue("${st.texts().map { it.first }}", st.until(4000) { says("Ayarlar bu filmde çalışıyor") })
        assertFalse(says("Ses çıkışı"))
        go("Farkı dinle")
        st.key(OK); st.step(300)
        assertTrue(com.nuvio.tv.LeXiaSoundCharacter.asMixed && on("Farkı dinle") == "Ayarsız" && says("ayarsız hâlini"))
        assertEquals("a setting changed", "Kendi ayarın", on("Ses tarzı"))
        go("Ses tarzı")
        st.key(RIGHT); st.step(100)
        assertFalse("still as mixed", com.nuvio.tv.LeXiaSoundCharacter.asMixed)
        assertEquals("Filmdeki gibi", on("Ses tarzı"))
        assertTrue("stayed: ${st.soundWork()}", st.until(4000) { st.soundWork().isEmpty() && !kept.playSpeakerMode })
        st.step(1000)
        assertEquals("the film stopped", 0, stops.get())
        assertTrue(st.now.isPlaying)
    }

    /** A 5.1 film's sound goes to the TV as it is and nothing here can work on it: it is taken up again at the same place, once. */
    @Test fun aSurroundFilmGoesOnAtTheSamePlaceWithItsNewSound() {
        settings(track = 0)
        val was = st.exo!!
        was.seekTo(600_000)
        assertTrue(st.until(8000) { st.now.isPlaying && !st.now.isBuffering && at() > 600_500 })
        st.key(OK)
        assertTrue("never taken up again", st.until(8000) { st.exo != null && st.exo !== was })
        assertTrue("does not play", st.until(12_000) { st.now.isPlaying && !st.now.isBuffering })
        assertTrue("at ${at()}", at() in 595_000L..612_000L)
        // Still on the page, on the same line; and nothing begins again at the next change.
        assertTrue(st.chosen(), st.chosen().startsWith("Ses tarzı"))
        // All its channels are mixed here now ("LeXia Sinema Sesi").
        assertTrue("${com.nuvio.tv.LeXiaSoundCharacter.mixes}: ${st.soundWork()}", st.until(4000) { com.nuvio.tv.LeXiaSoundCharacter.mixes == 6 && st.soundWork().any { "SoundCharacter" in it } })
        val now = st.exo
        st.key(RIGHT); st.step(1500)
        assertTrue("again", st.exo === now)
        assertEquals(0, st.now.selectedAudioTrackIndex)
    }

    /** A TV that names an HDMI sound output nothing is on: two settings did nothing without a word. Now it is said, and put right there. */
    @Test fun aTvThatNamesAnotherOutputIsPutRight() {
        settings(outs = listOf(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER, android.media.AudioDeviceInfo.TYPE_HDMI_ARC))
        fun says(w: String) = st.texts().any { w in it.first }
        st.key(RIGHT)
        assertTrue("${st.texts().map { it.first }}", st.until(4000) { says("Çalışmıyor") && says("Ses çıkışı") })
        // The two that are for the TV's own speakers; the film's kind and the hall go on with a stereo film's sound.
        fun two() = com.nuvio.tv.LeXiaSoundCharacter.speaker to (com.nuvio.tv.LeXiaSoundCharacter.voiceDb > 0)
        assertEquals(false to false, two())
        go("Ses çıkışı"); st.key(RIGHT)
        assertTrue("${two()}", st.until(4000) { two() == (true to true) })
        assertTrue("not heard: ${st.soundWork()}", st.until(4000) { st.soundWork().any { "SoundCharacter" in it } })
        assertTrue("${st.texts().map { it.first }}", st.until(4000) { says("Ayarlar bu filmde çalışıyor") })
        // Said by the viewer, so its line stays, to be taken back.
        assertTrue(st.chosen(), st.chosen().startsWith("Ses çıkışı") && "TV hoparlörü" in st.chosen())
        assertEquals("speaker", Prefs(ApplicationProvider.getApplicationContext()).playSoundOut)
    }

    /** How often the film stopped to load from now on. */
    private fun stops() = java.util.concurrent.atomic.AtomicInteger().also { n ->
        st.exo!!.addListener(object : androidx.media3.common.Player.Listener {
            override fun onPlaybackStateChanged(state: Int) { if (state != androidx.media3.common.Player.STATE_READY) n.incrementAndGet() }
        })
    }

    /** The film (its stereo sound, or the 5.1 one: [track] 0) from the TV's own speakers, with "Ses ayarları" open. */
    private fun settings(track: Int = 1, outs: List<Int> = listOf(android.media.AudioDeviceInfo.TYPE_BUILTIN_SPEAKER)) {
        val app = ApplicationProvider.getApplicationContext<Application>()
        org.robolectric.Shadows.shadowOf(app.getSystemService(android.media.AudioManager::class.java))
            .setOutputDevices(outs.map { org.robolectric.shadows.AudioDeviceInfoBuilder.newBuilder().setType(it).build() })
        st.event(PlayerEvent.OnSelectAudioTrack(track))
        assertTrue(st.until(8000) { st.now.selectedAudioTrackIndex == track && st.now.isPlaying && !st.now.isBuffering })
        alone(); st.key(KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK)
        assertTrue(st.until(2000) { st.chosen().startsWith(if (track == 0) "Türkçe" else "İngilizce") })
        go("Ses ayarları"); st.key(OK)
        assertTrue(st.chosen(), st.until(2000) { st.chosen().startsWith("Ses tarzı") })
    }

    /** From "Ses ayarları" to the settings one by one. */
    private fun details() {
        go("İnce ayar"); st.key(OK)
        assertTrue(st.chosen(), st.until(2000) { st.chosen().startsWith("TV hoparlörü modu") })
    }

    /** What the line [row] of the panel says. */
    private fun on(row: String) = st.texts().map { it.first }.let { t -> t[t.indexOf(row) + 1].trim('◂', '▸', ' ') }

    /** The sources were the provider's page: the chosen one only rimmed, each name twice, a grey "Kapat" on grey. */
    @Test fun theSourcesAreOnALeXiaList() {
        alone(); st.event(PlayerEvent.OnShowSourcesPanel); st.step(1500)
        val all = listOf("Vidmody" to "1080p WEB-DL\nTürkçe Dublaj", "Vidmoly" to "720p\nTürkçe Altyazı", "Dizipal" to "4K HDR\nDublaj")
            .map { (n, d) -> st.source(n).copy(description = d) }
        st.state { it.copy(isLoadingSourceStreams = false, sourceStreamsError = null, sourceAllStreams = all, sourceFilteredStreams = all, currentStreamUrl = all[1].url, currentStreamName = all[1].name) }
        // It opens on the one playing.
        assertTrue(st.chosen(), st.until(3000) { st.chosen().startsWith("Vidmoly") })
        assertTrue(st.chosen(), "Oynuyor" in st.chosen())
        val seen = st.texts().map { it.first }
        assertEquals("$seen", 1, seen.count { "Vidmody" in it })
        assertTrue("$seen", "Kapat" !in seen)
        go("Dizipal"); st.key(OK)
        assertTrue("${st.now.currentStreamName}", st.until(3000) { !st.now.showSourcesPanel && st.now.currentStreamName == "Dizipal" })
    }

    /** With none found it said 'Yüklü eklentilerin hiçbiri "movie" için yayın desteği sunmuyor.' */
    @Test fun noSourceIsSaidPlainly() {
        alone(); st.event(PlayerEvent.OnShowSourcesPanel); st.step(1500)
        st.state { it.copy(isLoadingSourceStreams = false, sourceStreamsError = "Yüklü eklentilerin hiçbiri \"movie\" için yayın desteği sunmuyor.", sourceAllStreams = emptyList(), sourceFilteredStreams = emptyList()) }
        st.step(600)
        val seen = st.texts().map { it.first }
        assertTrue("$seen", seen.any { it == "Başka kaynak bulunamadı." } && seen.none { "movie" in it })
        assertEquals("Yeniden ara", st.chosen())
        st.key(BACK)
        assertTrue(st.until(2000) { !st.now.showSourcesPanel })
    }

    /** The subtitles' time and look too; the provider's full page only for what is not here. */
    @Test fun theSubtitlesSettingsAreInThePanel() {
        alone(); st.key(KeyEvent.KEYCODE_CAPTIONS)
        assertTrue(st.until(2000) { st.chosen().startsWith("Türkçe") })
        st.key(RIGHT); st.step(200); go("Zamanlama ve görünüm"); st.key(OK)
        assertTrue(st.chosen(), st.until(2000) { st.chosen().startsWith("Zamanlama |") })
        assertEquals("ses paneli", over().removePrefix("kumanda, "))
        repeat(3) { st.key(RIGHT); st.step(100) }
        assertEquals(300, st.now.subtitleDelayMs)
        assertEquals("ses paneli", over().removePrefix("kumanda, "))
        st.key(OK); st.step(200)
        assertEquals(0, st.now.subtitleDelayMs)
        val size = st.now.subtitleStyle.size
        go("Boyut"); st.key(RIGHT)
        assertTrue("size ${st.now.subtitleStyle.size}", st.until(3000) { st.now.subtitleStyle.size == size + 10 })
        go("Stil"); st.key(RIGHT)
        assertTrue("look", st.until(3000) { st.chosen().contains("Kutulu") && android.graphics.Color.alpha(st.now.subtitleStyle.backgroundColor) > 0 })
        st.key(BACK); st.step(500)
        assertTrue(st.chosen(), st.chosen().startsWith("Zamanlama ve görünüm"))
        st.key(OK); st.step(500); go("Bütün ayrıntılar"); st.key(OK); st.step(500)
        assertTrue(over(), "altyazı penceresi" in over())
        st.key(BACK); st.step(500)
        assertFalse(over(), "altyazı penceresi" in over() || "ses paneli" in over())
    }

    /** Each fit that changes this film by its name (the two that were always another's twin have no line), the one chosen on at once; ◀ and Geri go back. */
    @Test fun thePicturesFitsWork() {
        other("Görüntü"); st.key(OK); st.step(400)
        val first = st.chosen().substringBefore(" |")
        val names = ArrayList<String>()
        repeat(5) {
            names += st.chosen().substringBefore(" |")
            st.key(OK); st.step(200)
            assertTrue("${names.last()} is not ticked: ${st.chosen()}", st.chosen().contains("Seçili"))
            st.key(DOWN); st.step(150)
        }
        assertEquals(listOf("Sığdır (Orijinal)", "Kırp", "Genişlet", "Hafif Yakınlaştırma", "Sinema Yakınlaştırma"), names)
        assertTrue("the list goes on: ${st.chosen()}", st.chosen().startsWith("Sinema Yakınlaştırma"))
        assertEquals("Sığdır (Orijinal)", first)
        st.key(LEFT); st.step(400)
        assertTrue(st.chosen(), st.chosen().startsWith("Hız"))
        // Geri: from the fits to the list, from the list to "Diğer", from there to the film.
        go("Görüntü"); st.key(OK); st.step(400); st.key(BACK); st.step(400)
        assertTrue(st.chosen(), st.chosen().startsWith("Hız"))
        st.key(BACK); st.step(400)
        assertEquals("kumanda", over())
        assertEquals("Diğer", st.chosen())
        assertTrue("the list stayed", st.texts().none { it.first == "Diğer oynatıcıyla dene" })
        st.key(BACK); st.step(400)
        assertEquals("", over())
    }

    /** Another speed is on at once, and the time left says so. */
    @Test fun theSpeedsWork() {
        other("Hız"); st.key(OK); st.step(400)
        assertTrue(st.chosen(), st.chosen().contains("Seçili"))
        st.key(DOWN); st.step(150)
        val name = st.chosen()
        st.key(OK); st.step(400)
        assertTrue("$name: ${st.exo!!.playbackParameters.speed}", st.exo!!.playbackParameters.speed > 1f)
        assertTrue("the list stayed", st.texts().none { it.first == "Diğer oynatıcıyla dene" })
    }

    /** Another source was announced in English on the provider's own plate ("Source: …"). */
    @Test fun anotherSourceIsNamedInTurkish() {
        st.exo!!.seekTo(900_000); alone()
        st.event(PlayerEvent.OnSourceStreamSelected(st.source("Nuvio Vidmoly")))
        val seen = HashSet<String>()
        repeat(120) { st.frame(); Thread.sleep(3); seen += st.texts().map { it.first } }
        assertEquals("said in English", emptyList<String>(), seen.filter { it.contains("source", true) || it.contains("nuvio", true) })
        assertTrue("not said: $seen", seen.any { it.contains("Kaynak") && it.contains("Vidmoly") })
    }

    /** What the provider says of the screen and of its engines, on its own plates, over the film. */
    @Test fun theProvidersOwnNotesStayAway() {
        st.event(PlayerEvent.OnShowDisplayModeInfo(com.nuvio.tv.ui.screens.player.DisplayModeInfo(1920, 1080, 23.976f)))
        st.state { it.copy(showPlayerEngineSwitchInfo = true, playerEngineSwitchInfoText = "ExoPlayer motoruna geçiliyor...") }
        val seen = HashSet<String>()
        repeat(120) { st.frame(); Thread.sleep(3); seen += st.texts().map { it.first } }
        assertEquals(emptyList<String>(), seen.filter { it.contains("Hz") || it.contains("motor", true) || it.contains("Çözünürlük") })
        assertEquals("", over())
    }

    /** The remote's own subtitle and sound keys: the first opened the provider's window, the second did nothing. */
    @Test fun theSubtitleAndSoundKeysOpenTheSamePanel() {
        for (k in intArrayOf(KeyEvent.KEYCODE_CAPTIONS, KeyEvent.KEYCODE_MEDIA_AUDIO_TRACK)) {
            alone(); st.key(k)
            assertTrue("key $k: ${over()}", st.until(2000) { over() == "ses paneli" || over() == "kumanda, ses paneli" })
            st.step(400); st.key(k)
            assertTrue("key $k again: ${over()}", st.until(2000) { "ses paneli" !in over() })
        }
    }

    /** Red the subtitles, green the sound, yellow the sources; the same key again closes them. */
    @Test fun theColouredKeysOpenWhatTheySay() {
        val panel = { "ses paneli" in over() }
        // (The film's sound and its subtitle are both "Türkçe": the list is told by where the line stands.)
        alone(); st.key(KeyEvent.KEYCODE_PROG_RED)
        assertTrue(over(), st.until(2000) { panel() && st.chosen().isNotEmpty() })
        st.step(400); st.key(DOWN); st.key(DOWN); st.key(DOWN); st.step(200)
        assertTrue(st.chosen(), st.chosen().startsWith("Zamanlama ve görünüm"))
        st.key(KeyEvent.KEYCODE_PROG_GREEN); st.step(400)
        repeat(3) { st.key(DOWN) }; st.step(200)
        assertTrue("${over()}: ${st.chosen()}", panel() && st.chosen().startsWith("Ses ayarları"))
        // From a page of settings too.
        st.key(OK); st.step(400); st.key(KeyEvent.KEYCODE_PROG_RED); st.step(400)
        repeat(3) { st.key(DOWN) }; st.step(200)
        assertTrue(st.chosen(), st.chosen().startsWith("Zamanlama ve görünüm"))
        st.key(KeyEvent.KEYCODE_PROG_RED)
        assertTrue(over(), st.until(2000) { !panel() })
        alone(); st.key(KeyEvent.KEYCODE_PROG_YELLOW)
        assertTrue(over(), st.until(2000) { "kaynaklar" in over() })
        st.step(400); st.key(KeyEvent.KEYCODE_PROG_YELLOW)
        assertTrue(over(), st.until(2000) { "kaynaklar" !in over() })
    }

    /** A line is heard, OK; the line is chosen from the list, and the subtitle stands there. */
    @Test fun theSubtitleGoesToTheLineHeard() {
        fun two(n: Int) = "%02d".format(n)
        val file = File.createTempFile("cumle", ".srt").apply {
            writeText((0 until 80).joinToString("\n") { i -> "${i + 1}\n00:${two(i * 10 / 60)}:${two(i * 10 % 60)},000 --> 00:${two(i * 10 / 60)}:${two(i * 10 % 60 + 2)},000\nCümle $i\n" })
        }
        val web = java.net.ServerSocket(0)
        Thread { while (true) { val c = runCatching { web.accept() }.getOrNull() ?: break; runCatching { c.use {
            val i = c.getInputStream().bufferedReader(); while (!i.readLine().isNullOrEmpty()) Unit
            val b = file.readBytes()
            c.getOutputStream().apply { write("HTTP/1.1 200 OK\r\nContent-Type: application/x-subrip\r\nContent-Length: ${b.size}\r\nConnection: close\r\n\r\n".toByteArray()); write(b); flush() }
        } } } }.apply { isDaemon = true }.start()
        val sub = com.nuvio.tv.domain.model.Subtitle("bir", "http://127.0.0.1:${web.localPort}/cumle.srt", "tr", "Ek", null)
        alone()
        st.state { it.copy(addonSubtitles = listOf(sub)) }
        st.event(PlayerEvent.OnSelectAddonSubtitle(sub)); st.event(PlayerEvent.OnDismissTransientOverlay); st.step(1500)
        st.exo!!.seekTo(200_000); alone()
        st.key(KeyEvent.KEYCODE_PROG_RED); st.step(500); go("Zamanlama ve görünüm"); st.key(OK); st.step(400)
        go("Duyduğun cümleyi seç"); st.key(OK); st.step(400)
        assertTrue(st.chosen(), st.chosen().startsWith("Şimdi duydum"))
        val at = st.exo!!.currentPosition
        st.key(OK)
        assertTrue("${st.chosen()} ${st.texts().map { it.first }}", st.until(5000) { st.chosen().startsWith("Cümle") })
        val near = st.chosen().removePrefix("Cümle ").trim().toInt()
        assertTrue("$near at $at", kotlin.math.abs(near * 10_000 - at) <= 6_000)
        repeat(3) { st.key(DOWN); st.step(100) }
        val line = st.chosen().removePrefix("Cümle ").trim().toInt()
        assertEquals(near + 3, line)
        st.key(OK); st.step(500)
        assertTrue("${st.now.subtitleDelayMs} at $at", kotlin.math.abs(at - 300 - line * 10_000 - st.now.subtitleDelayMs) < 400)
        assertTrue(st.chosen(), st.chosen().startsWith("Zamanlama |"))
        assertEquals("ses paneli", over().removePrefix("kumanda, "))
        web.close()
    }

    /** ■ on a film that stands started it. */
    @Test fun stopNeverStartsTheFilm() {
        st.key(KeyEvent.KEYCODE_MEDIA_STOP)
        assertTrue("■ did not stop the film", st.until(1500) { !st.now.isPlaying })
        st.step(600); st.key(KeyEvent.KEYCODE_MEDIA_STOP); st.step(800)
        assertFalse("■ started the film", st.now.isPlaying)
        assertTrue(st.until(12_000) { st.now.showPauseOverlay })
        st.key(KeyEvent.KEYCODE_MEDIA_STOP); st.step(800)
        assertFalse(st.now.isPlaying)
    }

    /** The provider's own "Oynatma Hatası" page stood on the screen until LeXia's card came over it. */
    @Test fun aFaultIsSaidOnlyInLeXiasWords() {
        st.state { it.copy(error = "Kaynak açılamadı") }
        repeat(6) { st.frame() }
        fun brightest() = st.shot().let { b -> (0 until 1080 step 6).maxOf { y -> (300 until 1620 step 6).maxOf { x -> b.getPixel(x, y).let { c -> maxOf(android.graphics.Color.red(c), android.graphics.Color.green(c)) } } } }
        assertTrue("the provider's page is seen: ${brightest()}", brightest() < 40)
        st.key(OK); st.step(100)
        assertFalse("a key before anything is on the screen ended the film", st.page.isFinishing)
        assertTrue(st.until(6000) { st.text("Bu kaynak açılmadı") != null })
        st.state { it.copy(error = null) }
        assertTrue(st.until(3000) { st.text("Bu kaynak açılmadı") == null })
        assertTrue("the film is seen again", st.until(3000) { brightest() > 90 })
    }

    /**
     * A film left paused got Google's screensaver (kullanıcı, 26 Aralık). LeXia's pause screen has its time, then
     * LeXia's screensaver comes, pictures only; the film stands where it was after it, still paused.
     */
    @Test fun leXiasScreensaverComesOverAPausedFilm() {
        val saver = PageSaver::class.java
        fun look(quietMin: Int): android.content.Intent? {
            saver.getDeclaredField("quietSince").apply { isAccessible = true }.setLong(PageSaver, android.os.SystemClock.uptimeMillis() - quietMin * 60_000L)
            saver.getDeclaredMethod("start").apply { isAccessible = true }.invoke(PageSaver)
            return org.robolectric.Shadows.shadowOf(st.page).nextStartedActivity
        }
        PageSaver.films = listOf(Pick("Dune", "", "", "/b.jpg", "", "", "", 8.0, "2021", listOf("Bilim Kurgu"), 155))
        try {
            PageSaver.resumed(st.page)
            assertEquals("over a film that plays", null, look(90))
            st.key(OK)
            assertTrue("never paused", st.until(20_000) { !st.now.isPlaying && st.now.showPauseOverlay })
            assertFalse(st.page.pictureMoves)
            val held = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            assertTrue("the TV's own may come", st.page.window.attributes.flags and held != 0)
            assertEquals("the pause screen's time is not over", null, look(40))
            val open = look(47)
            assertEquals(SaverActivity::class.java.name, open?.component?.className)
            assertTrue(open!!.getBooleanExtra(SaverActivity.STILL, false))
            val from = at()
            PageSaver.paused(st.page); st.away(); st.step(300); st.back(); PageSaver.resumed(st.page); st.step(600)
            assertFalse("the film went on by itself", st.now.isPlaying)
            assertEquals("the place was lost", from.toDouble(), at().toDouble(), 1_000.0)
            st.key(OK)
            assertTrue("it does not go on", st.until(10_000) { st.now.isPlaying })
        } finally {
            PageSaver.paused(st.page)
            PageSaver.films = emptyList()
        }
    }

    /** kullanıcı, 27 Aralık: "izlerken sıkıldım, sevmedim, yarım bırakıp atmak istiyorum". */
    @Test fun aFilmNotLikedIsLeftFromTheList() {
        other("Beğenmedim, bırak"); st.key(OK)
        assertTrue("it did not close", st.until(2000) { st.page.isFinishing })
        assertEquals(com.nuvio.tv.LeXiaPlayerActivity.RESULT_LEAVE, org.robolectric.Shadows.shadowOf(st.page as android.app.Activity).resultCode)
    }
}
