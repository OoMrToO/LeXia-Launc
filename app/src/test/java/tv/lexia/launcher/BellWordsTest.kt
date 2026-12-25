package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the bell says in sentences (kullanıcı, 25 Aralık: "özet ve açıklama cümleleri daha mantıklı olmalı"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class BellWordsTest {
    private fun pick(name: String, tv: Boolean = false, provider: String = "", imdb: Double = 0.0) = Pick(
        title = name, meta = "", overview = "", backdrop = "/$name.jpg", reason = "", trailer = "", logo = "", imdb = imdb,
        year = "2026", genres = emptyList(), runtime = 0, kind = if (tv) "tv" else "movie", provider = provider)

    private fun out(name: String, count: Int = 1, season: Boolean = false) = Notice("new:$name:1:3", 0, "", "", pick = pick(name, true), series = true,
        badge = if (count > 1) "$count" else "YENİ", tag = if (season) "YENİ SEZON" else "YENİ BÖLÜM", toWatch = true) {}
    private fun coming(name: String, days: Int, tonight: Boolean = false) = Notice("ep:$name:2026-12-25:$days", 0, "", "", days = days, pick = pick(name, true),
        series = true, badge = if (tonight) "BU AKŞAM" else "$days") {}
    private fun film(kind: String, name: String, days: Int? = null) = Notice("$kind:$name", 0, "", "", days = days, pick = pick(name)) {}

    private fun says(vararg n: Notice) = BellWords.summary(n.toList(), friday)
    /** 25 Aralık 2026 */
    private val friday = java.util.GregorianCalendar(2026, 11, 25, 20, 45)

    @Test fun theLineAtTheTop() {
        assertEquals("Frisco King dizisinin yeni bölümü çıktı", says(out("Frisco King")))
        assertEquals("Frisco King dizisinin 3 yeni bölümü seni bekliyor", says(out("Frisco King", 3)))
        assertEquals("Frisco King dizisinin yeni sezonu çıktı", says(out("Frisco King", season = true)))
        assertEquals("Ripley ve Andor dizilerinin yeni bölümleri çıktı", says(out("Ripley"), out("Andor")))
        assertEquals("3 dizinin yeni bölümü çıktı, bugün Shogun var", says(out("A"), out("B"), out("C"), coming("Shogun", 0)))
        assertEquals("Frisco King dizisinin yeni bölümü çıktı, yarın Emily in Paris var", says(coming("Emily in Paris", 1), out("Frisco King")))
        assertEquals("Bu akşam Eşref Tek var", says(coming("Eşref Tek", 0, tonight = true)))
        assertEquals("Bugün Shogun ve Andor var", says(coming("Shogun", 0), coming("Andor", 0)))
        assertEquals("Dune artık Türkçe dublajlı", says(film("dub", "Dune")))
        assertEquals("Dune artık izlenebilir", says(film("ready", "Dune")))
        assertEquals("Dune bugün vizyona giriyor", says(film("rel", "Dune", 0)))
        assertEquals("Netflix'te 2 yeni yapım var", says(Notice("plat:Netflix:1", 0, "Netflix'te 2 yeni yapım", "", films = listOf(pick("A"), pick("B"))) {}))
    }

    @Test fun withNothingNewItNamesWhatIsNext() {
        assertEquals("Yeni bir haber yok. Sıradaki: Eşref Tek, salı günü", says(coming("Eşref Tek", 4), coming("Uzak", 6)))
        assertEquals("Yeni bir haber yok. Sıradaki: Eşref Tek, 7 gün sonra", says(coming("Eşref Tek", 7)))
        assertEquals("Şu an yeni bir haber yok", says())
    }

    /** Two long names do not fit the panel: the first thing is said whole, the rest is left to the cards. */
    @Test fun neverTooLongForThePanel() {
        val long = "Yüzüklerin Efendisi: Güç Yüzükleri"
        assertEquals("$long dizisinin yeni bölümü çıktı", says(out(long), coming("Avatar: Son Hava Bükücü'nün Uzun Yolculuğu", 0)))
        assertEquals("2 dizinin yeni bölümü çıktı", says(out(long), out("Avatar: Son Hava Bükücü'nün Uzun Yolculuğu")))
    }

    private fun day(d: Int, vararg names: String, mine: Boolean = true, kind: String = "episode") =
        BellBoxes.Day("2026-12-${25 + d}", names.map { BellBoxes.Coming(pick(it, kind == "episode"), mine, kind) })

    @Test fun theCalendarsBoxAndItsLine() {
        val week = listOf(day(0, "Frisco King"), day(1, "Emily in Paris"), day(2), day(3), day(4, "Eşref Tek"), day(5), day(6))
        assertEquals("Bugün 1 bölüm", BellWords.today(week, friday))
        assertEquals("Bugün Frisco King, yarın Emily in Paris", BellWords.week(week, friday).toString())
        assertEquals("Yarın 2 film", BellWords.today(listOf(day(0), day(1, "A", "B", kind = "cinema")), friday))
        assertEquals("Salı 1 bölüm", BellWords.today(listOf(day(0), day(1), day(2), day(3), day(4, "A")), friday))
        assertEquals("Salı A ve 2 yapım daha", BellWords.week(listOf(day(0), day(1), day(2), day(3), day(4, "A", "B", "C")), friday).toString())
        // Nothing of the owner's: what the week brings.
        assertEquals("Bu hafta 3 yenilik", BellWords.today(listOf(day(0, "A", mine = false), day(1, "B", "C", mine = false)), friday))
        assertEquals("Bugün A, yarın B ve 1 yapım daha", BellWords.week(listOf(day(0, "A", mine = false), day(1, "B", "C", mine = false)), friday).toString())
        assertEquals("Bu hafta boş", BellWords.today(listOf(day(0), day(1)), friday))
        assertEquals("Önümüzdeki yedi günde yeni bir şey yok", BellWords.week(listOf(day(0), day(1)), friday).toString())
    }

    @Test fun theOtherTwoBoxes() {
        assertEquals("Vizyonda 5 film", BellWords.weekend(5))
        assertEquals("Film önerileri", BellWords.weekend(0))
        assertEquals("En beğenilen: Dune (IMDb 8,1)", BellWords.best(listOf(pick("A", imdb = 6.0), pick("Dune", imdb = 8.1), pick("B"))).toString())
        assertEquals("A, B", BellWords.best(listOf(pick("A"), pick("B"))).toString())
        assertEquals("Son gelenler: Netflix'te Ripley, Disney+'ta Andor",
            BellWords.newest(listOf(pick("Ripley", provider = "Netflix"), pick("X", provider = "Netflix"), pick("Andor", provider = "Disney+"))).toString())
        assertEquals("Son gelen: Tabii'de Rüzgârlı Pazar",
            BellWords.newest(listOf(pick("Rüzgârlı Pazar", provider = "Tabii"), pick("İntikam Planı ve Sonrası", provider = "Netflix"))).toString())
        assertEquals("Kung Fu Panda 2 ve 2 yapım daha", BellWords.titles(listOf(pick("Kung Fu Panda 2"), pick("B"), pick("C"))))
        assertEquals("Kung Fu Panda 2 ve Shrek", BellWords.titles(listOf(pick("Kung Fu Panda 2"), pick("Shrek"))))
        assertEquals("Shrek", BellWords.titles(listOf(pick("Shrek"))))
    }

    @Test fun whereTheSeriesWasLeft() {
        fun place(at: Ep, done: Boolean, next: Ep) = SeriesMemory.Place(at, done, null, 0, false, true, next)
        assertEquals("2. bölümü bitirdin", BellWords.left(place(Ep(1, 2), true, Ep(1, 3))))
        assertEquals("1. sezon 8. bölümü bitirdin", BellWords.left(place(Ep(1, 8), true, Ep(2, 1))))
        assertEquals("3. bölümde kaldın", BellWords.left(place(Ep(2, 3), false, Ep(2, 3))))
        assertEquals("Henüz başlamadın", BellWords.left(null))
    }
}
