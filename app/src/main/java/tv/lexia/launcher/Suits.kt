package tv.lexia.launcher

/**
 * "Sana uyar mı?": one line on a film's page saying what in it is the owner's, and what is not
 * (27 Aralık, kullanıcı "tüm öneriler"). Only what LeXia is sure of; with nothing sure it says nothing.
 */
internal object Suits {
    /** [why] stands dim after [head] ("Sana uyar"). */
    class Line(val head: String, val why: String)

    fun line(p: Pick, taste: Taste.Profile, favorites: List<ForYou.Person>, loved: List<Pick>): Line? {
        val good = ArrayList<String>()
        ForYou.behind(p, favorites)?.let { good.add(if (it.directing) "${it.name} imzalı" else "${it.name} oynuyor") }
        loved.firstOrNull { l -> l.key != p.key && l.similar.any { it.key == p.key } }?.let { good.add("beğendiğin ${it.title} gibi") }
        taste.likedTag(p)?.let { t ->
            good.add(when {
                t.startsWith("k:") -> "sevdiğin konu: ${t.substring(2)}"
                t.startsWith("u:") -> "sevdiğin ${Lands.name(t)} yapımlarından"
                else -> "sevdiğin hava: ${t.substring(2)}"
            })
        }
        p.genres.firstOrNull { taste.level(it) == Taste.Level.STRONG }?.let { good.add("sevdiğin tür: ${ForYou.said(it)}") }
        val not = p.genres.firstOrNull { it in taste.disliked }?.let { "${ForYou.said(it)} türünü pek sevmiyorsun" }
        val long = if (taste.tooLong(p)) "${length(p.runtime)}, genelde izlediklerinden uzun" else null
        val said = good.take(2).joinToString("  ·  ")
        val but = not ?: long
        return when {
            good.isEmpty() -> not?.let { Line("Pek sana göre değil", it) }
            but != null -> Line(if (not != null) "Sana uyabilir" else "Sana uyar", "$said  ·  ama $but")
            else -> Line("Sana uyar", said)
        }
    }

    internal fun length(min: Int): String = when {
        min < 60 -> "$min dk"
        min % 60 == 0 -> "${min / 60} sa"
        else -> "${min / 60} sa ${min % 60} dk"
    }

    /**
     * "Sana en uygun" on a person's page: the three of [works] the owner would like most, not in [seen]. Only
     * of someone with many works, and only what fits better than any other title would.
     */
    fun best(works: List<Pick>, taste: Taste.Profile, seen: Set<String>, rating: (Pick) -> Double): List<Pick> {
        if (taste.empty || works.size < 8) return emptyList()
        val down = taste.disliked
        val good = works.filter { p -> p.key !in seen && p.poster.isNotEmpty() && p.genres.none { it in down } && taste.fit(p) > 1.05 && rating(p) >= 6.0 }
            .sortedByDescending { taste.fit(it) * (0.7 + 0.08 * (rating(it) - 5)) }.take(3)
        return if (good.size < 3) emptyList() else good
    }

    /** "Benzerleri" as the owner would like them: the best fit first, a disliked genre last; equals keep their place. */
    fun order(similar: List<Pick>, taste: Taste.Profile?): List<Pick> {
        if (taste == null || taste.empty) return similar
        val down = taste.disliked
        return similar.withIndex().sortedWith(
            compareBy<IndexedValue<Pick>> { (_, p) -> if (p.genres.any { it in down }) 1 else 0 }
                .thenByDescending { (i, p) -> taste.fit(p) - 0.03 * i }
        ).map { it.value }
    }
}
