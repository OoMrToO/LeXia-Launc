package tv.lexia.launcher

import kotlin.random.Random

/**
 * "Fragman akışı": trailers with no list to choose and no end, in the order the owner would like
 * them. The day's list first (best fit first, ones shown lately last), then more of the liked
 * genres from TMDB, a few at a time and only while the owner goes on watching: nothing is asked for
 * ahead of the next handful. A title comes once.
 */
internal class TrailerFlow(ordered: List<Pick>, private val skip: Set<String>, liked: List<String>) {
    private val queue = ArrayDeque(ordered)
    /** From TMDB, their trailers not asked for yet. */
    private val waiting = ArrayDeque<Pick>()
    private val given = HashSet<String>()
    private val genres = liked.take(4).ifEmpty { listOf("") }
    private var turn = 0
    private val pages = HashMap<String, Int>()
    private var empty = 0

    /** Nothing more to give (TMDB had nothing new three times over). */
    val dry: Boolean get() = queue.isEmpty() && waiting.isEmpty() && empty >= 3

    /** Test seams: a page of titles, and one title with its trailers. */
    var page: (kind: String, page: Int, genre: String) -> List<Pick> = { k, n, g -> TmdbDiscover.page(k, n, g, minScore = 6.0) }
    var complete: (Pick) -> Pick? = { TmdbDiscover.complete(it) }

    /** Up to [n] more titles with a trailer. May ask the network: off the main thread. */
    @Synchronized
    fun next(n: Int): List<Pick> {
        val out = ArrayList<Pick>()
        while (out.size < n && queue.isNotEmpty()) {
            val p = queue.removeFirst()
            if (p.trailer.isNotBlank() && fresh(p)) out.add(p)
        }
        // Bounded: two pages and twice as many titles completed as are wanted, at the most.
        var asked = 0
        var left = n * 2
        while (out.size < n && left > 0) {
            val p = waiting.removeFirstOrNull()
            if (p == null) {
                if (asked++ >= 2 || empty >= 3) break
                more()
                continue
            }
            left--
            val whole = if (p.trailer.isNotBlank()) p else try { complete(p) } catch (_: Exception) { null }
            if (whole != null && whole.trailer.isNotBlank()) out.add(whole)
        }
        return out
    }

    /** The next page: the liked genres in turn, two rounds of films, then one of series. */
    private fun more() {
        val genre = genres[turn % genres.size]
        val kind = if (turn / genres.size % 3 == 2) "tv" else "movie"
        turn++
        val number = (pages["$kind/$genre"] ?: 0) + 1
        val got = try { page(kind, number, genre) } catch (_: Exception) { emptyList() }
        pages["$kind/$genre"] = number
        val new = got.filter { !Remote.isHidden(it) && fresh(it) }
        waiting.addAll(new)
        empty = if (new.isEmpty()) empty + 1 else 0
    }

    /** True the first time a title is seen here. */
    private fun fresh(p: Pick) = p.key !in skip && given.add(p.key)

    companion object {
        /** Untouched trailers in a row before it waits for the remote (nobody may be watching). */
        const val ALONE = 12
        /** Trailers in a row that would not open: it stops instead of trying for ever. */
        const val MISSES = 4

        /**
         * [films] with a trailer, best first: how well each fits ([fit], about 1) and how well it is
         * rated, with a little chance so two evenings are not the same.
         */
        fun order(films: List<Pick>, fit: (Pick) -> Double, chance: Random = Random.Default): List<Pick> =
            films.filter { it.trailer.isNotBlank() }.distinctBy { it.key }
                .map { p ->
                    val rating = (if (p.imdb > 0) p.imdb else p.tmdb).let { if (it > 0) it else 6.0 }
                    p to fit(p) * (0.5 + rating / 20) * (0.85 + 0.3 * chance.nextDouble())
                }.sortedByDescending { it.second }.map { it.first }
    }
}
