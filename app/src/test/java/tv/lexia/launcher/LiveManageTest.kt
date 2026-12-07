package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaLiveSources
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** Toplu kanal yönetimi: many channels at once into favourites, out of sight, to a category, numbered, into a group. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveManageTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        LiveTv.forgetForTest()
        val p = Prefs(app)
        p.livePortal = "http://portal.test:8080/c/"
        p.liveMac = "00:1A:79:00:00:01"
        p.liveFav = ""; p.liveHiddenChannels = ""; p.liveNumbers = ""; p.liveNames = ""; p.liveGroupOf = ""; p.liveMyGroups = ""; p.liveHidden = ""
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
        LiveTv.sourcesForTest = {
            LiveTv.Sources({
                LiveTv.PortalAnswer(
                    listOf(Stalker.Genre("1", "Ulusal"), Stalker.Genre("2", "Spor")),
                    listOf("TRT 1", "Kanal D", "Show TV", "TRT Spor", "A Spor").mapIndexed { i, n ->
                        Stalker.Channel("${i + 1}", n, i + 1, "cmd${i + 1}", "", if ("Spor" in n) "2" else "1")
                    }
                )
            }, { emptyList() }, { emptyList() })
        }
        LiveTv.load(app)
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
    }

    private fun ch(key: String) = LiveTv.channels.first { it.key == key }

    @Test fun manyIntoFavouritesAndOut() {
        LiveTv.toggleFavourite(app, "p:2")
        assertEquals(2, LiveTv.favouriteAll(app, listOf("p:1", "p:2", "p:3"), on = true))
        assertEquals(listOf("p:2", "p:1", "p:3"), LiveTv.favourites(app))
        assertEquals(2, LiveTv.favouriteAll(app, listOf("p:1", "p:3"), on = false))
        assertEquals(listOf("p:2"), LiveTv.favourites(app))
    }

    @Test fun manyOutOfSight() {
        assertEquals(2, LiveTv.hideAll(app, listOf("p:1", "p:2", "p:2")))
        assertEquals(0, LiveTv.hideAll(app, listOf("p:1")))
        assertEquals(listOf("p:3", "p:4", "p:5"), LiveTv.shownChannels(app).map { it.key })
    }

    @Test fun movedToAnotherCategoryAndBack() {
        LiveTv.moveToCategory(app, listOf("p:1", "p:2"), "Spor")
        assertEquals("Spor", ch("p:1").group)
        assertEquals("Ulusal", ch("p:1").realGroup)
        assertEquals(listOf("p:1", "p:2", "p:4", "p:5"), LiveTv.channelsOf(app, "Spor").map { it.key })
        // The move outlives a new read of the list.
        LiveTv.load(app)
        assertEquals("Spor", ch("p:2").group)
        LiveTv.moveToCategory(app, listOf("p:1", "p:2"), "")
        assertEquals("Ulusal", ch("p:1").group)
        assertEquals("{}", Prefs(app).liveGroupOf)
    }

    @Test fun numberedInTheOrderChosen() {
        // A number of the owner's that another channel had: that one lets it go.
        LiveTv.renumber(app, "p:1", 102)
        assertEquals(103, LiveTv.numberFrom(app, listOf("p:5", "p:3", "p:4"), 101))
        assertEquals(101, ch("p:5").number)
        assertEquals(102, ch("p:3").number)
        assertEquals(103, ch("p:4").number)
        assertFalse(LiveTv.hasOwnNumber(app, "p:1"))
        assertEquals(1, ch("p:1").number)
        assertEquals(0, LiveTv.numberFrom(app, listOf("p:1"), 0))
    }

    @Test fun ownGroups() {
        assertEquals(2, LiveTv.addToGroup(app, "Maçlar", listOf("p:4", "p:5")))
        assertEquals(1, LiveTv.addToGroup(app, "Maçlar", listOf("p:5", "p:1")))
        assertEquals(1, LiveTv.addToGroup(app, "Akşam", listOf("p:2")))
        assertEquals(listOf("Maçlar", "Akşam"), LiveTv.myGroupNames(app))
        assertEquals(listOf("p:4", "p:5", "p:1"), LiveTv.channelsOf(app, "Maçlar").map { it.key })
        LiveTv.removeFromGroup(app, "Maçlar", listOf("p:1"))
        assertEquals(listOf("p:4", "p:5"), LiveTv.myGroup(app, "Maçlar").map { it.key })
        // A group left empty goes.
        LiveTv.removeFromGroup(app, "Akşam", listOf("p:2"))
        assertEquals(listOf("Maçlar"), LiveTv.myGroupNames(app))
        LiveTv.deleteGroup(app, "Maçlar")
        assertTrue(LiveTv.myGroupNames(app).isEmpty())
    }

    @Test fun aGroupCannotTakeATabsName() {
        assertTrue(LiveTv.groupNameTaken(app, "Favoriler"))
        assertTrue(LiveTv.groupNameTaken(app, "spor"))
        assertTrue(LiveTv.groupNameTaken(app, "Şimdi · Film"))
        assertTrue(LiveTv.groupNameTaken(app, " "))
        assertFalse(LiveTv.groupNameTaken(app, "Maçlar"))
    }

    @Test fun groupsAndMovesFollowAChannelThatBecameOneWithAnother() {
        // A provider's "Show TV" in a group and moved, before the subscription had it too.
        LiveTv.addToGroup(app, "Akşam", listOf("a:pv:show"))
        LiveTv.moveToCategory(app, listOf("a:pv:show"), "Spor")
        LiveTv.sourcesForTest = {
            LiveTv.Sources({ LiveTv.PortalAnswer(emptyList(), listOf(Stalker.Channel("3", "Show TV", 3, "cmd3", "", ""))) },
                { emptyList() }, { listOf(LeXiaLiveSources.Channel("pv", "Canlı", "show", "Show TV HD", "", "")) })
        }
        LiveTv.load(app)
        assertEquals(listOf("p:3"), LiveTv.myGroup(app, "Akşam").map { it.key })
        assertEquals("Spor", ch("p:3").group)
        assertEquals(JSONArray(listOf("p:3")).toString(), JSONArray(LiveTv.myGroups(app).single().second).toString())
    }
}
