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
import java.lang.reflect.Proxy

/** 31 Aralık ("Çok kasıyor"): a page that closes waits for no writing to the disk. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class KeptTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val kept = Kept { app.getSharedPreferences(it, Context.MODE_PRIVATE) }
    private fun file(name: String) = File(app.dataDir, "shared_prefs/$name.xml")

    /** What is asked of Android's own file, and on which thread. */
    private val asked = java.util.Collections.synchronizedList(ArrayList<Pair<String, Thread>>())

    private fun watched(name: String): SharedPreferences {
        val real = app.getSharedPreferences(name, Context.MODE_PRIVATE)
        fun call(m: java.lang.reflect.Method, on: Any, args: Array<Any?>?) = if (args == null) m.invoke(on) else m.invoke(on, *args)
        return Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences::class.java)) { _, m, args ->
            if (m.name != "edit") return@newProxyInstance call(m, real, args)
            val e = real.edit()
            Proxy.newProxyInstance(javaClass.classLoader, arrayOf(SharedPreferences.Editor::class.java)) { me, n, given ->
                asked.add(n.name to Thread.currentThread())
                val r = call(n, e, given)
                if (n.returnType == SharedPreferences.Editor::class.java) me else r
            }
        } as SharedPreferences
    }

    /**
     * Whatever went to Android's apply() is written out by the main thread as a page stops, and waited for: none of
     * LeXia's does any more. (Robolectric's own apply() writes at once, so the wait itself shows only on a real Android.)
     */
    @Test fun nothingIsWaitedForAsAPageStops() {
        val p = Kept(::watched).of("launcher")
        repeat(5) { p.edit().putString("watch", "list $it").apply() }
        assertEquals("list 4", p.getString("watch", ""))
        val end = System.nanoTime() + 5_000_000_000
        while (System.nanoTime() < end && asked.none { it.first == "commit" }) Thread.sleep(20)
        assertTrue(asked.any { it.first == "commit" })
        assertTrue(asked.none { it.first == "apply" })
        assertTrue(asked.none { it.second === Thread.currentThread() })
        // Five changes at once are one writing.
        assertEquals(1, asked.count { it.first == "commit" })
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
