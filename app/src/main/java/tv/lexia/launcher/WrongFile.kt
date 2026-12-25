package tv.lexia.launcher

import kotlin.math.abs

/**
 * Yanlış dosya kalkanı: a source whose file says it is something else is kept off the list before
 * it is ever played. For an episode, a file named as another episode ("S02E06" when 2. Sezon
 * 5. Bölüm was asked); for a film, a file named as an episode, or as a film of another year
 * ("Dune 1984" for Dune 2021). Only what the file's name says plainly counts; a name with no
 * episode or year passes. After playing, LeXiaPlayerActivity still checks the length.
 */
internal object WrongFile {
    private val EPISODES = Regex("""(?i)(?<![a-z0-9])s(\d{1,2})((?:[ ._-]?e\d{1,3})+)(?![0-9])""")
    private val EPISODE_NUMBER = Regex("""(?i)e(\d{1,3})""")
    /** Not the first of several ("2x05-06"): which episodes it holds is not plain. */
    private const val ONE = """(?!\s*[-–]\s*\d{1,3}(?!\d))"""
    // Add-ons do not all use S02E05: common alternatives are 2x05 and "Season 2 Episode 5".
    private val X_EPISODE = Regex("""(?i)(?<![a-z0-9])(?<!\d\.)(\d{1,2})x(?!26[3-6])(\d{1,3})(?!\d)$ONE""")
    private val WORD_EPISODE = Regex("""(?iu)(?:season|sezon)[\s._·-]*(\d{1,2})[\s._·-]*(?:episode|ep|bölüm|bolum)[\s._·-]*(\d{1,3})(?!\d)$ONE""")
    private val TURKISH_EPISODE = Regex("""(?iu)(?<!\d)(\d{1,2})[\s._·-]*sezon[\s._·-]*(\d{1,3})[\s._·-]*(?:bölüm|bolum)(?!\w)""")
    private val YEAR = Regex("""(?<![0-9])(19[2-9]\d|20[0-4]\d)(?![0-9])""")

    /** [key]: the source page's search ("tt…" a film, "tt…:2:5" an episode); [title], [year]: the film's. */
    fun isWrong(
        name: String,
        key: String,
        title: String,
        year: String,
        expectedSeason: Int? = null,
        expectedEpisode: Int? = null,
        isEpisode: Boolean = false
    ): Boolean {
        if (name.isBlank()) return false
        // The provider's video id may be opaque (not "tt…:season:episode"). The caller still
        // knows the selected episode; prefer those coordinates over parsing the provider id.
        val coordinates = if (expectedSeason != null && expectedSeason >= 0 &&
            expectedEpisode != null && expectedEpisode > 0) expectedSeason to expectedEpisode
        else Regex(""":(\d+):(\d+)$""").find(key)?.let {
            it.groupValues[1].toInt() to it.groupValues[2].toInt()
        }
        val ep = EPISODES.find(name)
        if (coordinates != null) {
            val found = ep?.let {
                it.groupValues[1].toInt() to EPISODE_NUMBER.findAll(it.groupValues[2])
                    .map { n -> n.groupValues[1].toInt() }.toList()
            } ?: X_EPISODE.find(name)?.let { it.groupValues[1].toInt() to listOf(it.groupValues[2].toInt()) }
                ?: WORD_EPISODE.find(name)?.let { it.groupValues[1].toInt() to listOf(it.groupValues[2].toInt()) }
                ?: TURKISH_EPISODE.find(name)?.let { it.groupValues[1].toInt() to listOf(it.groupValues[2].toInt()) }
            // A plain title without an episode marker is inconclusive, not a wrong match.
            found ?: return false
            return found.first != coordinates.first || coordinates.second !in found.second
        }
        // A series episode with no reliable coordinates is inconclusive; don't treat it as a film.
        if (isEpisode) return false
        // A film: an episode's file is never it.
        if (ep != null) return true
        val want = year.take(4).toIntOrNull() ?: return false
        // Years in the film's own name ("Blade Runner 2049") say nothing.
        val years = YEAR.findAll(name).map { it.value.toInt() }.filter { !title.contains(it.toString()) }.toList()
        return years.isNotEmpty() && years.none { abs(it - want) <= 1 }
    }

    /** The name a source's file goes by: its file name, else the first line of its description. */
    fun nameOf(s: MediaStream): String = s.fileName.ifBlank { s.description.lineSequence().firstOrNull().orEmpty() }
}
