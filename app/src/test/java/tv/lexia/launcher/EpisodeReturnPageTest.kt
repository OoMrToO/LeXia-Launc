package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The series page back from the player (EpisodeReturn), with a fixed episode list instead of the
 * network: the same episode, the next one, the next season, and a start from "Devam et".
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class EpisodeReturnPageTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val series = Pick(
        title = "Deneme Dizisi", meta = "", overview = "Bir dizi.", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 8.0, year = "2024", genres = listOf("Dram"), runtime = 45, kind = "tv", id = 4242, imdbId = "tt9"
    )
    private val episodes = (1..2).flatMap { s ->
        (1..4).map { e -> MediaEpisode("tt9:$s:$e", "Bölüm adı $s-$e", s, e, released = "2024-0$s-1$e", runtime = 45) }
    }
    private val store get() = MediaPlaybackStore(app)

    @Before fun fixedList() {
        DetailActivity.episodeSource = { episodes }
        store.saveLast(series.key, "tt9:1:2")
    }

    @After fun network() {
        DetailActivity.episodeSource = null
        org.robolectric.shadows.ShadowChoreographer.setPaused(false)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(1))
    }

    private fun settle(ms: Long = 1_500) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(25)
        }
    }

    private fun page(check: (ActivityScenario<DetailActivity>) -> Unit) {
        val intent = Intent(app, DetailActivity::class.java).putExtra("film", series.toJson().toString()).putExtra("full", true)
        ActivityScenario.launch<DetailActivity>(intent).use { scenario ->
            settle()
            // A TV has no touch mode: everything focusable takes the remote's focus.
            scenario.onActivity { a ->
                fun walk(v: View) {
                    if (v.isFocusable) v.isFocusableInTouchMode = true
                    if (v is ViewGroup) for (i in 0 until v.childCount) walk(v.getChildAt(i))
                }
                walk(a.window.decorView)
            }
            check(scenario)
        }
    }

    private fun card(a: DetailActivity, id: String): View? = a.window.decorView.findViewWithTag("episode:$id")

    private fun focusCard(scenario: ActivityScenario<DetailActivity>, id: String) = scenario.onActivity { a ->
        val c = card(a, id)!!
        c.isFocusableInTouchMode = true
        c.requestFocus()
        assertEquals("episode:$id", a.window.decorView.findFocus()?.tag)
    }

    /** Leaves the page for the player and comes back with [lastNow] as the episode played last. */
    private fun throughThePlayer(scenario: ActivityScenario<DetailActivity>, lastNow: String?) {
        scenario.moveToState(Lifecycle.State.STARTED)
        if (lastNow != null) store.saveLast(series.key, lastNow)
        scenario.moveToState(Lifecycle.State.RESUMED)
        settle(500)
    }

    private fun focused(scenario: ActivityScenario<DetailActivity>): Any? {
        var tag: Any? = null
        scenario.onActivity { tag = it.window.decorView.findFocus()?.tag }
        return tag
    }

    @Test fun theSameEpisodeKeepsItsCard() = page { scenario ->
        focusCard(scenario, "tt9:1:2")
        throughThePlayer(scenario, null)
        assertEquals("episode:tt9:1:2", focused(scenario))
    }

    @Test fun thePlayerWentOnToTheNextEpisode() = page { scenario ->
        focusCard(scenario, "tt9:1:2")
        throughThePlayer(scenario, "tt9:1:4")
        assertEquals("episode:tt9:1:4", focused(scenario))
    }

    @Test fun thePlayerWentOnIntoTheNextSeason() = page { scenario ->
        focusCard(scenario, "tt9:1:4")
        throughThePlayer(scenario, "tt9:2:1")
        assertEquals("episode:tt9:2:1", focused(scenario))
        // The season shown is the second: its cards, not the first's.
        scenario.onActivity { a ->
            assertNotNull(card(a, "tt9:2:3"))
            assertNull(card(a, "tt9:1:1"))
        }
    }

    /** From the first season's ninth episode up to "2. Sezon": its row stood in the middle, and changed in one jump (25 Aralık). */
    @Test fun anotherSeasonComesInFromItsFirstEpisode() {
        DetailActivity.episodeSource = { (1..2).flatMap { s -> (1..12).map { e -> MediaEpisode("tt9:$s:$e", "Bölüm $s-$e", s, e, released = "2024-0$s-1${e % 10}", runtime = 45) } } }
        page { scenario ->
            focusCard(scenario, "tt9:1:9")
            settle(900)
            fun row(a: DetailActivity) = generateSequence(card(a, if (card(a, "tt9:2:1") != null) "tt9:2:1" else "tt9:1:1")!!.parent) { it.parent }.first { it is GlideRow } as GlideRow
            scenario.onActivity { a ->
                org.junit.Assert.assertTrue("the row is on its way", row(a).scrollX > 0)
                val chip = a.window.decorView.findViewWithTag<View>("season:2")
                chip.isFocusableInTouchMode = true
                // The screen's frames follow the clock the test moves.
                org.robolectric.shadows.ShadowChoreographer.setPaused(true)
                org.robolectric.shadows.ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
                chip.performClick()
                repeat(4) { shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16)) }
                assertEquals("from the first episode", 0, row(a).scrollX)
                val col = card(a, "tt9:2:1")!!.parent as View
                org.junit.Assert.assertTrue("it flows in: ${col.translationX} ${col.alpha}", col.translationX > 0f)
            }
            settle(900)
            scenario.onActivity { a ->
                val col = card(a, "tt9:2:1")!!.parent as View
                assertEquals(0f, col.translationX, 0f)
                assertEquals(1f, col.alpha, 0f)
                assertNull(card(a, "tt9:1:9"))
                assertEquals("season:2", a.window.decorView.findFocus()?.tag)
            }
        }
    }

    @Test fun startedElsewhereTheFocusStaysThere() = page { scenario ->
        var start: View? = null
        scenario.onActivity { a ->
            // A focusable view outside the episode row (as "Devam et").
            start = generateSequence(listOf<View>(a.window.decorView)) { level ->
                level.flatMap { v -> if (v is ViewGroup) (0 until v.childCount).map(v::getChildAt) else emptyList() }.takeIf { it.isNotEmpty() }
            }.flatten().first { it is android.widget.TextView && it.isFocusable && it.isShown && (it.tag as? String)?.startsWith("episode:") != true && it.requestFocus() }
        }
        val before = focused(scenario)
        throughThePlayer(scenario, "tt9:2:3")
        scenario.onActivity { a -> assertEquals(start, a.window.decorView.findFocus()) }
        assertEquals(before, focused(scenario))
    }

    @Test fun aRebuiltPageOpensTheSeasonWatchedLast() {
        store.saveLast(series.key, "tt9:2:2")
        page { scenario ->
            scenario.recreate()
            settle()
            scenario.onActivity { a ->
                assertNotNull(card(a, "tt9:2:2"))
                assertNull(card(a, "tt9:1:1"))
            }
        }
    }
}
