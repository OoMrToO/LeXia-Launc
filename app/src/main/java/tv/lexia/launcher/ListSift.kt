package tv.lexia.launcher

/**
 * Kütüphanem › Listem's small glass buttons: film or series, one genre, shorter than 90 minutes, and
 * the order. Only what the kept list already knows (nothing is asked over the network); it lasts while the page
 * is open, so Listem always opens whole.
 */
internal data class ListSift(
    /** "" both, "movie", "tv". */
    val kind: String = "",
    val genre: String = "",
    val short: Boolean = false,
    /** "" as kept (newest first, "Sıradaki" on top), "score", "old". */
    val order: String = ""
) {
    val any: Boolean get() = kind.isNotEmpty() || genre.isNotEmpty() || short || order.isNotEmpty()

    private fun kindFits(p: Pick) = kind.isEmpty() || p.isSeries == (kind == "tv")

    /** A length nobody told is not called short; a series has no length of its own. */
    private fun shortFits(p: Pick) = !short || (!p.isSeries && p.runtime in 1 until SHORT_MIN)

    /** [list] (newest first) sifted and ordered; [added]: when each title came into Listem. */
    fun of(list: List<Pick>, added: Map<String, Long>): List<Pick> {
        val left = list.filter { kindFits(it) && shortFits(it) && (genre.isEmpty() || genre in it.genres) }
        return when (order) {
            "score" -> left.sortedByDescending { score(it) }
            // No date kept: its place in the list tells (the newest stand first).
            "old" -> left.withIndex().sortedWith(compareBy<IndexedValue<Pick>> { added[it.value.key] ?: 0L }.thenByDescending { it.index }).map { it.value }
            else -> left
        }
    }

    /** The genres there are to choose from, with their counts, the most common first. */
    fun genres(list: List<Pick>): List<Pair<String, Int>> =
        list.filter { kindFits(it) && shortFits(it) }.flatMap { it.genres.distinct() }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    companion object {
        const val SHORT_MIN = 90
        val KINDS = listOf("" to "Film ve dizi", "movie" to "Yalnızca film", "tv" to "Yalnızca dizi")
        val ORDERS = listOf("" to "En yeni eklenen", "old" to "En eski eklenen", "score" to "En yüksek puan")

        fun score(p: Pick): Double = if (p.imdb > 0) p.imdb else p.tmdb
    }
}
