package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File

/** Canlı TV's Toplu düzenle on screen: OK marks cards (no player opens), Back ends it, the own group is a tab. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LiveManageScreenTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        LiveTv.forgetForTest()
        val p = Prefs(app)
        p.livePortal = "http://portal.test:8080/c/"
        p.liveMac = "00:1A:79:00:00:01"
        p.liveFav = ""; p.liveHiddenChannels = ""; p.liveMyGroups = ""; p.liveRecent = ""; p.liveGroupOf = ""
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
        LiveTv.sourcesForTest = {
            LiveTv.Sources({
                LiveTv.PortalAnswer(listOf(Stalker.Genre("1", "Ulusal")),
                    listOf("TRT 1", "Kanal D", "Show TV", "Star TV").mapIndexed { i, n -> Stalker.Channel("${i + 1}", n, i + 1, "cmd${i + 1}", "", "1") })
            }, { emptyList() }, { emptyList() })
        }
        // No network for the cards' programmes.
        LiveTv.guideForTest = { emptyList() }
        LiveTv.linkForTest = { null }
        LiveGuide.forgetForTest()
        LiveGuide.sourceUrl = "http://127.0.0.1:9/epg.xml.gz"
        LiveTv.load(app)
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.guideForTest = null
        LiveTv.linkForTest = null
        LiveGuide.forgetForTest()
    }

    private fun idle() = shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(300))

    private fun all(v: View, out: MutableList<View> = ArrayList()): List<View> {
        out.add(v)
        if (v is ViewGroup) for (i in 0 until v.childCount) all(v.getChildAt(i), out)
        return out
    }

    /** The channel cards, in order (each card's tag is its Tile). */
    private fun cards(root: View) = all(root).filter { it.tag?.javaClass?.simpleName == "Tile" }

    private fun marked(card: View): Boolean {
        val t = card.tag
        val mark = t.javaClass.getDeclaredField("mark").apply { isAccessible = true }.get(t) as View
        return mark.visibility == View.VISIBLE
    }

    private fun call(a: Any, name: String, vararg args: Any?) {
        val m = a.javaClass.declaredMethods.first { it.name == name && it.parameterCount == args.size }
        m.isAccessible = true
        m.invoke(a, *args)
    }

    @Test fun okMarksCardsAndBackEndsIt() {
        val a = Robolectric.buildActivity(LiveTvActivity::class.java).setup().get()
        idle()
        val root = a.window.decorView
        assertEquals(4, cards(root).size)

        call(a, "startSelecting", LiveTv.channels.first())
        idle()
        var c = cards(root)
        assertTrue("the channel it began on is marked", marked(c[0]))
        // OK on two more cards: marked, and no player is opened.
        c[2].performClick()
        c[3].performClick()
        idle()
        assertNull(shadowOf(app).nextStartedActivity)
        c = cards(root)
        assertTrue(marked(c[2]) && marked(c[3]))
        assertFalse(marked(c[1]))
        // OK again: no longer marked.
        c[3].performClick()
        assertFalse(marked(c[3]))
        val play = all(root).filterIsInstance<TextView>().first { it.text.startsWith("İşlemler") }
        assertEquals("İşlemler (2)", play.text.toString())

        // Back ends choosing; the page stays.
        a.onBackPressed()
        idle()
        assertFalse(a.isFinishing)
        assertTrue(cards(root).none { marked(it) })
        assertTrue(all(root).filterIsInstance<TextView>().any { it.text.toString() == "İzle" })
        // The next Back leaves.
        a.onBackPressed()
        assertTrue(a.isFinishing)
    }

    @Test fun anOwnGroupIsATab() {
        LiveTv.addToGroup(app, "Maçlar", listOf("p:3", "p:1"))
        val a = Robolectric.buildActivity(LiveTvActivity::class.java).setup().get()
        idle()
        val tabs = all(a.window.decorView).filterIsInstance<TextView>().filter { it.tag is String }.map { it.tag as String }
        assertTrue(tabs.toString(), "Maçlar" in tabs)
        assertTrue(tabs.indexOf("Maçlar") < tabs.indexOf("Tüm kanallar"))
    }
}
