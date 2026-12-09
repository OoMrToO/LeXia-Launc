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
        if (updatedAt <= 0L) return 0L
        if (System.currentTimeMillis() - updatedAt > MAX_AGE_MS) {
            clear(mediaKey)
            return 0L
        }
        return preferences.getLong("${key}_position", 0L).coerceAtLeast(0L)
    }

    /**
     * Remembers where the viewer is. Answers true when that is the end of the film (the closing
     * credits count as the end): nothing is kept then, so the next start is from the beginning.
     */
    fun save(mediaKey: String, positionMs: Long, durationMs: Long): Boolean {
        if (mediaKey.isBlank()) return false
        changes++
        val position = positionMs.coerceAtLeast(0L)
        val duration = durationMs.coerceAtLeast(0L)
        if (duration > 0L && position >= duration - maxOf(COMPLETION_MARGIN_MS, duration * CREDITS_PERCENT / 100)) {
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
            .apply()
        return false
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

    /**
     * The film or episode last played of a title ([watchKey] is the title's own key): the film
     * page offers to continue it.
     */
    fun saveLast(watchKey: String, mediaKey: String) {
        if (watchKey.isBlank() || mediaKey.isBlank()) return
        val key = prefix(watchKey)
        preferences.edit().putString("${key}_last", mediaKey).apply()
    }

    fun last(watchKey: String): String {
        if (watchKey.isBlank()) return ""
        val key = prefix(watchKey)
        return preferences.getString("${key}_last", null).orEmpty()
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
        e.apply()
        changes++
    }

    private class TitleRecords(val last: String, val seasons: String, val found: Long, val ready: Long, val noDub: Long, val dub: Long)

    private fun titleRecords(watchKey: String): TitleRecords {
        val key = prefix(watchKey)
        return TitleRecords(
            preferences.getString("${key}_last", null).orEmpty(),
            preferences.getString("${key}_seasons", null).orEmpty(),
            preferences.getLong("${key}_found", 0L),
            preferences.getLong("${key}_ready", 0L),
            preferences.getLong("${key}_nodub", 0L),
            preferences.getLong("${key}_dub", 0L)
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
        const val COMPLETION_MARGIN_MS = 15_000L
        /** The last part of a film is its credits; leaving there (92 % and on) is having watched it. */
        const val CREDITS_PERCENT = 8L
        val MAX_AGE_MS = TimeUnit.DAYS.toMillis(30)
    }
}
