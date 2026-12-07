package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaLiveSources
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/** One channel however it is written; other countries' channels kept apart; the subscription's guide first. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveMatchTest {

    private val app: Application get() = ApplicationProvider.getApplicationContext()

    @Before fun setUp() {
        LiveTv.forgetForTest()
        LiveGuide.forgetForTest()
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        Prefs(app).liveMac = "00:1A:79:00:00:01"
        Prefs(app).liveFav = ""
        Prefs(app).liveNames = ""
        Prefs(app).liveNumbers = ""
        Prefs(app).liveWorked = ""
        Prefs(app).liveRecent = ""
        File(app.filesDir, "live_tv.json").delete()
        File(app.filesDir, "live_portal.json").delete()
    }

    @After fun tearDown() {
        LiveTv.sourcesForTest = null
        LiveTv.guideForTest = null
        LiveGuide.forgetForTest()
    }

    @Test fun pictureDetailsDoNotMakeTwoChannels() {
        assertEquals(LiveTv.norm("beIN Sports 2"), LiveTv.norm("TR: beIN SPORTS 2 ʜᴅ (720p)"))
        assertEquals(LiveTv.norm("beIN Sports Max 1"), LiveTv.norm("TR:beIN SPORTS MAX  1 ʜᴅ 1080 50 FPS"))
        assertEquals(LiveTv.norm("TRT 1"), LiveTv.norm("TRT 1 (1080p)"))
        assertEquals(LiveTv.norm("TRT 1"), LiveTv.norm("[TR] TRT 1 FHD"))
        assertEquals(LiveTv.norm("Kanal D"), LiveTv.norm("TÜRK | Kanal D HEVC"))
        // What the list and the guide make of a name is the same.
        for (n in listOf("TR: beIN SPORTS 2 ʜᴅ (720p)", "UK: TLC", "[DE] Kanal D", "Kanal D HD", "TR: TRT 1 50 FPS"))
            assertEquals(n, LiveTv.norm(n), LiveGuide.key(n))
    }

    @Test fun otherCountriesAreOtherChannels() {
        assertNotEquals(LiveTv.norm("TR: TLC"), LiveTv.norm("UK: TLC"))
        assertNotEquals(LiveTv.norm("TR: FOX"), LiveTv.norm("US: FOX"))
        assertNotEquals(LiveTv.norm("Eurosport 1"), LiveTv.norm("DE: Eurosport 1"))
        assertNotEquals(LiveTv.norm("Kanal D"), LiveTv.norm("[DE] Kanal D"))
        assertNotEquals(LiveTv.norm("Kanal D"), LiveTv.norm("(DE) Kanal D"))
        assertEquals(LiveTv.norm("IT: Rai 1"), LiveTv.norm("it: Rai 1"))
        // A Turkish mark, or none, is the Turkish channel.
        assertEquals(LiveTv.norm("TLC"), LiveTv.norm("TR: TLC"))
        assertEquals(LiveTv.norm("TLC"), LiveTv.norm("TR | TLC HD"))
        // A word in front that is no country stays part of the name.
        assertNotEquals(LiveTv.norm("NTV"), LiveTv.norm("NTV-Spor"))
        assertEquals("", LiveTv.country("NTV-Spor"))
        assertEquals("uk", LiveTv.country("GB: BBC One"))
        // Logos and search look at the name without the country.
        assertEquals(LiveTv.normBase("TLC"), LiveTv.normBase("UK: TLC"))
    }

    @Test fun anotherCountrysChannelShowsItsMark() {
        assertEquals("DE: Kanal D", LiveTv.shownName("[DE] Kanal D"))
        assertEquals("UK: TLC", LiveTv.shownName("UK: TLC"))
        assertEquals("TRT 1", LiveTv.shownName("[TR] TRT 1"))
    }

    @Test fun theTurkishGuideIsNotGivenToAnotherCountrysChannel() {
        assertNotEquals(LiveGuide.key("TLC"), LiveGuide.key("UK: TLC"))
        assertNotEquals(LiveGuide.key("Kanal D"), LiveGuide.key("(DE) Kanal D"))
        assertEquals(LiveGuide.key("TLC"), LiveGuide.key("TR: TLC HD"))
    }

    private fun portal(vararg names: String) = LiveTv.PortalAnswer(
        listOf(Stalker.Genre("1", "Ulusal"), Stalker.Genre("2", "4K")),
        names.mapIndexed { i, n -> Stalker.Channel("${i + 1}", n, i + 1, "cmd${i + 1}", "", if ("4K" in n) "2" else "1") }
    )

    @Test fun copiesOfOneChannelAreTriedBestPictureFirst() {
        val built = LiveTv.build(portal("TRT 1 SD", "TRT 1 HD", "TRT 1 4K", "TRT 1"), emptyList(), emptyList())
        val ch = built.list.single()
        // The card is the first one's (number, key, category): favourites and numbers stay put.
        assertEquals("p:1", ch.key)
        assertEquals(1, ch.number)
        assertEquals(listOf("cmd2", "cmd4", "cmd3", "cmd1"), ch.sources.map { it.ref })
    }

    @Test fun differentCountriesAreTwoCards() {
        val built = LiveTv.build(portal("TR: TLC", "UK: TLC", "US: FOX", "TR: FOX"), emptyList(), emptyList())
        assertEquals(4, built.list.size)
        assertEquals(listOf("TLC", "UK: TLC", "US: FOX", "FOX"), built.list.map { it.name })
    }

    @Test fun whatTheOwnerGaveFollowsAChannelThatBecameOneWithAnother() {
        // Until now only a provider had "Kanal D": a favourite, a name and a number of the owner's.
        LiveTv.sourcesForTest = { LiveTv.Sources(null, { emptyList() }, { listOf(LeXiaLiveSources.Channel("pv", "Canlı", "kd", "Kanal D", "", "")) }) }
        Prefs(app).livePortal = ""
        LiveTv.load(app)
        assertEquals("a:pv:kd", LiveTv.channels.single().key)
        Prefs(app).liveFav = JSONArray(listOf("a:pv:kd", "p:99")).toString()
        Prefs(app).liveNames = JSONObject().put("a:pv:kd", "Benim D").toString()
        Prefs(app).liveNumbers = JSONObject().put("a:pv:kd", "7").toString()

        // Now the subscription has it too: one card, the subscription's key.
        Prefs(app).livePortal = "http://portal.test:8080/c/"
        LiveTv.sourcesForTest = {
            LiveTv.Sources({ portal("TR: Kanal D HD") }, { emptyList() }, { listOf(LeXiaLiveSources.Channel("pv", "Canlı", "kd", "Kanal D", "", "")) })
        }
        LiveTv.load(app)
        val ch = LiveTv.channels.single()
        assertEquals("p:1", ch.key)
        assertEquals(listOf("p:1", "p:99"), LiveTv.favourites(app))
        assertEquals("Benim D", ch.name)
        assertEquals(7, ch.number)
        assertEquals(2, ch.sources.size)
    }

    @Test fun theSubscriptionsGuideComesFirst() {
        val t = System.currentTimeMillis()
        // The public guide (by name) says one thing, the subscription another: the subscription wins.
        LiveGuide.useForTest(mapOf(LiveGuide.key("Kanal D") to listOf(
            LiveGuide.Prog("Genel Rehber Programı", t - 600_000, t + 600_000, "", "Dizi"),
            LiveGuide.Prog("Gece Filmi", t + 7_200_000, t + 9_000_000, "", "Film")
        )))
        LiveTv.guideForTest = { listOf(Stalker.Programme("Abonelik Programı", t - 300_000, t + 3_600_000, "")) }
        LiveTv.sourcesForTest = { LiveTv.Sources({ portal("Kanal D") }, { emptyList() }, { emptyList() }) }
        LiveTv.load(app)
        val ch = LiveTv.channels.single()
        assertEquals("Abonelik Programı", LiveTv.fetchNow(app, ch)?.title)
        // The TV guide: the subscription's hour, the public guide's only after it.
        val rows = LiveTv.programmes(app, ch, t - 3_600_000, t + 36 * 3_600_000L)
        assertEquals(listOf("Abonelik Programı", "Gece Filmi"), rows.map { it.title })
        // The public guide's kind is not given to a different programme on now.
        assertEquals("", LiveTv.kindNow(ch))
    }

    @Test fun withNothingFromTheSubscriptionThePublicGuideIsUsed() {
        val t = System.currentTimeMillis()
        LiveGuide.useForTest(mapOf(LiveGuide.key("Kanal D") to listOf(LiveGuide.Prog("Genel Rehber Programı", t - 600_000, t + 600_000, "", "Dizi"))))
        LiveTv.guideForTest = { emptyList() }
        LiveTv.sourcesForTest = { LiveTv.Sources({ portal("Kanal D") }, { emptyList() }, { emptyList() }) }
        LiveTv.load(app)
        val ch = LiveTv.channels.single()
        assertEquals("Genel Rehber Programı", LiveTv.fetchNow(app, ch)?.title)
        assertEquals(listOf("Genel Rehber Programı"), LiveTv.programmes(app, ch, t - 3_600_000, t + 3_600_000).map { it.title })
        assertEquals("Dizi", LiveTv.kindNow(ch))
        assertTrue(LiveTv.channels.isNotEmpty())
    }
}
