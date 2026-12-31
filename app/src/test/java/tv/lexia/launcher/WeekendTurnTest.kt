package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Hafta sonu does not show the same films day after day (31 Aralık). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class WeekendTurnTest {
    private fun film(id: Int, imdb: Double) = Pick(title = "Film $id", meta = "", overview = "", backdrop = "/b$id.jpg", reason = "", trailer = "", logo = "",
        imdb = imdb, year = "2026", genres = emptyList(), runtime = 100, poster = "/p$id.jpg", kind = "movie", id = id)
    private val films = (1..40).map { film(it, 6.0 + it / 20.0) }

    @Test fun everyDayOthers() {
        var kept = ""
        val days = (100..104).map { day ->
            val first = WeekendTurn.order(films, WeekendTurn.read(kept), day).take(8)
            kept = WeekendTurn.add(kept, first.map { it.key }, day)
            // Opened again the same day: as it was.
            assertEquals(first.map { it.key }, WeekendTurn.order(films, WeekendTurn.read(kept), day).take(8).map { it.key })
            first.map { it.key }
        }
        // Forty films, eight a day: five days without one twice.
        assertEquals(40, days.flatten().toSet().size)
        // Once all were shown they come again, in another order.
        assertTrue(WeekendTurn.order(films, WeekendTurn.read(kept), 105).take(8).map { it.key } != days.first())
    }

    @Test fun whatJustCameGoesFirst() {
        val poor = film(99, 4.0)
        assertEquals(poor.key, WeekendTurn.order(films + poor, emptyMap(), 100) { it.id == 99 }.first().key)
        val twice = WeekendTurn.add(WeekendTurn.add("", listOf(poor.key), 98), listOf(poor.key), 99)
        assertTrue(WeekendTurn.order(films + poor, WeekendTurn.read(twice), 100) { it.id == 99 }.first().key != poor.key)
    }

    @Test fun aBrokenRecordIsNone() {
        assertTrue(WeekendTurn.read("{bozuk").isEmpty())
        assertEquals(1, WeekendTurn.read(WeekendTurn.add("{bozuk", listOf("a"), 5))["a"]!!.days)
        assertTrue("a" !in WeekendTurn.read(WeekendTurn.add(WeekendTurn.add("", listOf("a"), 5), listOf("b"), 60)))
    }
}
