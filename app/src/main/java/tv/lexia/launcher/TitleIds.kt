package tv.lexia.launcher

import android.content.Context
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * One lasting name per film or series ([Pick.key]), whatever picture TMDB shows for it today.
 *
 * A title's key has always been its backdrop's path (its name when it has none), and everything the
 * owner keeps is filed under it: Listem, İzlediklerim, likes, where it was left. When TMDB changes a
 * film's backdrop, the same film came back under a new key and lost all that. Here each title that
 * is kept somewhere is remembered by what really names it — TMDB's number with its kind ("tv" 1399),
 * and its IMDb number — together with the key it was kept under. From then on that key is its key.
 *
 * Only certain matches join: the same TMDB number and kind, or the same IMDb number. Never a name or
 * a year (two films can share both), and when the TMDB number and the IMDb number point at two
 * different kept titles, nothing is joined. A title with neither number keeps its picture's key.
 *
 * Only titles kept somewhere are remembered (Listem, history, reminders, recently opened), so the
 * file stays small. Nothing kept is ever removed: on the first start, keys that one title was kept
 * under before are brought together under one ([seed]), and the old records stay where they were.
 */
internal object TitleIds {
    private const val FILE = "title_ids"
    /** Bump to run [seed] again on every TV (it only copies, so running it twice is harmless). */
    private const val SEED_VERSION = 1

    /** TMDB kind and number ("tv:1399") or IMDb number ("tt0944947") to the key the title is kept under. */
    private val keys = ConcurrentHashMap<String, String>()
    /** A kept key to its TMDB kind and number, when it has one (the other way round). */
    private val tmdbOf = ConcurrentHashMap<String, String>()
    private val LOCK = Any()
    @Volatile private var prefs: android.content.SharedPreferences? = null

    private fun tmdb(kind: String, id: Int): String? =
        if (id > 0) (if (kind == "tv") "tv:" else "movie:") + id else null

    private fun imdb(id: String): String? = id.takeIf { it.startsWith("tt") }

    /** The picture's key, as before ([Pick.key] without this file). */
    fun raw(p: Pick): String = p.identityBackdrop.ifEmpty { p.title }

    /**
     * A key made from a picture ("/abc.jpg"): one title's own. A key made from a name ("Ev", a title
     * with no picture) may be another film's too, so it is never remembered nor joined.
     */
    private fun pictureKey(k: String) = k.startsWith("/")

    /** Goes up whenever a title gets a key: [Pick] keeps its key until then. */
    @Volatile var version = 0
        private set

    /** [Pick.key]: the key this title is kept under, or its picture's key when it is kept nowhere yet. */
    fun key(p: Pick): String {
        if (keys.isEmpty()) return raw(p)
        return known(p) ?: raw(p)
    }

    /** The key a certain match says [p] is kept under; null when none (or two that disagree). */
    private fun known(p: Pick): String? {
        val t = tmdb(p.kind, p.id)
        val byTmdb = t?.let { keys[it] }
        if (byTmdb != null) return byTmdb
        // By the IMDb number only when the title it names has no other TMDB number: a wrong IMDb
        // number on one page must not make it another film.
        val byImdb = imdb(p.imdbId)?.let { keys[it] } ?: return null
        val other = tmdbOf[byImdb]
        return if (t == null || other == null || other == t) byImdb else null
    }

    /**
     * [picks] are kept somewhere now (Listem, history…): each is remembered under the key it has
     * now, unless it is already known. Answers true when anything new was remembered.
     */
    fun remember(picks: Collection<Pick>): Boolean {
        if (prefs == null) return false
        var added = false
        synchronized(LOCK) {
            for (p in picks) {
                val k = key(p)
                if (!pictureKey(k)) continue
                val t = tmdb(p.kind, p.id)
                val i = imdb(p.imdbId)
                if (t == null && i == null) continue
                // An IMDb number already given to another title, or a TMDB number given to another
                // key, is not taken over: an uncertain match joins nothing.
                if (t != null && keys.putIfAbsent(t, k) == null) {
                    tmdbOf.putIfAbsent(k, t)
                    added = true
                }
                if (i != null && (t == null || keys[t] == k) && keys.putIfAbsent(i, k) == null) added = true
            }
            if (added) {
                version++
                save()
            }
        }
        return added
    }

    fun remember(p: Pick) = remember(listOf(p))

    private fun save() {
        val o = JSONObject()
        for ((id, k) in keys) o.put(id, k)
        prefs?.edit()?.putString("ids", o.toString())?.apply()
    }

    /** The film catalogue's number of the title kept under [key] ("movie" or "tv"); null when it is not known. */
    fun numberOf(key: String): Pair<String, Int>? =
        tmdbOf[key]?.let { t -> t.substringAfter(':').toIntOrNull()?.let { t.substringBefore(':') to it } }

    /** Tests: back to knowing nothing (as on a TV before [init]). */
    internal fun forget(): Unit = synchronized(LOCK) {
        keys.clear()
        tmdbOf.clear()
        prefs = null
        version++
        Unit
    }

    /** At start (App), before any page: the kept titles are read, and on the first start brought together. */
    fun init(ctx: Context) {
        val store = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        synchronized(LOCK) {
            keys.clear()
            tmdbOf.clear()
            prefs = store
            try {
                val o = JSONObject(store.getString("ids", "{}") ?: "{}")
                for (id in o.keys()) o.optString(id).takeIf { it.isNotEmpty() }?.let {
                    keys[id] = it
                    if (!id.startsWith("tt")) tmdbOf.putIfAbsent(it, id)
                }
            } catch (_: Exception) {
            }
            version++
        }
        if (store.getInt("titleSeed", 0) < SEED_VERSION) {
            // Marked done only once everything it wrote is on the disk: cut off half way (the TV
            // turned off), it runs again at the next start, and running again copies nothing twice.
            val done = try {
                seed(ctx)
                true
            } catch (_: Exception) {
                false
            }
            if (done) store.edit().putInt("titleSeed", SEED_VERSION).commit()
        }
    }

    /**
     * The first start with this file: every kept title is remembered, the ones with a record of where
     * they were left first (their key is the one the player's record uses). A title kept under two
     * keys (its backdrop changed) gets the records of the other key copied to the key it keeps:
     * where it was left (if more recent), the "İzledim", "Beğendim" or "İlgimi çekmiyor" mark, when
     * it came into Listem. No record is deleted. The same title twice in Listem, the reminders or
     * "Son baktıkların" stays once; the lists as they were are kept aside first ("seedLists").
     *
     * Every step only adds what is missing, so running it again (after it was cut off) changes
     * nothing that was already done.
     */
    private fun seed(ctx: Context) {
        val prefs = Prefs(ctx)
        val history = WatchHistory(ctx)
        val entries = history.entriesAsKept()
        val watchlist = prefs.watchlist
        val reminders = prefs.reminders
        val recent = prefs.recent
        // History first, newest play first: its key is the one with the record of where it was left.
        val all = entries.sortedByDescending { it.playedAt }.map { it.pick } + watchlist + reminders + recent
        val aliases = HashSet<Pair<String, String>>()
        synchronized(LOCK) {
            for (p in all) {
                remember(listOf(p))
                val from = raw(p)
                val to = key(p)
                if (from != to && pictureKey(from) && pictureKey(to)) aliases.add(from to to)
            }
        }
        // A picture two titles share (TMDB does that now and then): it says nothing certain, not joined.
        val joined = aliases.groupBy { it.first }.filterValues { it.size == 1 }.map { it.value[0] }
        if (joined.isEmpty()) return
        val store = this.prefs
        if (store != null && !store.contains("seedLists")) {
            val o = JSONObject()
                .put("watch", ctx.applicationContext.getSharedPreferences(LAUNCHER, Context.MODE_PRIVATE).getString("watch", "[]"))
                .put("remind", ctx.applicationContext.getSharedPreferences(LAUNCHER, Context.MODE_PRIVATE).getString("remind", "[]"))
                .put("recentFilms", ctx.applicationContext.getSharedPreferences(LAUNCHER, Context.MODE_PRIVATE).getString("recentFilms", "[]"))
            store.edit().putString("seedLists", o.toString()).commit()
        }
        val playback = MediaPlaybackStore(ctx)
        for ((from, to) in joined) playback.adoptTitle(from, to)
        val watched = prefs.watched
        val newWatched = joined.filter { it.first in watched && it.second !in watched }.map { it.second }
        if (newWatched.isNotEmpty()) prefs.watched = watched + newWatched
        val liked = prefs.liked
        val newLiked = joined.filter { it.first in liked && it.second !in liked }.associate { it.second to liked.getValue(it.first) }
        if (newLiked.isNotEmpty()) prefs.liked = liked + newLiked
        val disliked = prefs.disliked
        val newDisliked = joined.filter { it.first in disliked && it.second !in disliked }.associate { it.second to disliked.getValue(it.first) }
        if (newDisliked.isNotEmpty()) {
            val names = prefs.dislikedNames
            prefs.dislikedNames = names + joined.filter { it.second in newDisliked && it.first in names }.associate { it.second to names.getValue(it.first) }
            prefs.disliked = disliked + newDisliked
        }
        // "Biriktir", and what was taken out of "Yarım kalanlar" (the later of the two dates).
        val batch = prefs.batchSeries
        val newBatch = joined.filter { it.first in batch && it.second !in batch }.map { it.second }
        if (newBatch.isNotEmpty()) prefs.batchSeries = batch + newBatch
        val off = prefs.contOff
        val newOff = joined.filter { (from, to) -> (off[from] ?: 0L) > (off[to] ?: 0L) }.associate { (from, to) -> to to off.getValue(from) }
        if (newOff.isNotEmpty()) prefs.contOff = off + newOff
        val added = prefs.listAdded
        val moved = joined.filter { it.first in added }
            .associate { (from, to) -> to to minOf(added.getValue(from), added[to] ?: Long.MAX_VALUE) }
            .filter { (k, v) -> added[k] != v }
        if (moved.isNotEmpty()) prefs.listAdded = added + moved
        // (Listem's own setter keeps each title's date, the one just moved to its key.)
        if (watchlist.distinctBy { it.key }.size != watchlist.size) prefs.watchlist = watchlist.distinctBy { it.key }
        if (recent.distinctBy { it.key }.size != recent.size) prefs.recent = recent.distinctBy { it.key }
        if (reminders.distinctBy { it.key }.size != reminders.size) prefs.reminders = reminders.distinctBy { it.key }
        // Everything above was written in the background (apply): put on the disk now, before
        // [init] marks it done.
        for (file in listOf(LAUNCHER, MediaPlaybackStore.FILE_NAME, FILE)) ctx.applicationContext.getSharedPreferences(file, Context.MODE_PRIVATE).edit().commit()
    }

    private const val LAUNCHER = "launcher"
}
