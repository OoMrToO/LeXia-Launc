package tv.lexia.launcher

/**
 * "Filme göre ses" (21 Aralık): the sound takes the film's character, from its genres alone (never
 * the hour: a night automatic was turned down). Spectacle (action, science fiction, adventure,
 * fantasy, war, horror) gets a wide, enveloping sound; talk-led stories (drama, romance, comedy,
 * crime, mystery, thriller, family, history) and series bring the voices forward; documentaries and
 * the rest stay as mixed. The player does the rest ([com.nuvio.tv.LeXiaSoundCharacter]).
 */
object SoundCharacter {
    const val WIDE = "wide"
    const val DIALOGUE = "dialogue"

    private val wide = setOf("aksiyon", "bilim-kurgu", "bilimkurgu", "macera", "fantastik", "savaş", "korku")
    private val talk = setOf("dram", "romantik", "komedi", "suç", "gizem", "gerilim", "aile", "tarih")

    private fun key(g: String) = g.lowercase(java.util.Locale("tr", "TR")).replace(" ", "")

    /** [WIDE], [DIALOGUE] or "" (as mixed). */
    fun of(genres: List<String>, series: Boolean): String {
        val g = genres.map(::key)
        if (g.any { it == "belgesel" }) return ""
        if (g.any { it in wide }) return WIDE
        if (series || g.any { it in talk }) return DIALOGUE
        return ""
    }
}
