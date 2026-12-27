package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaEndMemory
import com.nuvio.tv.LeXiaIntroMemory
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.LeXiaSoundStyle
import com.nuvio.tv.LeXiaTitleLook
import com.nuvio.tv.data.local.PersistedTrackPreference
import com.nuvio.tv.data.local.TrackPreferenceDataStore
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Gece" and "Kırp" chosen in one film were there in every film after it (27 Aralık); and what the backup left out. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TitleLookTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val store get() = MediaPlaybackStore(app)
    private val cinema = LeXiaSoundStyle.ALL[1].mix
    private val night = LeXiaSoundStyle.ALL[3].mix

    @After fun over() {
        LeXiaTitleLook.settle(app)
        PlayerStores.forget()
    }

    private fun page(key: String) = LeXiaTitleLook(app, { store.ownLook(key) }, { s, p -> store.saveOwnLook(key, s, p) })

    /** As Ayarlar and the player's panel write it. */
    private fun choose(m: LeXiaSoundStyle.Mix) {
        val p = Prefs(app)
        p.playSpeakerMode = m.speaker; p.playSoundCharacter = m.character; p.playHall = m.hall
        LeXiaNuvio.setDialogueBoost(app, m.dialogue)
        LeXiaNuvio.setNightMode(app, m.night)
    }

    private fun now() = LeXiaTitleLook.mix(app) to LeXiaNuvio.aspectMode(app)

    @Test fun whatAFilmWasGivenStaysItsOwn() {
        choose(cinema)
        val a = page("movie:1")
        a.open(); a.ready()
        assertEquals(cinema to "ORIGINAL", now())
        choose(night); LeXiaNuvio.setAspectMode(app, "FULL_SCREEN")
        // The player closed, the page is still there: the film goes on as it was.
        a.open()
        assertEquals(night to "FULL_SCREEN", now())
        a.close()
        assertEquals("Ayarlar's own is back", cinema, now().first)

        val b = page("movie:2")
        b.open()
        assertEquals(cinema to "ORIGINAL", now())
        b.close()
        assertEquals("" to "", store.ownLook("movie:2"))

        val again = page("movie:1")
        again.open()
        assertEquals(night to "FULL_SCREEN", now())
        // Put back as the others are: it follows Ayarlar again.
        choose(cinema); LeXiaNuvio.setAspectMode(app, "ORIGINAL")
        again.close()
        assertEquals("" to "", store.ownLook("movie:1"))
    }

    /** "Görüntüyü sabitle": every film opens with it, and what each was given before is still there once it is off. */
    @Test fun aPinnedPictureIsEveryFilms() {
        choose(cinema)
        store.saveOwnLook("movie:7", null, "CINEMA_ZOOM")
        fun open(key: String) = LeXiaTitleLook(app, { store.ownLook(key) }, { s, p -> store.saveOwnLook(key, s, p) }, { Prefs(app).playFit }).also { it.open() }
        Prefs(app).playFit = "FULL_SCREEN"
        for (key in listOf("movie:7", "movie:8")) {
            val a = open(key)
            assertEquals(key, "FULL_SCREEN", now().second)
            // Changed in the player: for this once. The sound is still the film's own.
            LeXiaNuvio.setAspectMode(app, "STRETCH"); choose(night)
            a.close()
            assertEquals(key, if (key == "movie:7") "CINEMA_ZOOM" else "", store.ownLook(key).second)
            assertTrue(key, store.ownLook(key).first.isNotEmpty())
            open(key).let { assertEquals(key, "FULL_SCREEN", now().second); it.close() }
        }
        Prefs(app).playFit = ""
        open("movie:7").let { assertEquals("CINEMA_ZOOM", now().second); it.close() }
        open("movie:8").let { assertEquals("ORIGINAL", now().second); it.close() }
    }

    /** The next film's page opens before the last one's is gone. */
    @Test fun aPageClosedLateChangesNothing() {
        choose(cinema)
        val a = page("movie:3"); a.open()
        choose(night)
        val b = page("movie:4"); b.open()
        assertEquals(cinema, now().first)
        a.close()
        assertEquals(cinema, now().first)
        assertTrue(store.ownLook("movie:3").first.isNotEmpty())
        b.close()
        // One that opens after it was closed is not there at all.
        val c = page("movie:5"); c.close(); c.open()
        assertEquals(cinema, now().first)
    }

    /** Android closed LeXia in the middle of a film. */
    @Test fun theOwnersSoundComesBackAfterAKill() {
        choose(cinema)
        store.saveOwnLook("movie:6", LeXiaTitleLookText.of(night), null)
        page("movie:6").open()
        assertEquals(night, now().first)
        LeXiaTitleLook::class.java.getDeclaredField("now").apply { isAccessible = true }.set(null, null)
        LeXiaTitleLook.settle(app)
        assertEquals(cinema, now().first)
    }

    @Test fun theBackupBringsBackWhatWasChosenInThePlayer() {
        val tracks = { LeXiaNuvio::class.java.getDeclaredField("factory").apply { isAccessible = true }.get(LeXiaNuvio) as com.nuvio.tv.data.local.ProfileDataStoreFactory }
        fun choices() = TrackPreferenceDataStore(tracks(), LeXiaNuvio.profileManager)
        fun dubbed(language: String) = PersistedTrackPreference("DISABLED", null, null, null, null, null, null, null, language, null, null)
        LeXiaNuvio.chosen(app)
        runBlocking {
            choices().save("tt1", dubbed("tr")); choices().save("tt2", dubbed("tr"))
            choices().savePlaybackSpeed("tt1", 1.25f); choices().saveSubtitleDelayMs("tt1:1:2", 750)
        }
        LeXiaIntroMemory.learn(app, "tt1:1", LeXiaIntroMemory.Sample(1, 60_000, 120_000))
        LeXiaEndMemory.learn(app, "tt1:1", LeXiaEndMemory.Sample(1, 95_000))
        val p = Prefs(app)
        p.searches = "Dune"
        val text = Backup.payload(app, p)
        assertEquals("the same twice", text, Backup.payload(app, p))

        // Another TV, where the second one was already watched in English.
        runBlocking {
            tracks().get(1, "track_preference").updateData { androidx.datastore.preferences.core.emptyPreferences() }
            choices().save("tt2", dubbed("en"))
        }
        for (f in listOf("learned_intro", "learned_end")) app.getSharedPreferences(f, 0).edit().clear().commit()
        p.searches = ""
        assertTrue(Backup.apply(app, p, text))
        runBlocking {
            assertEquals("tr", choices().load("tt1")?.audioLanguage)
            assertEquals("en", choices().load("tt2")?.audioLanguage)
            assertEquals(1.25f, choices().loadPlaybackSpeed("tt1"))
            assertEquals(750, choices().loadSubtitleDelayMs("tt1:1:2"))
        }
        assertEquals(1, LeXiaIntroMemory.samples(app, "tt1:1").size)
        assertEquals(95_000L, LeXiaEndMemory.samples(app, "tt1:1").single().left)
        assertEquals("Dune", p.searches)
    }

    @Test fun theCreditsAreKnownOnceTwoEpisodesAgree() {
        fun s(e: Int, left: Long) = LeXiaEndMemory.Sample(e, left)
        assertNull(LeXiaEndMemory.guess(listOf(s(1, 95_000))))
        assertEquals("the later place", 90_000L, LeXiaEndMemory.guess(listOf(s(1, 95_000), s(2, 90_000))))
        assertNull(LeXiaEndMemory.guess(listOf(s(1, 95_000), s(2, 200_000))))
        val length = 45 * 60_000L
        assertEquals(95_000L, LeXiaEndMemory.credits(length - 95_000, length))
        assertNull("in the middle", LeXiaEndMemory.credits(length / 2, length))
        assertNull("its very end", LeXiaEndMemory.credits(length - 5_000, length))
        assertNull("not known", LeXiaEndMemory.credits(1_000, 0))
    }

    @Test fun listemOpensAsItWasLeft() {
        val sift = ListSift("movie", "Korku", true, "score")
        assertEquals(sift, ListSift.from(sift.text()))
        assertEquals("", ListSift().text())
        assertEquals(ListSift(), ListSift.from("bozuk"))
        assertEquals("a genre no longer there", sift.copy(genre = ""), sift.fitting(emptyList()))
    }
}

private object LeXiaTitleLookText {
    fun of(m: LeXiaSoundStyle.Mix) = listOf(if (m.speaker) 1 else 0, if (m.character) 1 else 0, if (m.hall) 1 else 0, m.dialogue, m.night).joinToString("|")
}
