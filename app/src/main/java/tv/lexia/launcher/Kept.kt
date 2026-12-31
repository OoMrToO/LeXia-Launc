package tv.lexia.launcher

import android.content.SharedPreferences
import android.os.Handler
import android.os.Looper
import java.util.Collections
import java.util.WeakHashMap
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * LeXia's settings and records, kept without the screen ever waiting for the disk (31 Aralık, "Çok kasıyor").
 *
 * Android's own `apply()` only seems to write in the background: whatever it still has to write when a page stops,
 * the main thread writes itself, there and then, and waits for the disk to say it is done. It does not matter which
 * thread asked for it. A file is always written whole, and Listem, "Son baktıkların" and the history make theirs half
 * a megabyte and more: every film page opened wrote it anew, just as the page slid in.
 *
 * Here a change is seen at once by everybody, as before, and goes to the disk on a quiet thread of its own a moment
 * later; many changes at once go together. The files and what is in them stay Android's, so nothing has to be moved.
 * `commit()` still answers only once everything is on the disk. [open]: Android's own file of that name.
 */
internal class Kept(private val open: (String) -> SharedPreferences) {
    private val files = HashMap<String, Page>()

    fun of(name: String): SharedPreferences = synchronized(files) { files.getOrPut(name) { Page(open(name)) } }

    /** Everything still waiting goes to the disk now, on this thread. */
    fun flush() {
        for (f in synchronized(files) { files.values.toList() }) f.write()
    }

    private class Page(private val disk: SharedPreferences) : SharedPreferences {
        private val lock = Any()
        private var read: HashMap<String, Any>? = null
        /** What the disk does not have yet: each name with its new value, or [GONE]; [wiped]: all before it goes first. */
        private var waiting = HashMap<String, Any>()
        private var wiped = false
        private var due = false
        private val writing = Any()
        private val listeners = Collections.newSetFromMap(WeakHashMap<SharedPreferences.OnSharedPreferenceChangeListener, Boolean>())

        /** All of it, under [lock]. The first one to ask waits for Android to have read the file. */
        private fun now(): HashMap<String, Any> = read ?: HashMap<String, Any>().also { m ->
            for ((k, v) in disk.all) if (v != null) m[k] = v
            read = m
        }

        private fun get(key: String?): Any? = synchronized(lock) { now()[key] }

        override fun getAll(): MutableMap<String, *> = synchronized(lock) { HashMap(now()) }
        override fun contains(key: String?) = get(key) != null
        override fun getString(key: String?, d: String?): String? = get(key) as String? ?: d
        @Suppress("UNCHECKED_CAST")
        override fun getStringSet(key: String?, d: MutableSet<String>?): MutableSet<String>? = get(key) as MutableSet<String>? ?: d
        override fun getInt(key: String?, d: Int): Int = get(key) as Int? ?: d
        override fun getLong(key: String?, d: Long): Long = get(key) as Long? ?: d
        override fun getFloat(key: String?, d: Float): Float = get(key) as Float? ?: d
        override fun getBoolean(key: String?, d: Boolean): Boolean = get(key) as Boolean? ?: d

        override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {
            if (l != null) synchronized(lock) { listeners.add(l) }
        }

        override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener?) {
            synchronized(lock) { listeners.remove(l) }
        }

        override fun edit(): SharedPreferences.Editor = Change()

        private inner class Change : SharedPreferences.Editor {
            private val puts = LinkedHashMap<String, Any>()
            private var clear = false

            private fun put(key: String?, v: Any?) = apply { synchronized(puts) { if (key != null) puts[key] = v ?: GONE } }

            override fun putString(key: String?, v: String?) = put(key, v)
            override fun putStringSet(key: String?, v: MutableSet<String>?) = put(key, v?.let { HashSet(it) })
            override fun putInt(key: String?, v: Int) = put(key, v)
            override fun putLong(key: String?, v: Long) = put(key, v)
            override fun putFloat(key: String?, v: Float) = put(key, v)
            override fun putBoolean(key: String?, v: Boolean) = put(key, v)
            override fun remove(key: String?) = put(key, null)
            override fun clear() = apply { synchronized(puts) { clear = true } }

            override fun apply() {
                take()
                later()
            }

            override fun commit(): Boolean {
                take()
                return write()
            }

            /** The change is everybody's from here on. What is the same as before is no change: its text stays the very same one. */
            private fun take() {
                val changed = ArrayList<String?>()
                val tell = synchronized(lock) {
                    val m = now()
                    synchronized(puts) {
                        if (clear && m.isNotEmpty()) {
                            m.clear()
                            waiting.clear()
                            wiped = true
                            changed.add(null)
                        }
                        clear = false
                        for ((k, v) in puts) {
                            if (v === GONE) { if (m.remove(k) == null) continue }
                            else if (m[k] == v) continue
                            else m[k] = v
                            waiting[k] = v
                            changed.add(k)
                        }
                        puts.clear()
                    }
                    if (changed.isEmpty()) emptyList() else listeners.toList()
                }
                if (tell.isEmpty()) return
                val say = Runnable { for (k in changed) for (l in tell) l.onSharedPreferenceChanged(this@Page, k) }
                if (Looper.myLooper() == Looper.getMainLooper()) say.run() else Handler(Looper.getMainLooper()).post(say)
            }
        }

        private fun later() {
            synchronized(lock) {
                if (due || (waiting.isEmpty() && !wiped)) return
                due = true
            }
            writer.schedule({ try { write() } catch (_: Exception) {} }, TOGETHER_MS, TimeUnit.MILLISECONDS)
        }

        /** What waits goes to the disk on this thread; false when the disk would not take it (it goes with the next change). */
        fun write(): Boolean = synchronized(writing) {
            val e = disk.edit()
            synchronized(lock) {
                due = false
                if (waiting.isEmpty() && !wiped) return true
                if (wiped) e.clear()
                for ((k, v) in waiting) when (v) {
                    GONE -> e.remove(k)
                    is String -> e.putString(k, v)
                    is Int -> e.putInt(k, v)
                    is Long -> e.putLong(k, v)
                    is Float -> e.putFloat(k, v)
                    is Boolean -> e.putBoolean(k, v)
                    is Set<*> -> @Suppress("UNCHECKED_CAST") e.putStringSet(k, v as Set<String>)
                }
                waiting = HashMap()
                wiped = false
            }
            e.commit()
        }
    }

    companion object {
        private val GONE = Any()
        /** Changes this close together are written once. */
        private const val TOGETHER_MS = 100L
        private val writer = Executors.newSingleThreadScheduledExecutor(Perf.quietThreads("disk"))

        /** The web engine keeps its own files its own way. */
        fun ours(name: String?) = name != null && !name.startsWith("WebView")
    }
}
