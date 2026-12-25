package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Devam et" starts the film or episode again from the source it last played on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SourceMemoryTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Test
    fun remembersTheLastSourcePerTitle() {
        val memory = SourceMemory(app)
        val stream = MediaStream(
            addonName = "Vidmody",
            name = "Vidmody - 1080p",
            description = "Türkçe dublaj",
            url = "https://example.com/film.m3u8",
            headers = mapOf("Referer" to "https://example.com/"),
            subtitles = listOf(MediaSubtitle("https://example.com/tr.srt", "tr", "Türkçe")),
            fileName = "",
            sizeBytes = 0
        )
        assertNull(memory.lastPlayed("tt1234567"))
        memory.playedFrom("tt1234567", stream)
        val back = memory.lastPlayed("tt1234567")!!
        assertEquals(stream.url, back.url)
        assertEquals("https://example.com/", back.headers["Referer"])
        assertEquals("tr", back.subtitles.single().language)
        // Its address counts as still good only for a few hours ("Devam et" searches afresh after that).
        assertEquals(stream.url, memory.lastPlayed("tt1234567", SourceMemory.FRESH_MS)!!.url)
        assertNull(memory.lastPlayed("tt1234567", -1))
        assertEquals(stream.url, memory.lastPlayed("tt1234567")!!.url)
        // Another episode keeps its own.
        assertNull(memory.lastPlayed("tt1234567:1:2"))
        memory.forgetPlayed("tt1234567")
        assertNull(memory.lastPlayed("tt1234567"))
    }

    /** 25 Aralık: a copy that said 1080p and played 720p is shown as 720p the next time; only for that film and site. */
    @Test
    fun theSeenPictureIsKept() {
        val memory = SourceMemory(app)
        assertEquals(0, memory.pictureSeen("tt1", "Site", 1080))
        memory.sawPicture("tt1", "Site", 1080, 720)
        assertEquals(720, memory.pictureSeen("tt1", "site ", 1080))
        assertEquals(0, memory.pictureSeen("tt2", "Site", 1080))
        assertEquals(0, memory.pictureSeen("tt1", "Site", 2160))
        repeat(320) { memory.sawPicture("x$it", "Site", 1080, 1080) }
        assertEquals("the oldest leave", 0, memory.pictureSeen("tt1", "Site", 1080))
        assertEquals(1080, memory.pictureSeen("x319", "Site", 1080))
        // The words the site gave in its own field are kept with the source.
        memory.playedFrom("tt3", MediaStream("A", "Site", "", "https://example.com/f.mp4", emptyMap(), emptyList(), quality = "720p"))
        assertEquals(720, memory.lastPlayed("tt3")!!.tags.resolution)
    }

    /** It kept stopping, or its site has been failing: "Devam et" opens another. */
    @Test
    fun whatGaveTroubleIsNotGoneBackTo() {
        val memory = SourceMemory(app)
        val stream = MediaStream("Vidmody", "Vidmody - 1080p", "", "https://example.com/film.m3u8", emptyMap(), emptyList())
        assertFalse("nothing is known", memory.troubled("tt1", "Vidmody"))
        memory.playedFrom("tt1", stream)
        assertFalse(memory.troubled("tt1", "Vidmody"))
        memory.playedFrom("tt1", stream, rough = true)
        assertTrue(memory.troubled("tt1", "Vidmody"))
        assertEquals("still there, for when nothing else is", stream.url, memory.lastPlayed("tt1")!!.url)
        assertFalse("another film from the same site", memory.troubled("tt2", "Vidmody"))
        // The next evening it played well.
        memory.playedFrom("tt1", stream)
        assertFalse(memory.troubled("tt1", "Vidmody"))
        repeat(2) { memory.failed("Vidmody") }
        assertTrue("sitting out a time out", memory.troubled("tt2", "Vidmody"))
    }

    /** One play's stops: the source's fault, unless the other sites stopped as much around it. */
    @Test
    fun aPlayThatKeptStopping() {
        val min = 60_000L
        val now = System.currentTimeMillis()
        val memory = SourceMemory(app)
        assertTrue(memory.stopping("Site", 20 * min, 10, 3 * min, now))
        assertTrue("given up on at once", memory.stopping("Site", 20_000L, 3, 18_000L, now))
        assertFalse(memory.stopping("Site", 60 * min, 1, 5_000L, now))
        assertFalse("one wait says nothing", memory.stopping("Site", 20_000L, 1, 9_000L, now))
        memory.playback("Site", 30 * min, 12, 4 * min, now - 20 * min)
        assertTrue("its own evening is no excuse", memory.stopping("site ", 20 * min, 10, 3 * min, now))
        memory.playback("Diğer", 30 * min, 12, 4 * min, now - 20 * min)
        assertFalse("the connection", memory.stopping("Site", 20 * min, 10, 3 * min, now))
    }

    /** "Hızlı açılıyor": learnt from how long each site took to start, leaning on the latest tries. */
    @Test
    fun learnsWhichSitesStartFast() {
        val memory = SourceMemory(app)
        org.junit.Assert.assertFalse(memory.fast("Vidmody"))
        memory.started("Vidmody", 3_000)
        org.junit.Assert.assertTrue(memory.fast("vidmody"))
        memory.started("Yavaş", 14_000)
        org.junit.Assert.assertFalse(memory.fast("Yavaş"))
        // Got quicker: after a few fast starts it counts as fast.
        repeat(4) { memory.started("Yavaş", 2_000) }
        org.junit.Assert.assertTrue(memory.fast("Yavaş"))
        // A value that cannot be a start time is ignored.
        memory.started("Vidmody", 500_000)
        assertEquals(3_000L, memory.startMs("Vidmody"))
    }

    /** A site's record: failures pull it down, later plays bring it back; never tried says nothing. */
    @Test
    fun learnsWhichSitesPlay() {
        val memory = SourceMemory(app)
        // First seen: neither good nor bad, no label.
        assertEquals(0.5, memory.trust("Yeni"), 0.0)
        org.junit.Assert.assertFalse(memory.proven("Yeni"))
        org.junit.Assert.assertFalse(memory.unreliable("Yeni"))
        org.junit.Assert.assertFalse(memory.playedLately("Yeni"))
        // Played before: trusted, "Daha önce sorunsuz çalıştı" after two plays, played lately.
        memory.played("İyi")
        org.junit.Assert.assertFalse(memory.proven("İyi"))
        memory.played("iyi")
        memory.played("İyi")
        org.junit.Assert.assertTrue(memory.proven("İyi"))
        org.junit.Assert.assertTrue(memory.playedLately("İyi"))
        // Failing again and again: unreliable, never "proven".
        repeat(4) { memory.failed("Bozuk") }
        org.junit.Assert.assertTrue(memory.unreliable("Bozuk"))
        org.junit.Assert.assertFalse(memory.proven("Bozuk"))
        // Fixed later: its plays bring it back up.
        repeat(8) { memory.played("Bozuk") }
        org.junit.Assert.assertFalse(memory.unreliable("Bozuk"))
        org.junit.Assert.assertTrue(memory.trust("Bozuk") > 0.5)
    }

    /** Records kept before "when it last played" was added still read, and grow the new field. */
    @Test
    fun readsOldRecords() {
        app.getSharedPreferences("source_memory", android.content.Context.MODE_PRIVATE).edit()
            .putString("stats", "{\"eski\":[5,1]}").commit()
        val memory = SourceMemory(app)
        assertEquals(0.8, memory.trust("Eski"), 0.0)
        assertEquals(0L, memory.lastPlayedAt("Eski"))
        org.junit.Assert.assertTrue(memory.proven("Eski"))
        memory.played("Eski")
        org.junit.Assert.assertTrue(memory.lastPlayedAt("Eski") > 0)
        assertEquals(0.8, memory.trust("Eski"), 0.0)
    }
}
