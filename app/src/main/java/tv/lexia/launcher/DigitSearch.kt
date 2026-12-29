package tv.lexia.launcher

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * "Rakamla arama": the remote's number keys as on old phones (3-8-6-3 = Dune), over the best-known
 * few thousand films and series (names.json, made weekly by scripts/names.py) and today's list.
 */
internal class DigitSearch(private val entries: List<Entry>) {
    /** [names]: the title and its original one, each as its words in digits. */
    class Entry(val names: List<List<String>>, val pick: () -> Pick)

    /** The titles [digits] may mean, the surest first, the best known first among equals. */
    fun find(digits: String, max: Int = 20): List<Pick> = entries.asSequence()
        .map { it to it.names.maxOf { words -> rank(words, digits) } }
        .filter { it.second > 0 }
        .sortedByDescending { it.second }
        .take(max).map { it.first.pick() }.toList()

    companion object {
        private const val WEEK_MS = 7 * 24 * 60 * 60_000L
        private const val KEYS = "22233344455566677778889999"
        private val ARTICLES = setOf(digitsOf("the"), digitsOf("a"), digitsOf("an"))

        private fun digitsOf(word: String) = word.map { if (it in 'a'..'z') KEYS[it - 'a'] else it }.joinToString("")

        private val BETWEEN = Regex("[^a-z0-9]+")

        /** "Kış Uykusu" → 547, 895878. */
        fun words(title: String): List<String> = java.text.Normalizer.normalize(title.lowercase(Locale("tr", "TR")), java.text.Normalizer.Form.NFD)
            .replace('ı', 'i').filter { it in 'a'..'z' || it in '0'..'9' || it.isWhitespace() || it in "-:/&." }
            .split(BETWEEN).filter { it.isNotEmpty() }.map(::digitsOf)

        /** 4 the whole name, 3 its beginning, 2 one of its later words' (three digits up), 0 no. */
        internal fun rank(words: List<String>, digits: String): Int {
            if (words.isEmpty()) return 0
            val whole = words.joinToString("")
            val bare = if (words.size > 1 && words[0] in ARTICLES) words.drop(1).joinToString("") else whole
            return when {
                whole == digits || bare == digits -> 4
                whole.startsWith(digits) || bare.startsWith(digits) -> 3
                digits.length >= 3 && (1 until words.size).any { words.drop(it).joinToString("").startsWith(digits) } -> 2
                else -> 0
            }
        }

        fun entry(p: Pick) = Entry(listOf(p.title, p.originalTitle).distinct().map(::words).filter { it.isNotEmpty() }.ifEmpty { listOf(emptyList()) }) { p }

        /** names.json: {"m": [[id, title, original title or "", year, poster, backdrop], …], "t": […]}, best known first. */
        internal fun parse(o: JSONObject): List<Entry> {
            fun list(kind: String, a: JSONArray?) = (0 until (a?.length() ?: 0)).mapNotNull { i ->
                val x = a!!.optJSONArray(i) ?: return@mapNotNull null
                val names = listOf(x.optString(1), x.optString(2)).map(::words).filter { it.isNotEmpty() }
                if (names.isEmpty()) null else Entry(names) {
                    Pick.from(JSONObject().put("type", kind).put("id", x.optInt(0)).put("title", x.optString(1))
                        .put("original_title", x.optString(2).ifEmpty { x.optString(1) }).put("year", x.optString(3))
                        .put("poster", x.optString(4)).put("backdrop", x.optString(5)))
                }
            }
            val films = list("movie", o.optJSONArray("m"))
            val series = list("tv", o.optJSONArray("t"))
            // Two best-known-first lists as one: one series after every two films, as they stand in the file.
            val out = ArrayList<Entry>(films.size + series.size)
            var s = 0
            for ((i, f) in films.withIndex()) {
                out.add(f)
                if (i % 2 == 1 && s < series.size) out.add(series[s++])
            }
            while (s < series.size) out.add(series[s++])
            return out
        }

        /** [local] (today's list) first, then the kept file; a new one when it is a week old. Background thread. */
        fun load(dir: File, local: List<Pick>): DigitSearch {
            val file = File(dir, "names.json")
            fun read() = try { parse(JSONObject(file.readText())) } catch (_: Exception) { emptyList() }
            var list = read()
            if (list.isEmpty() || System.currentTimeMillis() - file.lastModified() > WEEK_MS) {
                val answer = try { Net.fresh("/names.json", file, whole = list.isNotEmpty()) } catch (_: Exception) { null }
                val body = answer?.body?.takeIf { b -> try { parse(JSONObject(b)).isNotEmpty() } catch (_: Exception) { false } }
                if (body != null) {
                    try {
                        val tmp = File(dir, "names.json.tmp")
                        tmp.writeText(body)
                        if (tmp.renameTo(file)) Net.keepTag(file, answer)
                    } catch (_: Exception) {
                    }
                    list = try { parse(JSONObject(body)) } catch (_: Exception) { list }
                } else if (answer != null && answer.same) file.setLastModified(System.currentTimeMillis())
            }
            return DigitSearch(local.filter { it.poster.isNotBlank() }.distinctBy { it.key }.map(::entry) + list)
        }
    }
}
