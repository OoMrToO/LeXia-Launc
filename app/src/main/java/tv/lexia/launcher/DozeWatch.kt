package tv.lexia.launcher

import java.util.Calendar

/**
 * "Uyuduğun yer": episodes go on by themselves, so the viewer who falls asleep finds the series two
 * episodes on. The place where the remote was last touched is noted while a series plays; when, at
 * night, another episode plays on more than [QUIET_MS] after that touch, it is kept
 * ([MediaPlaybackStore.saveDoze]) and the series' page offers to go back to it. Nothing is asked while
 * the film plays and nothing kept changes until the viewer says so. Played on for three minutes with
 * the remote in hand, the note goes.
 */
internal object DozeWatch {
    private const val QUIET_MS = 75 * 60_000L
    private const val AWAKE_MS = 3 * 60_000L

    /** The remote was used outside the player (the source page), or the page was opened by hand. */
    @Volatile private var touchedAt = 0L

    private var title = ""
    private var touch = 0L
    private var key = ""
    private var place = 0L
    private var awake = false
    private val past = LinkedHashSet<String>()

    fun touched(uptime: Long = android.os.SystemClock.uptimeMillis()) {
        touchedAt = uptime
    }

    /** [mediaKey] of the series [watchKey] plays, at [positionMs] (each time the player saves its place). */
    @Synchronized
    fun at(
        store: MediaPlaybackStore, watchKey: String, mediaKey: String, positionMs: Long,
        playerTouch: Long = com.nuvio.tv.LeXiaPlayerActivity.lastKeyAt,
        uptime: Long = android.os.SystemClock.uptimeMillis(), now: Long = System.currentTimeMillis()
    ) {
        val last = maxOf(touchedAt, playerTouch)
        if (watchKey != title || last != touch) {
            title = watchKey
            touch = last
            key = mediaKey
            place = positionMs
            awake = false
            past.clear()
            return
        }
        val quiet = uptime - touch
        if (mediaKey != key) {
            if (quiet >= QUIET_MS && atNight(now - quiet)) {
                store.saveDoze(watchKey, MediaPlaybackStore.Doze(key, place, now, past.toList()))
            }
        } else if (!awake && quiet >= AWAKE_MS) {
            awake = true
            store.clearDoze(watchKey)
        }
    }

    /** [mediaKey] played out: when nobody touched the remote since, it is one of those slept through. */
    @Synchronized
    fun finished(watchKey: String, mediaKey: String, playerTouch: Long = com.nuvio.tv.LeXiaPlayerActivity.lastKeyAt) {
        if (watchKey == title && maxOf(touchedAt, playerTouch) == touch) past.add(mediaKey)
    }

    private fun atNight(at: Long): Boolean =
        Calendar.getInstance().apply { timeInMillis = at }.get(Calendar.HOUR_OF_DAY).let { it >= 20 || it < 7 }
}
