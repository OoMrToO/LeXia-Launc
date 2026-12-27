package tv.lexia.launcher

/**
 * Kütüphanem › Listem's small glass buttons: film or series, one genre, shorter than 90 minutes, and
 * the order. Only what the kept list already knows (nothing is asked over the network). Listem opens as it
 * was left (27 Aralık); its lit buttons and "Temizle" say that it is not whole.
 */
internal data class ListSift(
    /** "" both, "movie", "tv". */
    val kind: String = "",
    val genre: String = "",
    val short: Boolean = false,
    /** "" as kept (newest first, "Sıradaki" on top), "score", "old", "taste" (Sana göre). */
    val order: String = ""
) {
    val any: Boolean get() = kind.isNotEmpty() || genre.isNotEmpty() || short || order.isNotEmpty()

    private fun kindFits(p: Pick) = kind.isEmpty() || p.isSeries == (kind == "tv")

    /** A length nobody told is not called short; a series has no length of its own. */
    private fun shortFits(p: Pick) = !short || (!p.isSeries && p.runtime in 1 until SHORT_MIN)

    /** [list] (newest first) sifted and ordered; [added]: when each title came into Listem; [next]: "Sıradaki"; [fit]: how well one suits the owner. */
    fun of(list: List<Pick>, added: Map<String, Long>, next: String = "", fit: (Pick) -> Double = { 1.0 }): List<Pick> {
        val left = list.filter { kindFits(it) && shortFits(it) && (genre.isEmpty() || genre in it.genres) }
        return when (order) {
            "score" -> left.sortedByDescending { score(it) }
            // No date kept: its place in the list tells (the newest stand first).
            "old" -> left.withIndex().sortedWith(compareBy<IndexedValue<Pick>> { added[it.value.key] ?: 0L }.thenByDescending { it.index }).map { it.value }
            // "Sıradaki" is the owner's own word: it stays on top.
            "taste" -> left.map { it to fit(it) }.sortedWith(compareBy<Pair<Pick, Double>> { if (next.isNotEmpty() && it.first.key == next) 0 else 1 }
                .thenByDescending { it.second }).map { it.first }
            else -> left
        }
    }

    /** The genres there are to choose from, with their counts, the most common first. */
    fun genres(list: List<Pick>): List<Pair<String, Int>> =
        list.filter { kindFits(it) && shortFits(it) }.flatMap { it.genres.distinct() }.filter { it.isNotBlank() }
            .groupingBy { it }.eachCount().toList().sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { it.first })

    /** As it is kept; "" for the whole list. */
    fun text(): String = if (any) listOf(kind, if (short) "1" else "", order, genre).joinToString("|") else ""

    /** As it can still be used: a genre nothing in [list] has any more would only hide all of it. */
    fun fitting(list: List<Pick>): ListSift = if (genre.isEmpty() || list.any { genre in it.genres }) this else copy(genre = "")

    companion object {
        fun from(text: String): ListSift {
            val p = text.split("|", limit = 4)
            if (p.size != 4) return ListSift()
            return ListSift(p[0].takeIf { k -> KINDS.any { it.first == k } }.orEmpty(), p[3], p[1] == "1", p[2].takeIf { o -> ORDERS.any { it.first == o } }.orEmpty())
        }

        const val SHORT_MIN = 90
        val KINDS = listOf("" to "Film ve dizi", "movie" to "Yalnızca film", "tv" to "Yalnızca dizi")
        val ORDERS = listOf("" to "En yeni eklenen", "taste" to "Sana göre", "old" to "En eski eklenen", "score" to "En yüksek puan")

        fun score(p: Pick): Double = if (p.imdb > 0) p.imdb else p.tmdb
    }
}
