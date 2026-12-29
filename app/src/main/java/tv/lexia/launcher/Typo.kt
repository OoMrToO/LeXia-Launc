package tv.lexia.launcher

import java.text.Normalizer
import java.util.Locale

/**
 * Aramada yazım hatası affı: "Intersteller", "yüzüklerin efendsi", "brakin bad" still find their
 * film. A name is compared word by word, letters without their marks (ı → i, ş → s), with one
 * wrong, missing, extra or swapped letter forgiven in every four.
 */
object Typo {
    private val tr = Locale("tr", "TR")

    // Made once: a search asks a few thousand names (29 Aralık: made again for each of them).
    private val MARKS = Regex("\\p{M}+")
    private val OTHERS = Regex("[^a-z0-9 ]")
    private val SPACES = Regex("\\s+")

    fun norm(s: String): String = Normalizer.normalize(s.lowercase(tr), Normalizer.Form.NFD)
        .replace(MARKS, "").replace('ı', 'i')
        .replace(OTHERS, " ").replace(SPACES, " ").trim()

    /**
     * How far [query] is from [name] (lower is closer); null when too far to be a typo. The query
     * may be the start of the name ("yüzüklerin efen" for the whole title).
     */
    fun distance(query: String, name: String): Int? = between(norm(query), norm(name))

    private fun between(q: String, n: String): Int? {
        if (q.length < 3 || n.isEmpty()) return null
        if (n.startsWith(q)) return 0
        // The name cut to the query's length (one letter either way), so a beginning matches too.
        var best = Int.MAX_VALUE
        for (cut in listOf(q.length - 1, q.length, q.length + 1, n.length)) {
            if (cut <= 0 || cut > n.length) continue
            best = minOf(best, edits(q, n.substring(0, cut)))
        }
        val allowed = maxOf(1, q.length / 4)
        return best.takeIf { it <= allowed }
    }

    /** The closest names to [query] among [items] (by [names]: title, original title), best first. */
    fun <T> closest(query: String, items: List<T>, max: Int = 20, names: (T) -> List<String>): List<T> {
        val q = norm(query)
        return items.mapNotNull { item -> names(item).distinct().mapNotNull { between(q, norm(it)) }.minOrNull()?.let { item to it } }
            .sortedBy { it.second }
            .map { it.first }
            .take(max)
    }

    /** Damerau–Levenshtein (with swapped neighbours): the edits that turn [a] into [b]. */
    fun edits(a: String, b: String): Int {
        val d = Array(a.length + 1) { IntArray(b.length + 1) }
        for (i in 0..a.length) d[i][0] = i
        for (j in 0..b.length) d[0][j] = j
        for (i in 1..a.length) for (j in 1..b.length) {
            val cost = if (a[i - 1] == b[j - 1]) 0 else 1
            d[i][j] = minOf(d[i - 1][j] + 1, d[i][j - 1] + 1, d[i - 1][j - 1] + cost)
            if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) d[i][j] = minOf(d[i][j], d[i - 2][j - 2] + 1)
        }
        return d[a.length][b.length]
    }
}
