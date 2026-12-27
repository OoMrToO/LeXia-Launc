package tv.lexia.launcher

import android.content.Context
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * Isolated resume store for the media player.
 *
 * Launcher preferences are intentionally left untouched. The media layer can later project
 * these records into LeXia's "Son baktıkların" and "Kaldığın yerden devam et" shelves.
 */
internal class MediaPlaybackStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences(
        FILE_NAME,
        Context.MODE_PRIVATE
    )

    fun resumePositionMs(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        val key = prefix(mediaKey)
        val updatedAt = preferences.getLong("${key}_updated", 0L)
        // Nothing kept: only a read (writing here made every poster read look like a change).
        // However long ago it was: a place is never let go by itself ("Eskiler" is the owner's).
        if (updatedAt <= 0L) return 0L
        return preferences.getLong("${key}_position", 0L).coerceAtLeast(0L)
    }

    /**
     * Remembers where the viewer is. Answers true when that is the end of the film (the closing
     * credits count as the end): nothing is kept then, so the next start is from the beginning.
     * [creditsMs]: where they start, when the player knows; 0: the last minutes count ([tailMs]).
     */
    fun save(mediaKey: String, positionMs: Long, durationMs: Long, creditsMs: Long = 0L): Boolean {
        if (mediaKey.isBlank()) return false
        changes++
        val position = positionMs.coerceAtLeast(0L)
        val duration = durationMs.coerceAtLeast(0L)
        if (duration > 0L && position >= endFrom(mediaKey, duration, creditsMs)) {
            setAside(mediaKey)
            clear(mediaKey)
            return true
        }
        if (position < MIN_RESUME_MS) {
            clear(mediaKey)
            return false
        }

        val key = prefix(mediaKey)
        preferences.edit()
            .putLong("${key}_position", position)
            .putLong("${key}_duration", duration)
            .putLong("${key}_updated", System.currentTimeMillis())
            .apply {
                if (creditsMs > 0L) putLong("${key}_credits", creditsMs)
                else if (preferences.contains("${key}_credits")) remove("${key}_credits")
            }
            .apply()
        return false
    }

    /** From here on [mediaKey] was watched: its credits when known, else its last minutes. */
    private fun endFrom(mediaKey: String, duration: Long, creditsMs: Long): Long =
        if (creditsMs in 1 until duration) minOf(creditsMs, duration - COMPLETION_MARGIN_MS) else duration - tailMs(mediaKey, duration)

    /** Where the credits of [mediaKey] start, as the player knew when its place was kept; 0 when not known. */
    fun creditsMs(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        val key = prefix(mediaKey)
        return preferences.getLong("${key}_credits", 0L)
    }

    /** The place kept for [mediaKey] is in its credits (kept before LeXia knew where they start, or before 23 Aralık). */
    fun atEnd(mediaKey: String): Boolean {
        val position = resumePositionMs(mediaKey)
        val duration = durationMs(mediaKey)
        return position > 0L && duration > 0L && position >= endFrom(mediaKey, duration, creditsMs(mediaKey))
    }

    /** How far into it the viewer is, 0..1; null when nothing is kept (not started, or finished). */
    fun progress(mediaKey: String): Float? {
        val position = resumePositionMs(mediaKey)
        if (position <= 0L) return null
        val key = prefix(mediaKey)
        val duration = preferences.getLong("${key}_duration", 0L)
        return if (duration > 0L) (position.toFloat() / duration).coerceIn(0f, 1f) else null
    }

    /** When [mediaKey] was last played (epoch ms); 0 when never. */
    fun updatedAt(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        val key = prefix(mediaKey)
        return preferences.getLong("${key}_updated", 0L)
    }

    /** The length the player last reported for [mediaKey]; 0 when unknown. */
    fun durationMs(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        val key = prefix(mediaKey)
        return preferences.getLong("${key}_duration", 0L)
    }

    /** Watched to the end (the credits count). */
    fun isFinished(mediaKey: String): Boolean {
        if (mediaKey.isBlank()) return false
        val key = prefix(mediaKey)
        return preferences.getBoolean("${key}_done", false)
    }

    /**
     * What was last played of the title [watchKey] was watched to its end. (A film's own record is under its IMDb
     * id, not under the title's key: asked with that key [isFinished] was always no, 23 Aralık.)
     */
    fun isDone(watchKey: String): Boolean = isFinished(last(watchKey))

    /** The title [watchKey] was finished, or watched for a minute at least. */
    fun isBegun(watchKey: String): Boolean = last(watchKey).let { isFinished(it) || resumePositionMs(it) >= WATCHED_MS }

    /** "İzlendi" put by mistake: taken back. */
    fun unmarkFinished(mediaKey: String) {
        changes++
        if (mediaKey.isBlank()) return
        val key = prefix(mediaKey)
        preferences.edit().remove("${key}_done").apply()
    }

    fun markFinished(mediaKey: String) {
        changes++
        if (mediaKey.isBlank()) return
        val key = prefix(mediaKey)
        preferences.edit().putBoolean("${key}_done", true).apply()
    }

    /** Watched to its end now, seen so by the player or said so by the owner: nothing is left to go on with. */
    fun finish(mediaKey: String) {
        setAside(mediaKey)
        clear(mediaKey)
        markFinished(mediaKey)
    }

    /** "İzlendi" was a mistake: it is as before, left where it was when that is known. */
    fun unfinish(mediaKey: String) {
        unmarkFinished(mediaKey)
        val position = placeAside(mediaKey)
        if (position <= 0L || resumePositionMs(mediaKey) > 0L) return
        val key = prefix(mediaKey)
        val duration = preferences.getLong("${key}_asidelen", 0L)
        preferences.edit()
            // Not in the credits, where it would count as watched again ([WatchMarks]).
            .putLong("${key}_position", if (duration > 0L) minOf(position, duration * 84 / 100) else position)
            .putLong("${key}_duration", duration)
            .putLong("${key}_updated", System.currentTimeMillis())
            .remove("${key}_asidepos")
            .remove("${key}_asidelen")
            .apply()
    }

    /** Where a finished film or episode was before it was finished ([unfinish] goes back there); 0 when not known. */
    fun placeAside(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        val key = prefix(mediaKey)
        return preferences.getLong("${key}_asidepos", 0L)
    }

    private fun setAside(mediaKey: String) {
        val position = resumePositionMs(mediaKey)
        if (position <= 0L) return
        val key = prefix(mediaKey)
        preferences.edit()
            .putLong("${key}_asidepos", position)
            .putLong("${key}_asidelen", preferences.getLong("${key}_duration", 0L))
            .apply()
    }

    /**
     * [mediaKey] of the title [watchKey] is playing, at [positionMs]: "Devam et" goes on from it. An episode
     * looked at for less than a minute (the next one starts by itself, or a wrong one was opened) does not
     * take the series from where it really was (23 Aralık).
     */
    fun saveLastPlayed(watchKey: String, mediaKey: String, positionMs: Long) {
        val now = last(watchKey)
        if (now != mediaKey && positionMs < WATCHED_MS && (isFinished(now) || resumePositionMs(now) >= WATCHED_MS)) return
        // Watched again: a series let go of is followed as before.
        if (positionMs >= WATCHED_MS && isLeft(watchKey)) takeUp(watchKey)
        saveLast(watchKey, mediaKey)
    }

    /**
     * The film or episode last played of a title ([watchKey] is the title's own key): the film
     * page offers to continue it.
     */
    fun saveLast(watchKey: String, mediaKey: String) {
        if (watchKey.isBlank() || mediaKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().putString("${key}_last", mediaKey).apply()
    }

    /**
     * "Diziyi bıraktım" (kullanıcı, 23 Aralık): LeXia says nothing more of the series [watchKey] and it leaves "Yarım
     * kalanlar" and Takvim. Every place and finish stays; an episode watched brings it back ([saveLastPlayed]).
     */
    fun letGo(watchKey: String) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().putLong("${key}_left", System.currentTimeMillis()).apply()
        changes++
    }

    /** [letGo] taken back. */
    fun takeUp(watchKey: String) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().remove("${key}_left").apply()
        changes++
    }

    fun isLeft(watchKey: String): Boolean {
        if (watchKey.isBlank()) return false
        val key = prefix(watchKey)
        return preferences.getLong("${key}_left", 0L) > 0L
    }

    /** Nothing of this title is started any more (its only "İzlendi" was a mistake). */
    fun forgetLast(watchKey: String) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().remove("${key}_last").apply()
        changes++
    }

    fun last(watchKey: String): String {
        if (watchKey.isBlank()) return ""
        val key = prefix(watchKey)
        return preferences.getString("${key}_last", null).orEmpty()
    }

    /** Where the viewer fell asleep in a series: the episode and place the remote was last touched at, and what played out after it. */
    class Doze(val mediaKey: String, val positionMs: Long, val at: Long, val past: List<String>)

    fun saveDoze(watchKey: String, doze: Doze) {
        if (watchKey.isBlank() || doze.mediaKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit()
            .putString("${key}_dozekey", doze.mediaKey)
            .putLong("${key}_dozepos", doze.positionMs)
            .putLong("${key}_dozeat", doze.at)
            .putString("${key}_dozepast", doze.past.joinToString("\n"))
            .apply()
    }

    /** [saveDoze]'s record, for three days and while the series has not been taken back before it; null otherwise. */
    fun doze(watchKey: String, now: Long = System.currentTimeMillis()): Doze? {
        if (watchKey.isBlank()) return null
        val key = prefix(watchKey)
        val mediaKey = preferences.getString("${key}_dozekey", null).orEmpty()
        val at = preferences.getLong("${key}_dozeat", 0L)
        if (mediaKey.isEmpty() || now - at > DOZE_MS) return null
        val there = Ep.of(mediaKey) ?: return null
        if (Ep.of(last(watchKey))?.let { it > there } != true) return null
        val past = preferences.getString("${key}_dozepast", null).orEmpty().split("\n").filter { it.isNotEmpty() }
        return Doze(mediaKey, preferences.getLong("${key}_dozepos", 0L), at, past)
    }

    fun clearDoze(watchKey: String) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        if (!preferences.contains("${key}_dozekey")) return
        preferences.edit().remove("${key}_dozekey").remove("${key}_dozepos").remove("${key}_dozeat").remove("${key}_dozepast").apply()
    }

    /**
     * "Evet, uyumuşum": the series is back where the remote was last touched. What played out after it is not
     * watched any more, the one it stopped in is not started. Answers the episodes whose finish was taken back.
     */
    fun wake(watchKey: String): List<String> {
        val doze = doze(watchKey) ?: return emptyList()
        val stopped = last(watchKey)
        val back = doze.past.filter { isFinished(it) }
        val key = prefix(doze.mediaKey)
        val length = durationMs(doze.mediaKey).takeIf { it > 0L } ?: preferences.getLong("${key}_asidelen", 0L)
        for (k in back) unmarkFinished(k)
        for (k in back + stopped) if (k != doze.mediaKey) clear(k)
        unmarkFinished(doze.mediaKey)
        save(doze.mediaKey, doze.positionMs, length)
        saveLast(watchKey, doze.mediaKey)
        clearDoze(watchKey)
        return back
    }

    /** What is kept of [keys] (titles or episodes) as it is now; the answer puts it back ("Geri al"). */
    fun snapshot(vararg keys: String): () -> Unit {
        val names = keys.filter { it.isNotBlank() }.map { prefix(it) + "_" }
        fun mine() = preferences.all.filterKeys { k -> names.any { k.startsWith(it) } }
        val before = mine()
        return {
            val edit = preferences.edit()
            for (k in mine().keys) if (k !in before) edit.remove(k)
            for ((k, v) in before) when (v) {
                is Long -> edit.putLong(k, v)
                is Boolean -> edit.putBoolean(k, v)
                is String -> edit.putString(k, v)
                is Int -> edit.putInt(k, v)
            }
            edit.apply()
            changes++
        }
    }

    /**
     * How many episodes each season of a series ([watchKey]) has out, as the episode list last
     * showed it: "1:10,2:8". The episode after a season's last one is the next season's first.
     */
    fun saveSeasons(watchKey: String, sizes: Map<Int, Int>) {
        if (watchKey.isBlank() || sizes.isEmpty()) return
        val key = prefix(watchKey)
        val text = sizes.entries.filter { it.key > 0 && it.value > 0 }.sortedBy { it.key }.joinToString(",") { "${it.key}:${it.value}" }
        if (text.isEmpty() || preferences.getString("${key}_seasons", null) == text) return
        preferences.edit().putString("${key}_seasons", text).apply()
        changes++
    }

    /** [saveSeasons]' record; empty when the episode list was never seen. */
    fun seasons(watchKey: String): Map<Int, Int> {
        if (watchKey.isBlank()) return emptyMap()
        val key = prefix(watchKey)
        return preferences.getString("${key}_seasons", null).orEmpty().split(",").mapNotNull { part ->
            val (s, n) = part.split(":").takeIf { it.size == 2 } ?: return@mapNotNull null
            val season = s.toIntOrNull() ?: return@mapNotNull null
            val size = n.toIntOrNull() ?: return@mapNotNull null
            season to size
        }.toMap()
    }

    /** Sources were found for this title ([watchKey], the title's own key): its poster says so. */
    fun markAvailable(watchKey: String) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().putLong("${key}_found", System.currentTimeMillis()).apply()
    }

    /** Sources were ever found for this title (by the source page or while the TV rested). */
    fun everFound(watchKey: String): Boolean {
        if (watchKey.isBlank()) return false
        val key = prefix(watchKey)
        return preferences.getLong("${key}_found", 0L) > 0L
    }

    /** A Listem film became watchable while the TV rested, the first time: the bell says so. */
    fun markReady(watchKey: String) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().putLong("${key}_ready", System.currentTimeMillis()).apply()
    }

    /** When [markReady] was put (0 = never). */
    fun readyAt(watchKey: String): Long {
        if (watchKey.isBlank()) return 0L
        val key = prefix(watchKey)
        return preferences.getLong("${key}_ready", 0L)
    }

    /**
     * What the TV saw of this title's sources while it rested: [dubbed] when one was Türkçe dublaj.
     * The first time a dub shows up after sources without one were seen, the bell says so.
     */
    fun noteDub(watchKey: String, dubbed: Boolean) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        val noDub = preferences.getLong("${key}_nodub", 0L)
        val edit = preferences.edit()
        if (!dubbed) {
            if (noDub == 0L) edit.putLong("${key}_nodub", System.currentTimeMillis())
        } else if (noDub > 0L && preferences.getLong("${key}_dub", 0L) == 0L) {
            edit.putLong("${key}_dub", System.currentTimeMillis())
        }
        edit.apply()
    }

    /** When Türkçe dublaj came for this title (0 = never seen coming). */
    fun dubAt(watchKey: String): Long {
        if (watchKey.isBlank()) return 0L
        val key = prefix(watchKey)
        return preferences.getLong("${key}_dub", 0L)
    }

    /** Sources were found within the last week (links on these sites do not last much longer). */
    fun isAvailable(watchKey: String): Boolean {
        if (watchKey.isBlank()) return false
        val key = prefix(watchKey)
        val at = preferences.getLong("${key}_found", 0L)
        return at > 0L && System.currentTimeMillis() - at < TimeUnit.DAYS.toMillis(7)
    }

    /** How much later (or earlier, when negative) the viewer set this film's subtitles. */
    fun subtitleDelayMs(mediaKey: String): Long {
        if (mediaKey.isBlank()) return 0L
        val key = prefix(mediaKey)
        return preferences.getLong("${key}_subdelay", 0L)
    }

    fun saveSubtitleDelay(mediaKey: String, delayMs: Long) {
        if (mediaKey.isBlank()) return
        val key = prefix(mediaKey)
        if (delayMs == 0L) preferences.edit().remove("${key}_subdelay").apply()
        else preferences.edit().putLong("${key}_subdelay", delayMs).apply()
    }

    /** "Ses gecikmesi" the viewer set for this film or series ([watchKey]) with a copy from [site] (ms); another site's copy has its own. */
    fun soundDelayMs(watchKey: String, site: String): Int {
        if (watchKey.isBlank()) return 0
        val key = prefix(watchKey)
        return if (preferences.getString("${key}_soundsite", "") == site) preferences.getInt("${key}_sounddelay", 0) else 0
    }

    fun saveSoundDelay(watchKey: String, site: String, delayMs: Int) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        if (delayMs == 0) preferences.edit().remove("${key}_sounddelay").remove("${key}_soundsite").apply()
        else preferences.edit().putInt("${key}_sounddelay", delayMs).putString("${key}_soundsite", site).apply()
    }

    /** "Sesi yükselt" the viewer set for this film or series ([watchKey]), dB; 0: none. */
    fun louderDb(watchKey: String): Int {
        if (watchKey.isBlank()) return 0
        val key = prefix(watchKey)
        return preferences.getInt("${key}_louder", 0)
    }

    fun saveLouder(watchKey: String, db: Int) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        if (db == 0) preferences.edit().remove("${key}_louder").apply()
        else preferences.edit().putInt("${key}_louder", db).apply()
    }

    /** "Ses tarzı" and "Görüntü" the viewer gave this film or series ([com.nuvio.tv.LeXiaTitleLook]); "": as the rest. */
    fun ownLook(watchKey: String): Pair<String, String> {
        if (watchKey.isBlank()) return "" to ""
        val key = prefix(watchKey)
        return preferences.getString("${key}_ownsound", "").orEmpty() to preferences.getString("${key}_ownfit", "").orEmpty()
    }

    /** null: that one stayed. */
    fun saveOwnLook(watchKey: String, sound: String?, picture: String?) {
        if (watchKey.isBlank()) return
        val key = prefix(watchKey)
        val e = preferences.edit()
        if (sound != null) { if (sound.isEmpty()) e.remove("${key}_ownsound") else e.putString("${key}_ownsound", sound) }
        if (picture != null) { if (picture.isEmpty()) e.remove("${key}_ownfit") else e.putString("${key}_ownfit", picture) }
        e.apply()
    }

    fun clear(mediaKey: String) {
        if (mediaKey.isBlank()) return
        val key = prefix(mediaKey)
        // Already nothing there: no change, so the home screen is not built again for it.
        if (!preferences.contains("${key}_updated") && !preferences.contains("${key}_position")) return
        changes++
        preferences.edit()
            .remove("${key}_position")
            .remove("${key}_duration")
            .remove("${key}_updated")
            .remove("${key}_credits")
            .apply()
    }

    /**
     * The title once kept under [from] is now kept under [to] ([TitleIds]): what was kept under
     * [from] is copied (where it was left, if more recent; the season sizes and the notices, if
     * [to] has none). [from]'s own records stay.
     */
    fun adoptTitle(from: String, to: String) {
        if (from.isBlank() || to.isBlank() || from == to) return
        val old = titleRecords(from)
        val now = titleRecords(to)
        val last = old.last.takeIf { it.isNotEmpty() && (now.last.isEmpty() || updatedAt(it) > updatedAt(now.last)) }
        val key = prefix(to)
        val e = preferences.edit()
        last?.let { e.putString("${key}_last", it) }
        if (now.seasons.isEmpty() && old.seasons.isNotEmpty()) e.putString("${key}_seasons", old.seasons)
        if (now.found == 0L && old.found > 0L) e.putLong("${key}_found", old.found)
        if (now.ready == 0L && old.ready > 0L) e.putLong("${key}_ready", old.ready)
        if (now.noDub == 0L && old.noDub > 0L) e.putLong("${key}_nodub", old.noDub)
        if (now.dub == 0L && old.dub > 0L) e.putLong("${key}_dub", old.dub)
        // Let go of under its old name, and not watched since under the new one.
        if (now.left == 0L && old.left > updatedAt(now.last)) e.putLong("${key}_left", old.left)
        // How it sounds and looks goes with it too.
        val look = ownLook(from)
        val has = ownLook(to)
        if (has.first.isEmpty() && look.first.isNotEmpty()) e.putString("${key}_ownsound", look.first)
        if (has.second.isEmpty() && look.second.isNotEmpty()) e.putString("${key}_ownfit", look.second)
        val db = louderDb(from)
        if (db != 0 && !preferences.contains("${key}_louder")) e.putInt("${key}_louder", db)
        e.apply()
        changes++
    }

    private class TitleRecords(val last: String, val seasons: String, val found: Long, val ready: Long, val noDub: Long, val dub: Long, val left: Long)

    private fun titleRecords(watchKey: String): TitleRecords {
        val key = prefix(watchKey)
        return TitleRecords(
            preferences.getString("${key}_last", null).orEmpty(),
            preferences.getString("${key}_seasons", null).orEmpty(),
            preferences.getLong("${key}_found", 0L),
            preferences.getLong("${key}_ready", 0L),
            preferences.getLong("${key}_nodub", 0L),
            preferences.getLong("${key}_dub", 0L),
            preferences.getLong("${key}_left", 0L)
        )
    }

    private fun prefix(mediaKey: String): String = prefixes.getOrPut(mediaKey) {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(mediaKey.toByteArray(Charsets.UTF_8))
        "item_" + digest.take(12).joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** A key's stored name, worked out once (a hash per poster read otherwise). */
        private val prefixes = java.util.concurrent.ConcurrentHashMap<String, String>()

        /** Goes up whenever a place or a finish is written: posters showing progress redraw then. */
        @Volatile
        var changes = 0
            private set

        const val FILE_NAME = "media_playback"
        const val MIN_RESUME_MS = 5_000L
        /** From a minute on it was watched, not only looked at. */
        const val WATCHED_MS = 60_000L
        private const val DOZE_MS = 3 * 24 * 60 * 60_000L
        const val COMPLETION_MARGIN_MS = 15_000L
        /** The last part of a film is its credits; leaving there (92 % and on) is having watched it. */
        const val CREDITS_PERCENT = 8L
        /** But no more than this: 8 % of a 140-minute episode was its last 11 minutes, story and all (23 Aralık). */
        const val EPISODE_TAIL_MS = 4 * 60_000L
        const val FILM_TAIL_MS = 10 * 60_000L
        private val EPISODE = Regex(":\\d+:\\d+$")

        /** How much of the end of [mediaKey] is taken for its credits when nobody knows where they start. */
        fun tailMs(mediaKey: String, durationMs: Long): Long = maxOf(COMPLETION_MARGIN_MS,
            minOf(durationMs * CREDITS_PERCENT / 100, if (EPISODE.containsMatchIn(mediaKey)) EPISODE_TAIL_MS else FILM_TAIL_MS))
    }
}
