package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sentences typed in the search, understood without AI. */
class WishTest {
    private fun film(title: String, genres: List<String>, runtime: Int = 110, imdb: Double = 7.0, similar: List<Pick> = emptyList()) = Pick(
        title = title, meta = "", overview = "", backdrop = "/$title.jpg", reason = "", trailer = "", logo = "",
        imdb = imdb, year = "2020", genres = genres, runtime = runtime, poster = "/$title-p.jpg", similar = similar
    )

    @Test
    fun titlesAndNamesAreNoWish() {
        assertNull(Wish.parse("Inception"))
        assertNull(Wish.parse("Kemal Sunal"))
        assertNull(Wish.parse("bu akşam"))
    }

    @Test
    fun moodAndLengthAreUnderstood() {
        val w = Wish.parse("Bu akşam kısa ve komik bir şey")!!
        assertEquals(100, w.maxMin)
        assertTrue("Komedi" in w.want)
        assertEquals("komik · kısa", w.label)
        val d = Wish.parse("heyecanlı ama karanlık olmasın")!!
        assertTrue("Aksiyon" in d.want)
        assertTrue("Korku" in d.avoid && "Suç" in d.avoid)
        assertTrue(Wish.parse("korku olmasın, güldürsün")!!.let { "Korku" in it.avoid && "Komedi" in it.want })
        assertTrue(Wish.parse("ne izlesem bilmiyorum")!!.decide)
        assertTrue(Wish.parse("dün izlediğim gibi bir film")!!.likeLast)
    }

    @Test
    fun rankKeepsTheAskAndTheTaste() {
        val short = film("Kısa", listOf("Komedi"), runtime = 88)
        val long = film("Uzun", listOf("Komedi"), runtime = 150)
        val drama = film("Dram", listOf("Dram"), runtime = 80)
        val seen = film("Görülen", listOf("Komedi"), runtime = 85)
        val out = Wish.rank(Wish.parse("kısa komik")!!, listOf(long, drama, short, seen), null, setOf(seen.key)) { 1.0 }
        assertEquals(listOf(short), out)
        val near = film("Benzer", listOf("Western"))
        val last = film("Son", listOf("Western"), similar = listOf(near))
        val other = film("Başka", listOf("Western"), imdb = 8.0)
        assertEquals(near, Wish.rank(Wish.parse("buna benzer")!!, listOf(other), last, emptySet()) { 1.0 }.first())
    }
}
