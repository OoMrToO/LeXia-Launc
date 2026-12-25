package tv.lexia.launcher

import android.view.View
import android.view.ViewGroup

/**
 * The home screen's rows, filled a card at a time (24 Aralık: about two hundred posters were built in one go, all
 * of them out of sight under the film of the day, and the TV stood still meanwhile). A row gets its first card at
 * once, so it can be shown and gone to; the others come once the remote rests, or when it is a row away ([near]).
 * The row with the remote on it, and one where only a card or two changed, is drawn at once as before.
 * On the main thread; [page] is any view of the screen.
 */
internal class LaterRows(private val page: View) {
    private class Wait(val row: ViewGroup, val cards: List<RowFill.Card>)

    /** Rows with cards still to come, in the order they were asked. */
    private val waits = LinkedHashMap<ViewGroup, Wait>()
    private var awake = true
    private val tick = Runnable { rested() }

    val waiting: Boolean get() = waits.isNotEmpty()

    /** The screen's shelves, each holding one of the rows, in their order: the first ones are filled first. */
    var shelves: () -> List<View> = { emptyList() }

    /** [whole]: at once, as where the remote stands. */
    fun fill(row: ViewGroup, cards: List<RowFill.Card>, whole: Boolean = row.hasFocus()) {
        waits.remove(row)
        val (stand, missing) = RowFill.standing(row, cards)
        if (missing <= AT_ONCE || whole) {
            RowFill.fill(row, cards)
            return
        }
        RowFill.fill(row, cards.take(maxOf(1, stand)))
        waits[row] = Wait(row, cards)
        restAfter(LaterCards.REST_MS)
    }

    /** The remote may go to [near] shelves with its next press: the cards it can land on stand. */
    fun near(near: List<View>) {
        for (row in waits.keys.filter { row -> near.any { holds(it, row) } }) upTo(row, maxOf(SHOWN, chosen(row) + 1 + SHOWN))
        restAfter(LaterCards.REST_MS)
    }

    /** Behind another page nothing is built; back in front it goes on. */
    fun awake(on: Boolean) {
        awake = on
        if (on) restAfter(LaterCards.REST_MS) else page.removeCallbacks(tick)
    }

    private fun holds(shelf: View, row: View): Boolean = generateSequence(row as View?) { it.parent as? View }.any { it === shelf }

    private fun chosen(row: ViewGroup): Int = (0 until row.childCount).firstOrNull { row.getChildAt(it).hasFocus() } ?: -1

    private fun upTo(row: ViewGroup, count: Int) {
        val w = waits[row] ?: return
        while (row.childCount < count) if (!RowFill.next(row, w.cards)) break
        if (row.childCount >= w.cards.size) waits.remove(row)
    }

    private fun rested() {
        if (waits.isEmpty()) return
        val order = shelves()
        val w = waits.values.minBy { w -> order.indexOfFirst { holds(it, w.row) }.let { if (it < 0) order.size else it } }
        if (!RowFill.next(w.row, w.cards)) waits.remove(w.row)
        restAfter(LaterCards.EVERY_MS)
    }

    private fun restAfter(ms: Long) {
        page.removeCallbacks(tick)
        if (awake && waits.isNotEmpty()) page.postDelayed(tick, ms)
    }

    companion object {
        /** Cards of a row the screen shows. */
        const val SHOWN = 10
        /** So few new ones are made at once: back from a film page one poster changed. */
        const val AT_ONCE = 3
    }
}
