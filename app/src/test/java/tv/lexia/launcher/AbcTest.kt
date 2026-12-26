package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Names in Turkish alphabetical order (25 Aralık: a name beginning with Ç came after Z). */
class AbcTest {
    private fun order(vararg names: String) = names.toList().sortedWith(Abc.by { it })

    @Test fun turkishLettersStandInTheirPlace() {
        assertEquals(
            listOf("Cinemaximum", "Çizgi Film", "Disney+", "İnternet", "Netflix", "Ortak", "Önizleme", "Spotify", "Şarkılar", "Udemy", "Ülke TV", "YouTube", "Zoom"),
            order("Zoom", "Çizgi Film", "Netflix", "Şarkılar", "YouTube", "Ülke TV", "Önizleme", "İnternet", "Disney+", "Spotify", "Udemy", "Ortak", "Cinemaximum")
        )
    }

    @Test fun caseDoesNotMatter() {
        assertEquals(listOf("apple TV", "BluTV", "exxen", "Gain"), order("Gain", "exxen", "BluTV", "apple TV"))
    }
}
