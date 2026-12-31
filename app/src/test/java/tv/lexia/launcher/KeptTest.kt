package tv.lexia.launcher

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** 31 Aralık ("Çok kasıyor"): a page that closes waits for no writing to the disk. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeptTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val kept = Kept { app.getSharedPreferences(it, Context.MODE_PRIVATE) }
    private fun file(name: String) = File(app.dataDir, "shared_prefs/$name.xml")

    /** What Android makes the main thread write out, or wait for, as a page stops. */
    private fun waiting() = Class.forName("android.app.QueuedWork").getMethod("hasPendingWork").invoke(null) as Boolean

    /** The disk is busy with something else for as long as [then] runs, as it is on the TV. */
    private fun whileBusy(then: () -> Unit) {
        val begun = CountDownLatch(1)
        val end = CountDownLatch(1)
        Class.forName("android.app.QueuedWork").getMethod("queue", Runnable::class.java, Boolean::class.javaPrimitiveType)
            .invoke(null, Runnable { begun.countDown(); end.await(20, TimeUnit.SECONDS) }, false)
        assertTrue(begun.await(10, TimeUnit.SECONDS))
        try { then() } finally { end.countDown() }
    }

    @Test fun androidsOwnWritingIsWaitedForAsAPageStops() = whileBusy {
        app.getSharedPreferences("plain", Context.MODE_PRIVATE).edit().putString("a", "1").apply()
        assertTrue(waiting())
    }

    @Test fun nothingIsWaitedForAsAPageStops() = whileBusy {
        val p = kept.of("launcher")
        repeat(5) { p.edit().putString("watch", "list $it").apply() }
        assertFalse(waiting())
        assertEquals("list 4", p.getString("watch", ""))
        kept.flush()
        assertFalse(waiting())
        assertTrue("list 4" in file("launcher").readText())
    }

    @Test fun writtenByItselfAMomentLater() {
        kept.of("launcher").edit().putInt("n", 7).apply()
        val end = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < end && !(file("launcher").exists() && "\"n\"" in file("launcher").readText())) Thread.sleep(20)
        assertTrue("\"n\"" in file("launcher").readText())
    }

    /** A new run of LeXia finds everything: each kind, what was taken out, and what stood there before. */
    @Test fun theNextRunFindsAll() {
        app.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString("old", "stays").putString("out", "x").commit()
        val p = kept.of("launcher")
        p.edit().putString("s", "ş \"<&>").putInt("i", 1).putLong("l", 2L).putFloat("f", 3f).putBoolean("b", true)
            .putStringSet("set", setOf("a", "b")).remove("out").apply()
        kept.flush()
        val next = Kept { app.getSharedPreferences(it, Context.MODE_PRIVATE) }.of("launcher")
        assertEquals("stays", next.getString("old", ""))
        assertEquals("ş \"<&>", next.getString("s", ""))
        assertEquals(1, next.getInt("i", 0))
        assertEquals(2L, next.getLong("l", 0))
        assertEquals(3f, next.getFloat("f", 0f))
        assertTrue(next.getBoolean("b", false))
        assertEquals(setOf("a", "b"), next.getStringSet("set", null))
        assertFalse(next.contains("out"))
        assertEquals(p.all, next.all)
    }

    @Test fun clearGoesFirstWhateverTheOrder() {
        val p = kept.of("launcher")
        p.edit().putString("a", "1").putString("b", "2").apply()
        p.edit().putString("c", "3").clear().apply()
        assertEquals(mapOf("c" to "3"), p.all)
        kept.flush()
        assertEquals(mapOf("c" to "3"), app.getSharedPreferences("launcher", Context.MODE_PRIVATE).all)
    }

    @Test fun commitIsOnTheDiskWhenItAnswers() {
        val p = kept.of("launcher")
        p.edit().putString("a", "earlier").apply()
        assertTrue(p.edit().putString("b", "now").commit())
        val text = file("launcher").readText()
        assertTrue("earlier" in text && "now" in text)
    }

    /** The lists are parsed once for as long as the very same text stands ([Prefs]). */
    @Test fun theSameTextStaysTheSameOne() {
        val p = kept.of("launcher")
        p.edit().putString("watch", String(CharArray(3) { 'a' })).apply()
        val first = p.getString("watch", null)
        p.edit().putString("watch", String(CharArray(3) { 'a' })).putInt("n", 1).apply()
        kept.flush()
        assertSame(first, p.getString("watch", null))
    }

    @Test fun oneFileIsOneForAll() {
        assertSame(kept.of("launcher"), kept.of("launcher"))
        assertNull(kept.of("other").getString("a", null))
    }

    @Test fun listenersHearWhatChanged() {
        val p = kept.of("launcher")
        val heard = ArrayList<String?>()
        val l = SharedPreferences.OnSharedPreferenceChangeListener { _, k -> heard.add(k) }
        p.registerOnSharedPreferenceChangeListener(l)
        p.edit().putInt("a", 1).apply()
        p.edit().putInt("a", 1).putInt("b", 2).apply()
        assertEquals(listOf<String?>("a", "b"), heard)
    }

    /** Many threads at once: none of what they keep is lost. */
    @Test fun manyAtOnce() {
        val p = kept.of("launcher")
        (0 until 8).map { t -> Thread { repeat(50) { p.edit().putInt("k$t-$it", it).apply() } }.also { it.start() } }.forEach { it.join() }
        kept.flush()
        assertEquals(400, app.getSharedPreferences("launcher", Context.MODE_PRIVATE).all.size)
    }
}
