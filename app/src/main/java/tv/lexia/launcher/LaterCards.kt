package tv.lexia.launcher

import android.os.SystemClock
import android.view.View
import android.view.ViewGroup

/**
 * What of a page the screen does not show yet, built a little later (24 Aralık: OK on a tab built a
 * hundred cards before the first of them showed). What shows is built at once; the rest comes in
 * order, a card at a time, once the remote has rested a moment ([REST_MS]), or when the remote comes
 * near it ([near]), so nothing is ever missing where it goes. One per page, on the main thread.
 */
internal class LaterCards(private val page: View) {
    /**
     * [holder]'s children still to come. [first]: how many of them the screen shows; [ahead]: how
     * many must stand past the chosen one; [resting]: how many steps may come by themselves.
     */
    private class Part(val holder: ViewGroup, val first: Int, val ahead: Int, var resting: Int) {
        val steps = ArrayDeque<() -> Unit>()
        val short: Boolean get() = steps.isNotEmpty() && holder.childCount < first

        /** Children the remote can still go to after the one holding [focus]; null when it is not in here. */
        fun past(focus: View): Int? {
            var v: View? = focus
            while (v != null && v.parent !== holder) v = v.parent as? View
            val at = holder.indexOfChild(v ?: return null)
            return (at + 1 until holder.childCount).count { holder.getChildAt(it).visibility == View.VISIBLE }
        }
    }

    private val parts = ArrayList<Part>()
    /** True while a step comes by itself: a row begun then takes its cards one by one too. */
    private var quiet = false
    /** The list the rows come into ([rows]), and how many of its children the next press can go past. */
    private var list: ViewGroup? = null
    private var next = 1
    /** The remote has rested from here on (uptime). */
    private var restedAt = 0L

    /** Something moves that a card made now would hold up (a poster opening): what comes by itself waits for it. */
    var busy: () -> Boolean = { false }

    private val tick = Runnable { rested() }

    init {
        page.viewTreeObserver.addOnGlobalFocusChangeListener { _, now ->
            if (now != null) near(now)
            restedAt = SystemClock.uptimeMillis() + REST_MS
            restAfter(if (parts.any { it.short }) BEGUN_MS else REST_MS)
        }
        // Behind another page (a film page, the player, a window over it) nothing is built: the page stays
        // attached to its window while it is stopped, and every card made then took the main thread from the
        // page in front (25 Aralık). Back in front it goes on.
        page.viewTreeObserver.addOnWindowFocusChangeListener { has ->
            restedAt = SystemClock.uptimeMillis() + REST_MS
            if (has) restAfter(REST_MS) else page.removeCallbacks(tick)
        }
    }

    /** In front: the page's window has the remote (a stopped page keeps its window, but not its focus). */
    private val inFront: Boolean
        get() = page.isAttachedToWindow && page.hasWindowFocus()

    /** A row's [cards]: the [first] ones now, the rest later; [ahead] always stand past the chosen one. */
    fun row(line: ViewGroup, first: Int, ahead: Int, cards: List<() -> Unit>) {
        val part = Part(line, first, ahead, Int.MAX_VALUE)
        part.steps.addAll(cards)
        parts.add(part)
        if (!quiet) while (part.short) step(part)
        restAfter(REST_MS)
    }

    /**
     * One more step that puts something at the end of [holder] (a row of the page, a card of a grid):
     * later. At most [resting] steps come by themselves, the others only when the remote is near.
     */
    fun rows(holder: ViewGroup, ahead: Int, resting: Int, build: () -> Unit) {
        list = holder
        next = maxOf(1, ahead / 2)
        val part = parts.firstOrNull { it.holder === holder } ?: Part(holder, 0, ahead, resting).also { parts.add(it) }
        part.steps.addLast(build)
        restAfter(REST_MS)
    }

    /** [build] once every card of [line] stands (the "Daha fazla" card): now when none waits. */
    fun last(line: ViewGroup, build: () -> Unit) {
        val part = parts.firstOrNull { it.holder === line && it.steps.isNotEmpty() } ?: return build()
        part.steps.addLast(build)
    }

    /** Every card of [line] still waiting, now. */
    fun finish(line: ViewGroup) {
        parts.filter { it.holder === line }.forEach { p -> while (p.steps.isNotEmpty()) step(p) }
    }

    /** The page is drawn again: what waited for the old one never comes. */
    fun clear() {
        page.removeCallbacks(tick)
        parts.clear()
        list = null
    }

    /** Builds on until [there] (the film the remote stood on is back); false when all is built and it is not. */
    fun until(there: () -> Boolean): Boolean {
        while (!there()) {
            if (parts.none { it.steps.isNotEmpty() }) return false
            repeat(4) { next(resting = false)?.let { step(it) } }
        }
        return true
    }

    /** The part whose turn it is: a row already begun, then the next row, then the rows' other cards. */
    private fun next(resting: Boolean): Part? {
        val left = parts.filter { it.steps.isNotEmpty() && (!resting || it.resting > 0) }
        return left.firstOrNull { it.short } ?: left.firstOrNull { it.first == 0 } ?: left.firstOrNull()
    }

    private fun step(part: Part) {
        part.steps.removeFirstOrNull()?.invoke()
    }

    /**
     * The remote stands on [focus]. The row its next press can go to is whole; the one after that is only begun, and its
     * cards come one by one: a whole row made on every ▼ held each press up (kullanıcı, 27 Aralık: "kasma hissiyatı").
     */
    private fun near(focus: View) {
        quiet = true
        try {
            for (p in parts.toList()) while (p.steps.isNotEmpty() && (p.past(focus) ?: p.ahead) < p.ahead) step(p)
        } finally {
            quiet = false
        }
        val at = place(focus)
        parts.filter { it.short && place(it.holder).let { row -> row < 0 || row <= at + next } }.forEach { p -> while (p.short) step(p) }
        parts.removeAll { it.steps.isEmpty() }
    }

    /** Which of the [list]'s children holds [v]; -1 when none does. */
    private fun place(v: View): Int {
        val l = list ?: return -1
        val child = generateSequence(v) { it.parent as? View }.firstOrNull { it.parent === l } ?: return -1
        return l.indexOfChild(child)
    }

    private fun rested() {
        if (!inFront) return
        if (busy()) return restAfter(EVERY_MS)
        val part = next(resting = true) ?: return
        part.resting--
        quiet = true
        try { step(part) } finally { quiet = false }
        restAfter(if (parts.any { it.short }) BEGUN_MS else maxOf(EVERY_MS, restedAt - SystemClock.uptimeMillis()))
    }

    private fun restAfter(ms: Long) {
        page.removeCallbacks(tick)
        if (parts.any { it.steps.isNotEmpty() }) page.postDelayed(tick, ms)
    }

    companion object {
        /** The remote has rested this long, and a tab's cards have flowed in ([TabFlow]): the page may build on. */
        const val REST_MS = 450L
        /** Between two cards that come by themselves, so the page's own movement stays smooth. */
        const val EVERY_MS = 40L
        /** Between the cards of a row that has begun: two frames, so it is whole before the remote's usual next press. */
        const val BEGUN_MS = 32L
    }
}
