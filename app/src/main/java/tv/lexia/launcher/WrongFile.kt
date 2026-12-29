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
    private val EPISODES = Regex("""(?i)(?<![a-z0-9])s(\d{1,2})((?:[ ._-]?e\d{1,3})+)(?![0-9])(?:-(\d{1,3})(?![0-9pi]))?""")
    private val EPISODE_NUMBER = Regex("""(?i)e(\d{1,3})""")
    /** Not the "1920" of a picture's size ("1920x1080"). */
    private val YEAR = Regex("""(?i)(?<![0-9])(?<!\d ?[x×] ?)(19[2-9]\d|20[0-4]\d)(?![0-9])(?! ?[x×] ?\d)""")
    /** "S02E04-E06": from one to the other. */
    private val RANGE = Regex("""(?i)e(\d{1,3})-e?(\d{1,3})""")

    /** [key]: the source page's search ("tt…" a film, "tt…:2:5" an episode); [title], [year]: the film's. */
    fun isWrong(name: String, key: String, title: String, year: String): Boolean {
        if (name.isBlank()) return false
        val asked = Regex(""":(\d+):(\d+)$""").find(key)
        val ep = EPISODES.find(name)
        if (asked != null) {
            ep ?: return false
            val season = ep.groupValues[1].toInt()
            val episodes = EPISODE_NUMBER.findAll(ep.groupValues[2]).map { it.groupValues[1].toInt() }.toList()
            val until = ep.groupValues[3].toIntOrNull()?.takeIf { it > episodes.last() }
            val spans = RANGE.findAll(ep.groupValues[2]).map { it.groupValues[1].toInt()..it.groupValues[2].toInt() }.toList() +
                listOfNotNull(until?.let { episodes.last()..it })
            // A number no episode has says nothing of the file.
            val number = asked.groupValues[2].toIntOrNull() ?: return false
            return season != (asked.groupValues[1].toIntOrNull() ?: return false) || (number !in episodes && spans.none { number in it })
        }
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
