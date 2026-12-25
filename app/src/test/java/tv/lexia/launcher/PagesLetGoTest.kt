package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer
import java.io.File
import java.lang.ref.Reference
import java.lang.ref.WeakReference
import java.lang.reflect.Modifier
import java.time.Duration
import java.util.IdentityHashMap

/** LeXia stays open for days: a page that was closed is let go, with its pictures. One that is not is named with what holds it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PagesLetGoTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val looper get() = shadowOf(Looper.getMainLooper())

    private fun film(id: Int) = Pick(
        title = "Film $id", meta = "", overview = "Bir hikâye.", backdrop = "/b$id.jpg", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2020", genres = listOf("Dram"), runtime = 100, poster = "/p$id.jpg", id = id, where = listOf("Netflix")
    )

    @Before fun offline() {
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        // As many frames as the TV draws; the test framework's own is a thousand a second.
        // They come as the clock goes: by themselves, "until all is quiet" never ended (the film's bar always runs).
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val films = JSONArray().apply { for (i in 1..12) put(film(i).toJson()) }
        File(app.filesDir, "pick.json").writeText(JSONObject().put("picks", films).put("platforms", films).put("cinema", films).toString())
        Prefs(app).watchlist = (1..5).map { film(it) }
    }
    @After fun back() { Net.onlyHosts = null; ShadowChoreographer.setPaused(false); ShadowChoreographer.setFrameDelay(Duration.ofMillis(1)) }

    private fun <A : Activity> closed(cls: Class<A>, extra: Pair<String, String>?): WeakReference<Activity> {
        val intent = Intent(app, cls)
        extra?.let { intent.putExtra(it.first, it.second) }
        val c = Robolectric.buildActivity(cls, intent).setup()
        repeat(10) { looper.idleFor(Duration.ofMillis(200)); Thread.sleep(10) }
        c.get().finish()
        c.pause().stop().destroy()
        looper.idleFor(Duration.ofSeconds(1))
        return WeakReference(c.get())
    }

    private fun settle(left: () -> Int) {
        val end = System.currentTimeMillis() + 6_000
        do {
            looper.idleFor(Duration.ofSeconds(5))
            System.gc(); System.runFinalization(); Thread.sleep(60)
        } while (left() > 1 && System.currentTimeMillis() < end)
    }

    /** The way from LeXia's own lasting objects, or a job still waiting on the main thread, to [page]. */
    private fun holder(page: Any): String {
        val way = IdentityHashMap<Any, String>()
        val open = ArrayDeque<Any>()
        fun add(v: Any?, name: String) {
            if (v == null || v is Reference<*> || v is String || v is Number || v is Class<*> || v is ClassLoader || way.containsKey(v)) return
            way[v] = name
            open.add(v)
        }
        File("src/main/java/tv/lexia/launcher").listFiles().orEmpty().filter { it.extension == "kt" }
            .flatMap { listOf(it.nameWithoutExtension, it.nameWithoutExtension + "Kt", it.nameWithoutExtension + "\$Companion") }
            .forEach { n ->
                val c = try { Class.forName("tv.lexia.launcher.$n") } catch (_: Throwable) { return@forEach }
                for (f in c.declaredFields) if (Modifier.isStatic(f.modifiers)) try { f.isAccessible = true; add(f.get(null), "$n.${f.name}") } catch (_: Throwable) { }
            }
        add(Looper.getMainLooper(), "main")
        var seen = 0
        while (open.isNotEmpty() && seen++ < 400_000) {
            val v = open.removeFirst()
            val at = way.getValue(v)
            if (v === page) return at
            when (v) {
                is Array<*> -> v.forEach { add(it, "$at[]") }
                is Map<*, *> -> try { v.entries.toList().forEach { add(it.key, "$at{}"); add(it.value, "$at{}") } } catch (_: Throwable) { }
                is Collection<*> -> try { v.toList().forEach { add(it, "$at[]") } } catch (_: Throwable) { }
                else -> {
                    var c: Class<*>? = v.javaClass
                    while (c != null && c != Any::class.java) {
                        for (f in c.declaredFields) if (!Modifier.isStatic(f.modifiers) && !f.type.isPrimitive)
                            try { f.isAccessible = true; add(f.get(v), "$at.${f.name}") } catch (_: Throwable) { }
                        c = c.superclass
                    }
                }
            }
        }
        return "not LeXia's own objects"
    }

    @Test fun aClosedPageIsLetGo() {
        val json = film(77).toJson().toString()
        val pages: List<Pair<Class<out Activity>, Pair<String, String>?>> = listOf(
            DetailActivity::class.java to ("film" to json),
            ExploreActivity::class.java to null,
            SearchActivity::class.java to null,
            PersonActivity::class.java to ("name" to "Tim Robbins"),
            WatchHistoryActivity::class.java to null,
            WeekendActivity::class.java to null,
            CalendarActivity::class.java to null,
            PlatformMonthActivity::class.java to null,
            PosterWallActivity::class.java to null,
            LookActivity::class.java to ("pick" to json),
            MediaSourcePickerActivity::class.java to ("media.pick" to json),
            SettingsActivity::class.java to null,
            HomeGuideActivity::class.java to null,
        )
        val held = ArrayList<String>()
        for ((cls, extra) in pages) {
            val refs = List(4) { closed(cls, extra) }
            settle { refs.count { it.get() != null } }
            // The test framework may hold the very last one.
            val alive = refs.mapNotNull { it.get() }
            if (alive.size > 1) held.add("${cls.simpleName}: ${alive.size}/4, ${holder(alive.first())}")
        }
        println("PagesLetGoTest: ${pages.size} pages, held: $held")
        assertTrue(held.joinToString("\n"), held.isEmpty())
    }
}
