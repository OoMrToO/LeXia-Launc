package tv.lexia.launcher

import android.app.Application
import com.nuvio.tv.LeXiaFailover
import com.nuvio.tv.LeXiaLiveSources
import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * The TVMatik repository (Kool Türkiye, TvVoo Türkiye), as it really was on 7 Aralık: its manifest,
 * and what LeXia's catalogue shim got from each provider's real code (fixtures in
 * resources/tvmatik, read through the shim with the providers' real servers). Kool's server gives
 * 300 channels and no more (it ignores paging: every page is the same first 300); TvVoo gives six
 * catalogues of type "series" (all, news, sport, movies, kids, documentary).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TvMatikTest {

    private fun text(name: String) = javaClass.classLoader!!.getResource("tvmatik/$name")!!.readText()

    private class Row(val url: String, val title: String, val logo: String, val group: String)

    private fun rows(name: String): List<Row> {
        val a = JSONArray(text(name))
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Row(it.getString("url"), it.getString("title"), it.getString("name"), it.getString("provider")) }
    }

    private fun channels(name: String, id: String, provider: String) =
        rows(name).mapNotNull { LeXiaLiveSources.fromRow(id, provider, it.url, it.title, it.logo, it.group) }

    @Test fun theManifestGivesEachProvidersKindAndCatalogues() {
        val d = LeXiaLiveSources.parseManifest(text("manifest.json"))
        assertEquals(setOf("plugin.kool", "plugin.tvvoo"), d.keys)
        val kool = d.getValue("plugin.kool")
        assertEquals("", kool.pluginType)
        assertEquals(27, kool.catalogs.size)
        assertEquals(('A'..'Z').map { it.toString() } + "other", kool.catalogs.map { it.first })
        assertTrue("every catalogue is \"series\"", kool.catalogs.all { it.second == "series" })
        val tvvoo = d.getValue("plugin.tvvoo")
        assertEquals("livetv", tvvoo.pluginType)
        assertEquals(listOf("all", "news", "sport", "movies", "kids", "documentary"), tvvoo.catalogs.map { it.first })
        assertTrue(tvvoo.catalogs.all { it.second == "series" })
    }

    @Test fun bothAreKnownAsLiveTv() {
        // TvVoo by its manifest's kind; Kool (no kind) by "tv" only and a description of channels.
        assertTrue(LeXiaLiveSources.isLive(listOf("tv"), "TvVoo Türkiye", "TvVoo Türk kanalları.", "livetv"))
        assertTrue(LeXiaLiveSources.isLive(listOf("tv"), "Kool Türkiye", "Kool Türk kanalları."))
        // Before: neither was (a "tv" provider is a series one to the player).
        assertFalse(LeXiaLiveSources.isLive(listOf("tv"), "Kool Türkiye"))
        // A film and series provider is never live TV for its description.
        assertFalse(LeXiaLiveSources.isLive(listOf("movie", "tv"), "Dizi Sitesi", "Film ve dizi kanalı"))
        assertFalse(LeXiaLiveSources.isLive(listOf("tv"), "Dizi Sitesi", "Türkçe altyazılı diziler"))
        // The old ways still hold.
        assertTrue(LeXiaLiveSources.isLive(listOf("channel"), "X"))
        assertTrue(LeXiaLiveSources.isLive(listOf("tv"), "BigBull Canlı TV"))
    }

    @Test fun eachCatalogueIsAskedWithItsOwnIdAndType() {
        val ask = LeXiaLiveSources.catalogCall(listOf("all" to "series", "news" to "series"))
        assertTrue(ask.startsWith("__lexia_catalog__"))
        val list = JSONArray(ask.removePrefix("__lexia_catalog__"))
        assertEquals("all", list.getJSONObject(0).getString("id"))
        assertEquals("series", list.getJSONObject(0).getString("type"))
        assertEquals(2, list.length())
        // No catalogues known: the one old call.
        assertEquals("__lexia_catalog__", LeXiaLiveSources.catalogCall(emptyList()))
    }

    @Test fun koolGivesItsFirst300ChannelsAndNoLogos() {
        val r = rows("kool_rows.json")
        assertEquals(300, r.size)
        assertEquals(300, r.map { it.url }.toSet().size)
        assertTrue("its pictures are its name written on a plain ground: none kept", r.all { it.logo.isEmpty() })
        val ch = channels("kool_rows.json", "r:plugin.kool", "Kool Türkiye")
        assertEquals(300, ch.size)
        assertTrue("\"Turkey\" is a country, not a category", ch.all { it.group.isEmpty() })
        // The name stays as the provider writes it.
        assertTrue(ch.any { it.name == "4K TR: A HABER HD (1)" })
    }

    @Test fun tvVooGivesSixCataloguesInTurkish() {
        val r = rows("tvvoo_rows.json")
        assertEquals(984, r.size)
        val ch = channels("tvvoo_rows.json", "r:plugin.tvvoo", "TvVoo Türkiye")
        assertEquals(984, ch.size)
        assertEquals(setOf("", "Spor", "Haber", "Çocuk", "Belgesel", "Film"), ch.map { it.group }.toSet())
        assertTrue("no picture of a name is kept as a logo", ch.none { LeXiaLiveSources.isFakeLogo(it.logo) })
        assertTrue("real logos are kept", ch.count { it.logo.isNotEmpty() } > 300)
    }

    @Test fun fakeLogosAndEnglishCategories() {
        assertEquals("", LeXiaLiveSources.realLogo("https://placehold.co/900x270/12052b/00FFD1.png?font=montserrat&text=TRT%201"))
        assertEquals("", LeXiaLiveSources.realLogo("https://raw.githubusercontent.com/qwertyuiop8899/logo/main/generated-covers-world/portrait/trt-1.jpg"))
        val real = "https://raw.githubusercontent.com/tv-logo/tv-logos/main/countries/turkey/trt-1-tr.png"
        assertEquals(real, LeXiaLiveSources.realLogo(real))
        assertEquals("Spor", LeXiaLiveSources.turkishCategory("Sport"))
        assertEquals("Belgesel", LeXiaLiveSources.turkishCategory("Documentary"))
        assertEquals("", LeXiaLiveSources.turkishCategory("Turkey"))
        assertEquals("Ulusal", LeXiaLiveSources.turkishCategory("Ulusal"))
    }

    @Test fun theSameChannelOfBothIsOneCardWithBothWays() {
        val kool = channels("kool_rows.json", "r:plugin.kool", "Kool Türkiye")
        val tvvoo = channels("tvvoo_rows.json", "r:plugin.tvvoo", "TvVoo Türkiye")
        val built = LiveTv.build(null, emptyList(), kool + tvvoo)
        // Cards keep the provider's own name ("4K TR: ATV HD 1"), so find each by its Kool row.
        fun card(koolTitle: String): LiveTv.Channel {
            val ref = kool.first { it.name == koolTitle }.id
            return built.list.single { c -> c.sources.any { it.ref == ref } }
        }
        val atv = card("4K TR: ATV HD (1)")
        assertEquals(setOf("Kool Türkiye", "TvVoo Türkiye"), LiveTv.sourceNames(atv).toSet())
        val aHaber = card("4K TR: A HABER HD (1)")
        // "4K TR: A HABER HD (1)", "A HABER (6)", "A HABER HEVC (1)", "A HABER RAW (1)"… are one channel.
        assertTrue(aHaber.sources.count { it.label == "Kool Türkiye" } >= 4)
        assertTrue(aHaber.sources.any { it.label == "TvVoo Türkiye" })
        val both = built.list.count { c -> LiveTv.sourceNames(c).size == 2 }
        assertTrue("many channels come from both ($both)", both >= 150)
    }

    private fun scraper(id: String, name: String, about: String, vararg types: String) = com.nuvio.tv.domain.model.ScraperInfo(
        id = id, name = name, description = about, version = "1", filename = "", supportedTypes = types.toList(), enabled = true,
        manifestEnabled = true, logo = null, contentLanguage = emptyList(), repositoryId = "r", formats = null
    )

    @Test fun liveProvidersAreNotAskedForSeries() {
        val list = listOf(
            scraper("r:plugin.kool", "Kool Türkiye", "Kool Türk kanalları.", "tv"),
            scraper("r:dizi", "Dizi Sitesi", "Türkçe altyazılı diziler", "tv"),
            scraper("r:film", "Film Sitesi", "Film ve dizi kanalı", "movie", "tv"),
            scraper("r:bigbull", "BigBull Canlı TV", "", "channel")
        )
        val fixed = LeXiaLiveSources.outOfSearch(list)!!
        assertEquals(listOf("channel"), fixed[0].supportedTypes)
        assertFalse("still asked for series no more", fixed[0].supportsType("tv"))
        assertTrue("still live TV", LeXiaLiveSources.isLive(fixed[0].supportedTypes, fixed[0].name, fixed[0].description))
        assertEquals(list.drop(1), fixed.drop(1))
        // Nothing to change: nothing saved.
        assertEquals(null, LeXiaLiveSources.outOfSearch(fixed))
    }

    @Test fun theRepositoryIsNotTakenForAStremioAddOn() {
        val repo = MediaAddonRepository(org.robolectric.RuntimeEnvironment.getApplication())
        assertTrue(repo.isProviderRepository(org.json.JSONObject(text("manifest.json"))))
        val stremio = org.json.JSONObject("""{"id":"x","name":"X","resources":["stream"],"types":["movie"]}""")
        assertFalse(repo.isProviderRepository(stremio))
    }

    @Test fun safeNamesStaySeparate() {
        // A copy number goes; a channel's own number does not.
        assertEquals(LiveTv.norm("A HABER"), LiveTv.norm("A HABER (6)"))
        assertEquals(LiveTv.norm("ATV"), LiveTv.norm("ATV RAW"))
        assertEquals(LiveTv.norm("ATV"), LiveTv.norm("4K TR: ATV HD (1)"))
        assertFalse(LiveTv.norm("TRT 1") == LiveTv.norm("TRT 2"))
        assertFalse(LiveTv.norm("beIN Sports 1") == LiveTv.norm("beIN Sports 2"))
        assertFalse(LiveTv.norm("A2") == LiveTv.norm("A HABER"))
    }

    @Test fun bothProvidersAddressesAreOneNetwork() {
        // Addresses Kool and TvVoo gave for ATV and Show TV (tokens shortened).
        val ways = listOf(
            "http://109.205.187.150:8008/sunshine/Um1O1uSAKG",
            "https://tvvoo.stremio-italia.eu/live/manifest.m3u8?url=https%3A%2F%2Fvavoo.to%2Fvavoo-iptv%2Fplay%2F2325261286",
            "http://185.244.37.56:8008/sunshine/h25NXZEEvu",
            "https://dh1d0x4vhplnwwy.fu8oefd4v2dvlmaarur6crfp.com/sunshine/TgS5sLUt1S",
            "https://vavoo.to/live2/play3/2325261286.m3u8"
        )
        assertEquals(setOf("vavoo"), ways.map(LeXiaFailover::origin).toSet())
    }
}
