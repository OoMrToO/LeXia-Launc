package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** "Yerli Diziler" is not only what is on a channel this week (kullanıcı, 31 Aralık). */
class YerliRowsTest {
    @Test fun everyRowAsksForTurkishSeriesOnly() {
        for (w in TmdbDiscover.Yerli.entries) {
            val p = TmdbDiscover.yerliParams(w)
            assertEquals("$w", "TR", p["with_origin_country"])
            assertEquals("$w", "tr", p["with_original_language"])
            assertTrue("$w: nothing that has not begun", p["first_air_date.lte"]!! <= TmdbDiscover.today())
        }
    }

    @Test fun eachRowIsItsOwn() {
        val all = TmdbDiscover.Yerli.entries.map(TmdbDiscover::yerliParams)
        assertEquals(all.size, all.distinct().size)
        // "Baştan sona izle": a series that ended, not one that goes on.
        assertEquals("3", TmdbDiscover.yerliParams(TmdbDiscover.Yerli.ENDED)["with_status"])
        assertFalse("with_status" in TmdbDiscover.yerliParams(TmdbDiscover.Yerli.LOVED))
        assertTrue(TmdbDiscover.yerliParams(TmdbDiscover.Yerli.CLASSIC)["first_air_date.lte"]!! < "2013")
    }
}
