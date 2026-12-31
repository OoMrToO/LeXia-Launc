package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import java.time.Duration

/**
 * A similar title comes in the day's list without its story (26 Aralık: 1,6 of the list's 4 MB): the film page and
 * Keşfet bring it in, and never say there is none while it is on its way.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class StoryComesTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val tale = "Uzak bir gezegende iki aile yıllar sonra yeniden karşı karşıya gelir."
    private val none = "Bu yapımın Türkçe özeti yok."

    /** Numbers no film has: the build machine can ask the real TMDB. */
    private fun title(n: Int, overview: String = "") = Pick(
        title = "Benzer $n", meta = "", overview = overview, backdrop = "/benzer$n.jpg", reason = "", trailer = "", logo = "", imdb = 0.0,
        year = "2020", genres = listOf("Dram"), runtime = 0, id = 1_999_955_000 + n, poster = "/benzerafis$n.jpg"
    )

    @Before fun setUp() {
        InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        Prefs(app).heroTrailer = false
    }

    @After fun tearDown() {
        ShadowChoreographer.setPaused(false)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
        Net.onlyHosts = null
    }

    private fun settle(times: Int = 20) = repeat(times) { Thread.sleep(20); shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(40)) }
    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()
    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)

    /** The full page of [p], laid out, before anything has come for it. */
    private fun page(p: Pick, test: (DetailActivity) -> Unit) {
        val c = Robolectric.buildActivity(DetailActivity::class.java,
            Intent(app, DetailActivity::class.java).putExtra("film", p.toJson().toString()).putExtra("full", true))
        c.create().start().postCreate(null).resume()
        val a = c.get()
        Activity::class.java.getDeclaredField("mDecor").apply { isAccessible = true }.set(a, a.window.decorView)
        Activity::class.java.getDeclaredMethod("makeVisible").apply { isAccessible = true }.invoke(a)
        try { test(a) } finally { a.finish(); c.pause().stop().destroy() }
    }

    private fun DetailActivity.answered(before: Pick, full: Pick) =
        DetailActivity::class.java.getDeclaredMethod("completed", Pick::class.java, Pick::class.java).apply { isAccessible = true }.invoke(this, before, full)

    @Test fun theFilmPageShowsTheStoryWhenItComes() = page(title(1)) { a ->
        val before = a.get("film") as Pick
        val top = a.get("storyView") as TextView
        val about = a.get("aboutStory") as TextView
        assertEquals("on its way: not said to be missing", "", about.text.toString())
        assertEquals("its place is kept, empty", View.INVISIBLE, top.visibility)
        a.answered(before, Pick.from(before.toJson().put("overview", tale)))
        settle()
        assertEquals(View.VISIBLE, top.visibility)
        assertEquals(1f, top.alpha)
        assertEquals(tale, top.text.toString())
        assertEquals(tale, about.text.toString())
    }

    @Test fun withoutAnAnswerThePageSaysThereIsNone() = page(title(2)) { a ->
        // The question comes back empty by itself.
        val end = System.currentTimeMillis() + 15_000
        while ((a.get("storyView") as TextView).visibility == View.INVISIBLE && System.currentTimeMillis() < end) settle(5)
        assertEquals(View.GONE, (a.get("storyView") as TextView).visibility)
        assertEquals(none, (a.get("aboutStory") as TextView).text.toString())
    }

    @Test fun aTitleWithItsStoryIsAsBefore() = page(title(3, tale)) { a ->
        val top = a.get("storyView") as TextView
        assertEquals(View.VISIBLE, top.visibility)
        assertEquals(tale, top.text.toString())
        settle(60)
        assertEquals(View.VISIBLE, top.visibility)
        assertEquals(tale, (a.get("aboutStory") as TextView).text.toString())
    }

    @Test fun theStoryIsAskedForOnce() {
        val p = title(4)
        Preload.keep(Pick.from(p.toJson().put("overview", tale)))
        assertEquals(tale, Preload.story(p))
        assertEquals("its own stands", "Kendi özeti.", Preload.story(title(4, "Kendi özeti.")))
        assertEquals("", Preload.story(title(5)))
    }

    @Test fun kesfetBringsTheStoryIn() {
        val p = title(6)
        val o = org.json.JSONObject().put("date", "2026-12-26")
        for (row in listOf("picks", "platforms", "top10tv", "cinema")) o.put(row, org.json.JSONArray((10..16).map { title(it, "Başka bir özet.").toJson().put("type", "tv").put("backdrop", "/b$it.jpg") }))
        PickFile.file(app).writeText(o.toString())
        PickFile.wrote(app, o)
        val a = Robolectric.buildActivity(ExploreActivity::class.java, android.content.Intent(ApplicationProvider.getApplicationContext<Application>(), ExploreActivity::class.java).putExtra(ExploreActivity.EXTRA_TAB, "tv")).setup().get()
        try {
            settle(40)
            val stage = a.get("stage") as ExploreStage
            val story = stage.get("story") as TextView
            stage.enterShowcase()
            fun go(p: Pick) = ExploreStage::class.java.getDeclaredMethod("show", Pick::class.java).apply { isAccessible = true }.invoke(stage, p)
            go(p)
            settle(60)
            assertFalse("nothing known of it yet", story.isShown)
            Preload.keep(Pick.from(p.toJson().put("overview", tale)))
            go(title(12, "Başka bir özet."))
            settle(40)
            go(p)
            settle(60)
            assertTrue(story.isShown)
            assertEquals(tale, story.text.toString())
        } finally {
            a.finish()
            PickFile.file(app).delete()
        }
    }
}
