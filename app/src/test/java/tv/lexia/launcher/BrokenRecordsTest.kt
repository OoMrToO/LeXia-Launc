package tv.lexia.launcher

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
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
import java.security.MessageDigest

/**
 * A record cut off or written by an older LeXia (power gone mid-write, a full disk) is read as
 * nothing, never as a crash at every start, and the next write works again.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], application = Application::class)
class BrokenRecordsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun pick(title: String, kind: String = "movie") = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 8.0, year = "2023", genres = listOf("Dram"), runtime = 120, poster = "", kind = kind
    )

    private fun stream(url: String) = MediaStream(
        addonName = "Site", name = "Site 1080p", description = "", url = url,
        headers = emptyMap(), subtitles = emptyList(), fileName = "", sizeBytes = 0
    )

    @Test
    fun brokenWatchHistoryAndTaste() {
        app.getSharedPreferences(WatchHistory.FILE, Context.MODE_PRIVATE).edit()
            .putString("titles", "[{\"pick\": {\"title\"").putString("finishes", "bozuk").commit()
        app.getSharedPreferences("taste", Context.MODE_PRIVATE).edit().putString("tastePlays", "{yarım").commit()
        val history = WatchHistory(app)
        assertTrue(history.entries().isEmpty())
        assertTrue(history.finishes().isEmpty())
        assertTrue(Taste.plays(app).isEmpty())
        // Written again from nothing.
        history.played(pick("Film"))
        history.finished(pick("Film"), "tt3")
        assertEquals(1, history.entries().size)
        assertEquals(1, history.finishes().size)
        assertEquals(1, Taste.plays(app).size)
    }

    @Test
    fun brokenSourceFiles() {
        val memory = SourceMemory(app)
        memory.keep("tt4", listOf(stream("https://example.com/a.m3u8")))
        memory.playedFrom("tt4", stream("https://example.com/a.m3u8"))
        // Every kept file cut off.
        listOf(File(app.cacheDir, "sources"), File(app.filesDir, "last_source")).forEach { dir ->
            dir.listFiles()?.forEach { it.writeText("{\"at\": 1, \"streams\": [") }
        }
        assertTrue(memory.kept("tt4").isEmpty())
        assertNull(memory.lastPlayed("tt4"))
        // The sites' record unreadable: every site is new again, and learning goes on.
        app.getSharedPreferences("source_memory", Context.MODE_PRIVATE).edit().putString("stats", "[[bozuk").commit()
        assertEquals(0.5, memory.trust("Site"), 0.0)
        memory.played("Site")
        assertTrue(memory.trust("Site") > 0.5)
    }

    @Test
    fun brokenSeasonRecord() {
        val store = MediaPlaybackStore(app)
        val series = pick("Dizi", kind = "tv")
        // The record's own name, as MediaPlaybackStore makes it.
        val prefix = "item_" + MessageDigest.getInstance("SHA-256").digest(series.key.toByteArray())
            .take(12).joinToString("") { "%02x".format(it) }
        app.getSharedPreferences(MediaPlaybackStore.FILE_NAME, Context.MODE_PRIVATE).edit()
            .putString("${prefix}_seasons", "1:x,abc,2:8,:,3").commit()
        assertEquals(mapOf(2 to 8), store.seasons(series.key))
        assertEquals("tt5:1:4", WatchMarks.next(store, series.key, "tt5:1:3"))
        assertEquals("tt5:2:6", WatchMarks.next(store, series.key, "tt5:2:5"))
    }

    @Test
    fun aBrokenPictureOnDiskIsFetchedAgain() {
        val dir = File(app.cacheDir, "pictures-test").apply { mkdirs() }
        Net.diskCache = dir
        val address = "https://image.tmdb.org/t/p/w342/yok.jpg"
        // The file name Net keeps a picture under.
        val file = File(dir, address.hashCode().toUInt().toString(16) + "_" + address.length)
        file.writeBytes(ByteArray(64) { 7 })
        assertTrue(Net.onDisk(address))
        assertNull(Net.bitmap(address, 200, true))
        assertFalse(Net.onDisk(address))
        Net.diskCache = null
    }
}
