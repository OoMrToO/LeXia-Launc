package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Premium kanallar ([PremiumTv]): the add-on's real Turkey list (15 Aralık, 874 names) becomes the
 * pay channels only, each one once, its copies best first; free and looping channels stay out.
 */
class PremiumTvTest {
    private val names: List<String> =
        javaClass.classLoader!!.getResource("premium/tr_names.txt")!!.readText().lines().map { it.trim() }.filter { it.isNotEmpty() }

    private fun built() = PremiumTv.build(names.mapIndexed { i, n -> "id$i" to n })

    @Test fun copiesBecomeOneChannel() {
        assertEquals("BEIN SPORTS 1", PremiumTv.norm("4K TR: BEIN SPORTS 1 HD (1)"))
        assertEquals("BEIN SPORTS 1", PremiumTv.norm("BEIN SPOTS1 SD"))
        assertEquals("S SPORT PLUS 2", PremiumTv.norm("S-SPORT+2 MAC SAATI"))
        assertEquals("S SPORT PLUS 1", PremiumTv.norm("S-SPORT PLUS 1 MACZAMANI"))
        assertEquals("S SPORT", PremiumTv.norm("S-SPORTS 1 SD"))
        assertEquals("TIVIBU SPOR 3", PremiumTv.norm("TIVIBUSPOR 3 FHD"))
        assertEquals("EUROSPORT 2", PremiumTv.norm("EUROSPORT2 HD"))
        assertEquals("EXXEN SPOR 2", PremiumTv.norm("EXXEN TV SPOR 2 UHD"))
        assertEquals("NAT GEO WILD", PremiumTv.norm("NAT GEO WILD HD+"))
    }

    @Test fun freeAndFeedsStayOut() {
        for (n in listOf("TRT 1", "ATV", "SHOW TV", "4K TR: A SPOR HD", "TRT SPOR", "BEST AKSIYON", "SALON 3",
            "DINAMIK KOMEDI", "BEIN SPORTS 8K FEED", "BEIN 1 FEED (720P)", "KANAL D", "TRT BELGESEL"))
            assertNull(n, PremiumTv.brandOf(n))
    }

    @Test fun realListHasThePayChannels() {
        val list = built()
        val keys = list.map { it.key }
        for (k in listOf("bein1", "bein2", "bein5", "beinmax1", "ssport", "ssport2", "tivibu1", "exxen1", "tabii1",
            "sporsmart", "eurosport1", "nbatv", "beinpremiere", "beinseries1", "mstr", "dsmax", "fx", "discovery",
            "natgeo", "natgeowild", "cartoon", "disneyjr", "babytv"))
            assertTrue("$k missing", k in keys)
        assertEquals(keys.size, keys.distinct().size)
        assertEquals((1..list.size).toList(), list.map { it.number })
        // Only a small set of the 874 names: the pay channels.
        assertTrue(list.size in 60..110)
    }

    @Test fun bestCopyFirst() {
        val bein1 = built().first { it.key == "bein1" }
        assertTrue(bein1.variants.size >= 5)
        assertTrue(bein1.variants.first().rank >= bein1.variants.last().rank)
        assertTrue(bein1.variants.none { "FEED" in it.raw })
        assertTrue(PremiumTv.rank("BEIN SPORTS 2 UHD") > PremiumTv.rank("BEIN SPORTS 2 SD"))
        assertTrue(PremiumTv.rank("BEIN SPORTS 1 HD") > PremiumTv.rank("BEIN SPORTS 1 H265"))
    }

    @Test fun logosExist() {
        val dir = java.io.File("src/main/assets/premium")
        for (b in PremiumTv.BRANDS) b.logo?.let { assertTrue("$it.png", java.io.File(dir, "$it.png").exists()) }
    }
}
