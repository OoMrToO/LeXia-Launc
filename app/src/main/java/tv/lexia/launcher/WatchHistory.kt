package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * What was watched in LeXia: each title once (its page data, so it stays after it leaves the day's
 * list), when it was last played, and when films and episodes were finished. Where it was left is
 * still the player's record ([MediaPlaybackStore]); this keeps the titles and the dates.
 */
internal class WatchHistory(context: Context) {
    private val app = context.applicationContext
    private val preferences = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    class Entry(val pick: Pick, val playedAt: Long, val finishedAt: Long)

    /** A film or episode finished, for the month's count. */
    class Finish(val key: String, val mediaKey: String, val at: Long)

    private fun read(name: String): JSONArray = try {
        JSONArray(preferences.getString(name, "[]"))
    } catch (e: Exception) {
        JSONArray()
    }

    /**
     * Every title once, last played first. A title kept twice (before [TitleIds], a new backdrop
     * made it a new title) is one: its last play, its last finish, its newest page.
     */
    fun entries(): List<Entry> {
        // Read again only when the record changed: the home screen asks on every return (the bell,
        // "Kaldığın yerden"), and 300 titles read anew each time stuttered the way back (TV, 14 Aralık).
        val raw = preferences.getString(KEY_TITLES, "[]") ?: "[]"
        memo?.let { (text, list) -> if (text === raw) return list }
        val list = joined(entriesAsKept(), emptyList()).sortedByDescending { it.playedAt }
        memo = raw to list
        return list
    }

    /**
     * "Yarım kalanlar", the same on every page: what was left half way or between two episodes, but for what the
     * owner took out by hand ([off]: [Prefs.contOff]) or let go of ("Diziyi bıraktım"); last played first. Those left for a month are ABANDONED.
     */
    fun going(store: MediaPlaybackStore, off: Map<String, Long>): List<Pair<Pick, WatchState>> = entries()
        .filter { e -> !Remote.isHidden(e.pick) && (off[e.pick.key] ?: -1L) < e.playedAt && !store.isLeft(e.pick.key) }
        .map { e -> e.pick to WatchState.of(store, e, e.pick) }
        .filter { it.second.continues }

    /** The records as written, a title kept twice still twice ([TitleIds] brings them together). */
    internal fun entriesAsKept(): List<Entry> {
        val a = read(KEY_TITLES)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val p = o.optJSONObject("pick")?.let { runCatching { Pick.from(it) }.getOrNull() } ?: return@mapNotNull null
            Entry(p, o.optLong("played"), o.optLong("finished"))
        }.sortedByDescending { it.playedAt }
    }

    fun finishes(): List<Finish> {
        val a = read(KEY_FINISHES)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Finish(o.optString("key"), o.optString("media"), o.optLong("at"))
        }
    }

    private fun write(entries: List<Entry>) {
        TitleIds.remember(entries.map { it.pick })
        val a = JSONArray()
        entries.sortedByDescending { it.playedAt }.forEachIndexed { i, e ->
            a.put(JSONObject().put("pick", small(e.pick.toJson(), i)).put("played", e.playedAt).put("finished", e.finishedAt))
        }
        preferences.edit().putString(KEY_TITLES, a.toString()).apply()
    }

    /**
     * No title is ever dropped (26 Aralık), so each takes little room: its similar
     * titles, most of its page, without their stories, and for the [WITH_SIMILAR] played last only.
     */
    private fun small(pick: JSONObject, place: Int): JSONObject {
        if (place >= WITH_SIMILAR) pick.remove("similar")
        val similar = pick.optJSONArray("similar") ?: return pick
        for (i in 0 until similar.length()) similar.optJSONObject(i)?.remove("overview")
        return pick
    }

    /** [p] was started (or went on) now. */
    fun played(p: Pick) = synchronized(LOCK) {
        Taste.played(app, p)
        val all = entries()
        val old = all.firstOrNull { it.pick.key == p.key }
        write(all.filter { it.pick.key != p.key } + Entry(p, System.currentTimeMillis(), old?.finishedAt ?: 0L))
    }

    /** [mediaKey] (the film, or one episode of [p]) was watched to the end now; counted once. */
    fun finished(p: Pick, mediaKey: String) = synchronized(LOCK) {
        val now = System.currentTimeMillis()
        val list = finishes()
        if (list.none { it.mediaKey == mediaKey && now - it.at < SAME_FINISH_MS }) {
            val a = JSONArray()
            (list + Finish(p.key, mediaKey, now)).forEach {
                a.put(JSONObject().put("key", it.key).put("media", it.mediaKey).put("at", it.at))
            }
            preferences.edit().putString(KEY_FINISHES, a.toString()).apply()
        }
        val all = entries()
        val old = all.firstOrNull { it.pick.key == p.key }
        write(all.filter { it.pick.key != p.key } + Entry(p, old?.playedAt?.takeIf { it > 0 } ?: now, now))
    }

    /** The finish of [mediaKey] was a mistake: it is not counted, and [p] is finished when it was before that. */
    fun unfinished(p: Pick, mediaKey: String) = synchronized(LOCK) {
        val list = finishes()
        val wrong = list.lastOrNull { it.mediaKey == mediaKey }
        val rest = list.filter { it !== wrong }
        if (wrong != null) {
            val a = JSONArray()
            rest.forEach { a.put(JSONObject().put("key", it.key).put("media", it.mediaKey).put("at", it.at)) }
            preferences.edit().putString(KEY_FINISHES, a.toString()).apply()
        }
        val all = entries()
        val old = all.firstOrNull { it.pick.key == p.key } ?: return@synchronized
        write(all.filter { it !== old } + Entry(old.pick, old.playedAt, rest.filter { it.key == p.key }.maxOfOrNull { it.at } ?: 0L))
    }

    /** Titles played before the history was kept: those still in the day's list are added once. */
    fun adopt(picks: List<Pick>, store: MediaPlaybackStore) = synchronized(LOCK) {
        val all = entries()
        val known = all.map { it.pick.key }.toSet()
        val found = picks.distinctBy { it.key }.filter { it.key !in known }.mapNotNull { p ->
            val last = store.last(p.key).takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val at = store.updatedAt(last)
            Entry(p, at, if (store.isFinished(last)) at else 0L)
        }
        if (found.isNotEmpty()) write(all + found)
    }

    /**
     * A backup's history ([titles], [finishes] as kept) added to this one record by record: a title
     * on both sides is one, with its later play and finish; a finish is counted once.
     */
    fun merge(titles: String?, finishes: String?) = synchronized(LOCK) {
        val theirs = try { JSONArray(titles ?: "[]") } catch (e: Exception) { JSONArray() }
        val other = (0 until theirs.length()).mapNotNull { i ->
            val o = theirs.optJSONObject(i) ?: return@mapNotNull null
            val p = o.optJSONObject("pick")?.let { runCatching { Pick.from(it) }.getOrNull() } ?: return@mapNotNull null
            Entry(p, o.optLong("played"), o.optLong("finished"))
        }
        if (other.isNotEmpty()) write(joined(entriesAsKept(), other))
        val done = try { JSONArray(finishes ?: "[]") } catch (e: Exception) { JSONArray() }
        if (done.length() == 0) return@synchronized
        val list = finishes()
        val seen = list.map { it.mediaKey to it.at }.toHashSet()
        val added = (0 until done.length()).mapNotNull { i ->
            val o = done.optJSONObject(i) ?: return@mapNotNull null
            Finish(o.optString("key"), o.optString("media"), o.optLong("at")).takeIf { it.mediaKey.isNotEmpty() && seen.add(it.mediaKey to it.at) }
        }
        if (added.isEmpty()) return@synchronized
        val a = JSONArray()
        (list + added).sortedBy { it.at }.forEach {
            a.put(JSONObject().put("key", it.key).put("media", it.mediaKey).put("at", it.at))
        }
        preferences.edit().putString(KEY_FINISHES, a.toString()).commit()
    }

    fun remove(key: String) = synchronized(LOCK) {
        write(entries().filter { it.pick.key != key })
    }

    /** [remove] was a mistake: [entry] is back as it was. */
    fun putBack(entry: Entry) = synchronized(LOCK) {
        write(entries().filter { it.pick.key != entry.pick.key } + entry)
    }

    companion object {
        const val FILE = "watch_history"
        const val KEY_TITLES = "titles"
        const val KEY_FINISHES = "finishes"

        /** Two histories as one: a title on both sides once, with its later play and finish and newest page. */
        internal fun joined(here: List<Entry>, backup: List<Entry>): List<Entry> = (here + backup)
            .groupBy { it.pick.key }
            .map { (_, same) ->
                if (same.size == 1) same[0]
                else Entry(same.maxByOrNull { it.playedAt }!!.pick, same.maxOf { it.playedAt }, same.maxOf { it.finishedAt })
            }
        private const val WITH_SIMILAR = 300
        /** One finish counted per film or episode within a day (the player may report twice). */
        private const val SAME_FINISH_MS = 24 * 60 * 60 * 1000L
        private val LOCK = Any()
        /** The last [entries] with the text it was read from. */
        @Volatile private var memo: Pair<String, List<Entry>>? = null
    }
}
