package tv.lexia.launcher

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** "Rakamla arama": what the remote's number keys find. */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.Config(sdk = [34])
class DigitSearchTest {
    private val names = DigitSearch(DigitSearch.parse(JSONObject("""{"m":[
        [1,"Dune: Çöl Gezegeni","Dune",2021,"/a.jpg",""],
        [2,"Yıldızlararası","Interstellar",2014,"/b.jpg",""],
        [3,"Kış Uykusu","",2014,"/c.jpg",""],
        [4,"Kara Şövalye","The Dark Knight",2008,"/d.jpg",""],
        [5,"1917","",2019,"/e.jpg",""]],
        "t":[[6,"Dark","",2017,"/f.jpg",""]]}""")))

    private fun find(d: String) = names.find(d).map { it.id }

    @Test fun lettersAreOnTheirKeys() {
        assertEquals(listOf("3863"), DigitSearch.words("Dune"))
        assertEquals(listOf("547", "895878"), DigitSearch.words("KIŞ UYKUSU"))
        assertEquals(listOf("999", "2"), DigitSearch.words("xyz a"))
        assertEquals(listOf("7777", "888"), DigitSearch.words("pqrs tuv"))
    }

    @Test fun originalNameAndTurkishNameBothFind() {
        assertEquals(listOf(1), find("3863"))
        assertEquals(listOf(2), find("46837"))
        assertEquals(listOf(2), find("945349"))
        assertEquals(listOf(3), find("547895"))
    }

    @Test fun wholeNameComesBeforeABeginning() = assertEquals(listOf(6, 4), find("3275"))

    @Test fun digitsInNamesStay() = assertEquals(listOf(5), find("1917"))

    @Test fun aLaterWordNeedsThreeDigits() {
        assertEquals(listOf(4), find("56444"))
        assertEquals(emptyList<Int>(), find("56"))
    }

    @Test fun theFilmIsWholeEnoughToOpen() {
        val p = names.find("3863").first()
        assertEquals("Dune: Çöl Gezegeni", p.title)
        assertEquals("Dune", p.originalTitle)
        assertEquals(false, p.isSeries)
        assertEquals(true, names.find("3275").first().isSeries)
    }
}
