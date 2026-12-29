package tv.lexia.launcher

import org.json.JSONArray

/**
 * A title's trailers out of its TMDB record, on the TV: for the titles that are not in the day's list (from Keşfet, the
 * search, an actor's page). The same rules as the list's own (scripts/pick.py: trailers_of, video_label, other_tongue).
 * One official English trailer used to push out every Turkish one TMDB does not call official, and none was told to be
 * dubbed, so the dubbed one never came first (29 Aralık).
 */
internal object TmdbTrailers {
    private val TR = java.util.Locale("tr", "TR")
    private val inTurkish = Regex("fragman|t[üu]rk[çc]e|dublaj|alt ?yaz[ıi]")
    private val inEnglish = Regex("\\bofficial (?:teaser|trailer)|\\bseason \\d")
    private val turkishLetters = Regex("[çğışöü]")

    /** What a trailer made for another country's viewers says in its name. */
    private val spoken = mapOf(
        "it" to "italian[oa]?|ufficiale", "es" to "español[a]?|castellano|latino|doblad[oa]|subtitulad[oa]|tráiler",
        "pt" to "dublado|legendado|português", "de" to "deutsch(?:er)?|german", "fr" to "vf|vostfr|vost|français(?:e)?|bande[- ]annonce",
        "pl" to "zwiastun|napisy|lektor|polski", "ru" to "трейлер|русский", "hi" to "hindi"
    ).mapValues { Regex("(?<![\\p{L}0-9])(?:${it.value})(?![\\p{L}0-9])") }

    private class One(val key: String, val label: String, val lang: String, val teaser: Boolean, val official: Boolean, val small: Boolean)

    /** Small letters by the rules of the world, and of Turkish: "Fragmanı", "FRAGMANI" and "OFFICIAL" all read. */
    private fun small(s: String) = s.lowercase(java.util.Locale.ROOT).replace("i̇", "i")

    /** [name] is for another country: not the title's own language ([own]), Turkish or English; the title's own [names] say nothing. */
    internal fun otherTongue(name: String, own: String, names: List<String>): Boolean {
        val said = names.filter { it.isNotBlank() }.fold(small(name)) { t, n -> t.replace(small(n), " ") }
        return spoken.any { (lang, words) -> lang != own && words.containsMatchIn(said) }
    }

    /** What it is, in the TV's words; its own name goes before the language TMDB files it under ([lang]). */
    internal fun label(name: String, lang: String, teaser: Boolean): String {
        val n = small(name)
        val turkish = inTurkish.containsMatchIn(n) || inTurkish.containsMatchIn(name.lowercase(TR)) ||
            lang == "tr" && !(inEnglish.containsMatchIn(n) && !turkishLetters.containsMatchIn(n))
        val kind = when {
            !turkish -> "Orijinal"
            "dubla" in n -> "Türkçe dublaj"
            "altyaz" in n || "alt yaz" in n -> "Türkçe altyazılı"
            else -> "Türkçe"
        }
        return kind + if (teaser) " kısa tanıtım" else " fragman"
    }

    /** Dubbed first, then Turkish, English, the title's own; trailers before teasers. [own]: its language, [names]: what it is called. */
    fun of(videos: JSONArray?, own: String, names: List<String>): List<Video> {
        val all = (0 until (videos?.length() ?: 0)).mapNotNull { videos!!.optJSONObject(it) }
            .filter { it.optString("site") == "YouTube" && it.optString("key").isNotBlank() && it.optString("type") in setOf("Trailer", "Teaser") }
            .mapNotNull { v ->
                val name = v.optString("name")
                val lang = v.optString("iso_639_1").let { if (it == "null") "" else it }
                if (lang.isNotEmpty() && own.isNotEmpty() && lang !in setOf("tr", "en", "xx", own) || otherTongue(name, own, names)) null
                else One(v.optString("key"), label(name, lang, v.optString("type") == "Teaser"), lang, v.optString("type") == "Teaser",
                    v.optBoolean("official"), v.optInt("size", 1080) < 1080)
            }
            // Official ones only when that language has any (TV, 17 Aralık: fan uploads showed).
            .groupBy { it.lang }.values.flatMap { same -> same.filter { it.official }.ifEmpty { same } }
            .distinctBy { it.key }
            .sortedWith(compareBy(
                { if (it.label.startsWith("Türkçe dublaj")) 0 else if (it.label.startsWith("Türkçe")) 1 else 2 },
                { when (it.lang) { "tr" -> 0; "en", "" -> 1; else -> 2 } },
                { it.teaser }, { !it.official }, { it.small }
            )).take(5)
        // Two of the same kind read the same: numbered, as in the day's list.
        val seen = HashMap<String, Int>()
        return all.map { t ->
            if (all.count { it.label == t.label } < 2) Video(t.key, t.label)
            else Video(t.key, "${t.label} (${seen.merge(t.label, 1, Int::plus)})")
        }
    }
}
