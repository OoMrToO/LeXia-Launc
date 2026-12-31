package tv.lexia.launcher

import org.json.JSONObject
import java.util.Locale

/**
 * Which of TMDB's marks stands for a title, as the daily list has it (scripts/pick.py, choose_logo): the Turkish one;
 * the English one unless the film is Turkish or known here by another name; the film's own when its letters are read
 * here; one without a language; else none, and its name is written. Until 25 Aralık a title found on the TV itself
 * (search, a person's films, "Daha fazla") went by an older rule, and one kept in Listem by the mark it came with.
 */
internal object Logos {
    /** Languages written in letters a Turkish viewer does not read (pick.py, OTHER_LETTERS). */
    private val UNREAD = ("am ar be bg bn cn el fa gu he hi hy ja ka kk km kn ko ky lo mk ml mn mr my ne pa ps ru si sr ta te tg th uk ur zh").split(' ').toSet()
    /** What is asked of TMDB for a title kept from before: every language its mark may be in that has to go. */
    private val ALL = "tr,en,null," + UNREAD.joinToString(",")

    /**
     * Marks that do not say the title's name as it is here (pick.py, WRONG_LOGOS): "YENİ DİZİ | 25 ARALIK | HBO max" for
     * Harry Potter, and the Azerbaijani "Minyonlar və Canavarlar" kept as Turkish (31 Aralık).
     */
    private val WRONG = setOf("/pxyhtqspBwOcq8LxAsxaB5QNQEr", "/zdPNBEnIFqePBJB7ndFZ5yam156")

    /** [path], or nothing when that mark is known to be wrong: the name is written then. */
    fun good(path: String): String = if (path.substringBeforeLast('.') in WRONG) "" else path

    /** Titles kept with a mark that is not theirs: "movie:438631" to the right one, or to nothing. */
    @Volatile private var right: Map<String, String> = emptyMap()

    fun init(prefs: Prefs) { right = prefs.ownLogos }

    /** The mark put right for this title; null when the one it came with is good. */
    fun of(kind: String, id: Int): String? {
        val m = right
        return if (id <= 0 || m.isEmpty()) null else m["$kind:$id"]
    }

    // ---------- How large a mark's own file is ----------

    /** A file narrower than this is small for the places a logo stands in (up to 960 wide). */
    private const val SMALL = 640
    /** Of two as good, one at least this wide. */
    private const val ENOUGH = 500
    private val narrow = java.util.concurrent.ConcurrentHashMap<String, Int>()

    /**
     * The file at [path] is [width] wide by itself. TMDB gives any size asked for, a small one stretched: 29 of the day's
     * 307 logos came out soft (26 Aralık). Known to be small, it is asked as it is and drawn no larger than it can bear.
     */
    fun tell(path: String, width: Int) { if (path.isNotEmpty() && width in 1 until SMALL) narrow[path] = width }

    /** How wide the file at [path] is by itself when that is small; else, or not known, 0. */
    fun ownWidth(path: String): Int = narrow[path] ?: 0

    private class Mark(val path: String, val lang: String, val votes: Double, val aspect: Double, val width: Int) {
        /** Too few points for its place; 0: TMDB does not say. */
        val small get() = width in 1 until ENOUGH
        /** A picture a title can stand in: with a clear ground, and not taller than wide. */
        val usable get() = good(path).startsWith("/") && path.endsWith(".png", ignoreCase = true) && !(aspect > 0 && aspect < 1.2)
    }

    private fun marks(images: JSONObject?): List<Mark> {
        val a = images?.optJSONArray("logos") ?: return emptyList()
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map {
            val lang = if (it.isNull("iso_639_1")) "" else it.optString("iso_639_1").lowercase(Locale.ROOT)
            Mark(it.optString("file_path"), lang, it.optDouble("vote_average", 0.0), it.optDouble("aspect_ratio", 0.0), it.optInt("width"))
        }
    }

    /**
     * The mark for [title] ("movie" or "tv", TMDB's [id]) out of its [page] (with its images). The film's English name
     * and the marks in its own language are asked for ([ask]) only when the choice hangs on them. Slow then.
     */
    fun find(kind: String, id: Int, title: String, page: JSONObject, ask: (String, Map<String, String>, String) -> JSONObject?): String {
        val original = page.optString("original_language").lowercase(Locale.ROOT)
        val usable = marks(page.optJSONObject("images")).filter { it.usable }
        fun best(of: List<Mark>) = of.sortedWith(compareBy({ it.small }, { -it.votes }, { -it.aspect })).firstOrNull()?.also { tell(it.path, it.width) }?.path
        best(usable.filter { it.lang == "tr" })?.let { return it }
        if (original != "tr") {
            val english = usable.filter { it.lang == "en" }
            if (english.isNotEmpty() && (original.isEmpty() || original == "en" || known(title, ask("$kind/$id", emptyMap(), "en-US")))) return best(english)!!
            if (original.isNotEmpty() && original != "en" && original !in UNREAD) {
                best(marks(ask("$kind/$id/images", mapOf("include_image_language" to original), "tr-TR")).filter { it.usable && it.lang == original })?.let { return it }
            }
        }
        return best(usable.filter { it.lang.isEmpty() }).orEmpty()
    }

    /** The name on the card is the film's English one ([english]: its English page). */
    private fun known(title: String, english: JSONObject?): Boolean {
        val name = Typo.norm(title)
        return name.isNotEmpty() && english != null && (Typo.norm(english.optString("title")) == name || Typo.norm(english.optString("name")) == name)
    }

    /**
     * The marks of the titles kept on this TV (Listem, the lists, the history) looked over, each once and [most] at a
     * time: one that is not the title's here is put right ([of]); the records themselves are not touched. Slow.
     */
    fun putRight(prefs: Prefs, titles: List<Pick>, most: Int = 12, going: () -> Boolean = { true }, ask: (String, Map<String, String>, String) -> JSONObject?) {
        val seen = prefs.logosSeen.toMutableSet()
        val found = HashMap(prefs.ownLogos)
        var asked = 0
        for (p in titles.distinctBy { "${it.kind}:${it.id}" }) {
            if (asked >= most || !going()) break
            val key = "${p.kind}:${p.id}"
            if (p.id <= 0 || p.logo.isEmpty() || key in seen) continue
            asked++
            val page = ask("${p.kind}/${p.id}", mapOf("append_to_response" to "images", "include_image_language" to ALL), "tr-TR") ?: continue
            val original = page.optString("original_language").lowercase(Locale.ROOT)
            val lang = marks(page.optJSONObject("images")).firstOrNull { it.path.substringBeforeLast('.') == p.logo.substringBeforeLast('.') }?.lang
            val foreign = original.isNotEmpty() && original != "en"
            // Letters not read here, or an English name on a film that has another one here.
            if (lang != null && (lang in UNREAD || lang == "en" && foreign)) {
                val better = find(p.kind, p.id, p.title, page, ask).let(Net::raster)
                if (better != p.logo) found[key] = better
            }
            seen += key
        }
        if (asked == 0) return
        prefs.logosSeen = seen
        if (found != prefs.ownLogos) { prefs.ownLogos = found; right = found }
    }
}
