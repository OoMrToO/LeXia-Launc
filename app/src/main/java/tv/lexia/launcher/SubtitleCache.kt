package tv.lexia.launcher

import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask

/**
 * The subtitle add-ons' answer for a film or an episode, asked once and shared: the film page asks
 * as it opens, the source page joins that question, and the player (which asks again once the film
 * runs) gets the same list at once, so the film starts with its subtitles. A question still running
 * is waited for, not asked twice. Empty answers are not kept (the player tries again). Slow: never
 * on the main thread.
 */
internal object SubtitleCache {
    private const val KEEP_MS = 30 * 60_000L

    private class Entry(val at: Long, val task: FutureTask<List<MediaSubtitle>>)

    private val entries = ConcurrentHashMap<String, Entry>()

    fun get(repository: MediaAddonRepository, type: String, videoId: String): List<MediaSubtitle> {
        val key = "$type|$videoId"
        val now = System.currentTimeMillis()
        entries.entries.removeIf { now - it.value.at > KEEP_MS }
        val mine = FutureTask { repository.fetchSubtitles(type, videoId) }
        val entry = entries.compute(key) { _, old -> if (old != null && now - old.at <= KEEP_MS) old else Entry(now, mine) }!!
        if (entry.task === mine) mine.run()
        return try {
            entry.task.get().also { if (it.isEmpty()) entries.remove(key, entry) }
        } catch (e: ExecutionException) {
            entries.remove(key, entry)
            throw (e.cause as? Exception) ?: e
        }
    }

    /** Asked in the background now, so it is there when the film starts. */
    fun warm(ctx: android.content.Context, type: String, videoId: String) {
        if (videoId.isBlank()) return
        val app = ctx.applicationContext
        Thread {
            try {
                get(MediaAddonRepository(app), type, videoId)
            } catch (_: Throwable) {
            }
        }.start()
    }
}
