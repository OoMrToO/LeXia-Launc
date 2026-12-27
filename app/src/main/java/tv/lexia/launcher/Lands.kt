package tv.lexia.launcher

/** Where a title is from, as a taste ("u:KR"): only a land LeXia can name, and only when it is the title's alone. */
internal object Lands {
    /** Not here: ABD and the UK. Most of what is offered is theirs, so having watched them says nothing. */
    private val NAMES = mapOf(
        "TR" to "yerli", "KR" to "Kore", "JP" to "Japon", "ES" to "İspanyol", "FR" to "Fransız", "DE" to "Alman",
        "IT" to "İtalyan", "IN" to "Hint", "DK" to "Danimarka", "SE" to "İsveç", "NO" to "Norveç", "FI" to "Finlandiya",
        "PL" to "Polonya", "BR" to "Brezilya", "MX" to "Meksika", "AR" to "Arjantin", "CN" to "Çin", "HK" to "Hong Kong",
        "IR" to "İran", "BE" to "Belçika", "NL" to "Hollanda", "TH" to "Tayland", "IL" to "İsrail"
    )
    val codes: Set<String> get() = NAMES.keys

    fun tag(p: Pick): String? = p.countries.singleOrNull()?.takeIf { it in NAMES }?.let { "u:$it" }

    /** "Kore", "yerli" of "u:KR"; empty when it is not a land's word. */
    fun name(tag: String): String = if (tag.startsWith("u:")) NAMES[tag.substring(2)].orEmpty() else ""
}
