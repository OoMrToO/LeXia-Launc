package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment

/** "Kendi satırın": the row's name, its years, how it is kept and its place on the home screen. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class OwnRowsTest {
    private val row = OwnRows.Row("tv", genre = "Gerilim", minScore = 7, country = "KR", countryName = "Güney Kore")

    @Test fun nameSaysWhatWasChosen() {
        assertEquals("GÜNEY KORE  ·  GERİLİM  ·  7+ PUAN  ·  DİZİLER", row.title)
        assertEquals("NETFLIX  ·  2010'LAR  ·  FİLMLER", OwnRows.Row("movie", years = "2010", where = "Netflix").title)
        assertEquals("1990'LAR  ·  FİLMLER", OwnRows.Row("movie", years = "1990").title)
        assertEquals("2000'LER  ·  FİLMLER", OwnRows.Row("movie", years = "2000").title)
    }

    @Test fun yearsFollowTheCalendar() {
        assertEquals(2025 to 2027, OwnRows.Row("tv", years = "3y").range(2027))
        assertEquals(2010 to 2019, OwnRows.Row("tv", years = "2010").range(2027))
        assertEquals(0 to 0, row.range(2027))
    }

    @Test fun keptAsItWas() {
        assertEquals(row, OwnRows.read(row.toJson()))
        assertNull(OwnRows.read(null))
    }

    @Test fun onlyFilledPlacesAreRows() {
        val prefs = Prefs(RuntimeEnvironment.getApplication())
        assertEquals(emptyList<String>(), prefs.rowOrder.filter { it in OwnRows.SLOTS })
        prefs.ownRows = mapOf("own2" to row)
        assertEquals(listOf("own2"), prefs.rowOrder.filter { it in OwnRows.SLOTS })
        assertEquals(row, prefs.ownRows["own2"])
        prefs.ownRows = emptyMap()
        assertEquals(emptyList<String>(), prefs.rowOrder.filter { it in OwnRows.SLOTS })
    }
}
