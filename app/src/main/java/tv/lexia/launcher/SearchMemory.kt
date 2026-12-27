package tv.lexia.launcher

import org.json.JSONArray
import org.json.JSONObject

/**
 * Arama seni hatırlar (27 Aralık, kullanıcı "tüm öneriler"): the titles opened from the search, with
 * what was typed for them. The next time the first letters are enough: the title stands first.
 */
internal object SearchMemory {
    private const val KEEP = 40

    class Opened(val typed: String, val pick: Pick)

    fun read(text: String): List<Opened> {
        val a = try { JSONArray(text) } catch (e: Exception) { return emptyList() }
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val p = o.optJSONObject("p")?.let { runCatching { Pick.from(it) }.getOrNull() } ?: return@mapNotNull null
            Opened(o.optString("q"), p)
        }
    }

    /** [p] was opened after typing [typed]: newest first, each title once. */
    fun add(text: String, typed: String, p: Pick): String {
        val rest = read(text).filter { !same(it.pick, p) }
        return JSONArray((listOf(Opened(Wish.norm(typed), p)) + rest).take(KEEP).map {
            JSONObject().put("q", it.typed).put("p", small(it.pick))
        }).toString()
    }

    /** The titles [typed] is the beginning of: of what was typed for them, or of a word of their name. */
    fun find(opened: List<Opened>, typed: String): List<Pick> {
        val q = Wish.norm(typed)
        if (q.length < 2) return emptyList()
        return opened.filter { o ->
            o.typed.startsWith(q) || listOf(o.pick.title, o.pick.originalTitle).any { (" " + Wish.norm(it)).contains(" $q") }
        }.map { it.pick }.take(3)
    }

    /** [mine] before [found]; what the search knows of the same title (newer) is shown for it. */
    fun lead(mine: List<Pick>, found: List<Pick>): List<Pick> =
        mine.map { m -> found.firstOrNull { same(it, m) } ?: m } + found.filter { f -> mine.none { same(it, f) } }

    private fun same(a: Pick, b: Pick) = if (a.id > 0 && b.id > 0) a.id == b.id && a.isSeries == b.isSeries else a.key == b.key

    class Person(val typed: String, val name: String, val directing: Boolean, val photo: String)

    fun readPeople(text: String): List<Person> {
        val a = try { JSONArray(text) } catch (e: Exception) { return emptyList() }
        return (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { Person(it.optString("q"), it.optString("n"), it.optBoolean("d"), it.optString("p")) }
            .filter { it.name.isNotBlank() }
    }

    /** The actor or director [f] was opened after typing [typed]. */
    fun addPerson(text: String, typed: String, f: TmdbDiscover.Found): String =
        JSONArray((listOf(Person(Wish.norm(typed), f.person, f.directing, f.photo)) + readPeople(text).filter { it.name != f.person }).take(KEEP).map {
            JSONObject().put("q", it.typed).put("n", it.name).put("d", it.directing).put("p", it.photo)
        }).toString()

    fun findPeople(opened: List<Person>, typed: String): List<TmdbDiscover.Found> {
        val q = Wish.norm(typed)
        if (q.length < 2) return emptyList()
        return opened.filter { it.typed.startsWith(q) || (" " + Wish.norm(it.name)).contains(" $q") }.take(3)
            .map { TmdbDiscover.Found(null, it.name, it.directing, photo = it.photo) }
    }

    fun leadPeople(mine: List<TmdbDiscover.Found>, found: List<TmdbDiscover.Found>): List<TmdbDiscover.Found> =
        mine.map { m -> found.firstOrNull { it.person == m.person } ?: m } + found.filter { f -> mine.none { it.person == f.person } }

    /** What a card needs; the page asks for the rest itself. */
    private fun small(p: Pick): JSONObject = p.toJson().apply { remove("similar"); remove("cast"); remove("trailers") }
}
