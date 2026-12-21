package tv.lexia.launcher

import org.json.JSONArray

/**
 * A title's picture chosen for the owner, as Netflix's per-member artwork: the daily job tells which
 * of the title's backdrops shows which of its genres ("looks" in pick.json, enrich.py), and the one
 * showing the genre the owner likes most is shown everywhere the title's big picture is. Nothing is
 * worked out here: the last taste profile already made ([Taste.known]) is read as it is; without one,
 * without looks, or with no liked genre among them, the title's own picture stays.
 */
object Looks {
    /** [raw] is the genre as pick.json wrote it, kept to write the look back ([Pick.toJson]). */
    class Look(val path: String, val genres: List<String>, val raw: String = genres.firstOrNull().orEmpty())

    /** The looks of a title, pictures that do not read as a TMDB path left out. */
    fun read(a: JSONArray?, kind: String, imagePath: Regex): List<Look> =
        (0 until (a?.length() ?: 0)).mapNotNull { i ->
            val o = a!!.optJSONObject(i) ?: return@mapNotNull null
            val path = o.optString("b").takeIf { imagePath.matches(it) } ?: return@mapNotNull null
            val genres = TmdbDiscover.canonicalGenreNames(kind, o.optString("g")).filter { it.isNotBlank() }
            if (genres.isEmpty()) null else Look(path, genres, o.optString("g"))
        }

    /**
     * The picture for [default]'s title: the look whose genre the owner clearly likes most (a long
     * or a lighter liking, never a passing one), or [default].
     */
    internal fun choose(default: String, looks: List<Look>, taste: Taste.Profile?): String {
        if (taste == null || looks.size < 2) return default
        fun liking(g: String): Double {
            val level = taste.level(g)
            val score = taste.score(g)
            return if ((level == Taste.Level.STRONG || level == Taste.Level.WEAK) && score > 0) score else 0.0
        }
        val best = looks.map { it to it.genres.maxOf(::liking) }.filter { it.second > 0 }.maxByOrNull { it.second }
        return best?.first?.path ?: default
    }
}
