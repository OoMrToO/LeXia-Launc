package tv.lexia.launcher

/**
 * Slips in the Turkish stories TMDB's readers write ("arağmen", "itirafte"), put right in what the TV asks for itself:
 * a film opened from the search or a person's page (31 Aralık). The day's list comes with them put right already;
 * scripts/facts.py (SLIPS) has the same words, and StoryWordsTest holds the two together.
 */
internal object StoryWords {
    /** Only words that are never right; "|" at the end: the whole word, not its beginning. */
    val SLIPS = linkedMapOf(
        "arağmen|" to "rağmen", "itirafte|" to "itirafta", "istibarat" to "istihbarat", "hoşgeldin" to "hoş geldin",
        "canayakın" to "cana yakın", "birgün|" to "bir gün", "birşey" to "bir şey", "herşey" to "her şey",
        "hiçbirşey" to "hiçbir şey", "yanısıra|" to "yanı sıra", "farkede" to "fark ede", "farketti" to "fark etti",
        "farketm" to "fark etm", "adadadır" to "adadır", "şavaş" to "savaş", "yükseliğinde" to "yüksekliğinde",
        "yüreyece" to "yürüyece", "gelitirir|" to "getirir", "yahudi" to "Yahudi", "herkez" to "herkes",
        "yanlız" to "yalnız", "süpriz" to "sürpriz", "orjinal" to "orijinal", "ünvan" to "unvan"
    )
    private val TR = java.util.Locale.forLanguageTag("tr")
    /** A sentence begins with it as well: "Herşey bir gecede değişir" (31 Aralık). */
    private fun capital(word: String) = word.replaceFirstChar { it.uppercase(TR) }
    // One look over the story for all of them.
    private val ANY = Regex("(?<!\\p{L})(?:" + SLIPS.keys.joinToString("|") { "(?:[" + it[0] + capital(it)[0] + "]" + it.drop(1).removeSuffix("|") + (if (it.endsWith("|")) "(?!\\p{L})" else "") + ")" } + ")")
    private val RIGHT = SLIPS.mapKeys { it.key.removeSuffix("|") }
    /** "Bayramı’ na": the ending stands by its word. */
    private val APART = Regex("(?<=\\p{L}[’']) (?=(?:na|nın|nin|nun|nün|nda|nde|ndan|nden)(?!\\p{L}))")
    /** "yolcuların , müziği" and "yapar.Bu virüsün". */
    private val BEFORE_MARK = Regex("[ \\t]+(?=[,;!?.](?:\\s|$))")
    private val AFTER_STOP = Regex("(?<=[a-zçğıöşü]{3}[.!?])(?=[A-ZÇĞİÖŞÜ](?:[a-zçğıöşü]|\\.\\s))")

    fun clean(story: String): String {
        if (story.isBlank()) return story
        val words = ANY.replace(story) { m ->
            val s = m.value
            val right = RIGHT[s] ?: RIGHT[s.replaceFirstChar { it.lowercase(TR) }]
            if (right == null) s else if (s[0].isUpperCase()) capital(right) else right
        }
        return AFTER_STOP.replace(BEFORE_MARK.replace(APART.replace(words, ""), ""), " ")
    }
}
