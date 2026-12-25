package tv.lexia.launcher

import android.view.View
import android.view.ViewGroup

/**
 * Draws a row of cards again without throwing away the ones that are still right. Coming back from a
 * film page every poster of the home screen (about two hundred) was built anew because one of them had
 * changed: the TV stopped for a moment, and the pictures and the remote's place with it. Now only the
 * card that changed is made; the others stay as they stand.
 */
internal object RowFill {
    /** A card [of] a film as it should look ([look]: its marks and lines in one text), and how to make it. */
    class Card(val of: Any, val look: String, val make: () -> View)

    private class Drawn(val of: Any, val look: String)

    /** Makes [row] hold exactly [cards], in order; returns how many had to be made. */
    fun fill(row: ViewGroup, cards: List<Card>): Int {
        var made = 0
        cards.forEachIndexed { i, card ->
            val at = (i until row.childCount).firstOrNull { stands(row.getChildAt(it), card) }
            when {
                at == i -> {}
                // It stands further on: those before it are gone (or come later, and are made there).
                at != null -> row.removeViews(i, at - i)
                else -> {
                    val v = card.make()
                    v.setTag(R.id.lexia_card, Drawn(card.of, card.look))
                    row.addView(v, i)
                    made++
                }
            }
        }
        if (row.childCount > cards.size) row.removeViews(cards.size, row.childCount - cards.size)
        return made
    }

    /** How many of [cards] stand at [row]'s start as they are, and how many are in it nowhere. */
    fun standing(row: ViewGroup, cards: List<Card>): Pair<Int, Int> {
        val here = (0 until row.childCount).map { row.getChildAt(it) }
        val stand = cards.map { c -> here.any { stands(it, c) } }
        return stand.takeWhile { it }.size to stand.count { !it }
    }

    /** One more of [cards] at [row]'s end; false when all of them are there. */
    fun next(row: ViewGroup, cards: List<Card>): Boolean {
        val card = cards.getOrNull(row.childCount) ?: return false
        val v = card.make()
        v.setTag(R.id.lexia_card, Drawn(card.of, card.look))
        row.addView(v)
        return row.childCount < cards.size
    }

    /** [card]'s picture did not come: made again at the next [fill], which asks for it again. */
    fun again(card: View) = card.setTag(R.id.lexia_card, null)

    private fun stands(v: View, card: Card): Boolean =
        (v.getTag(R.id.lexia_card) as? Drawn)?.let { it.of === card.of && it.look == card.look } == true
}
