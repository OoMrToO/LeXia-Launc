package tv.lexia.launcher

import android.graphics.Color
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout

/**
 * Where a title was left, on its poster: a thin bar showing how much of the film (or of the
 * episode last played) is watched, and for a series the episode ("S2 · B5"). Read from the
 * player's record ([MediaPlaybackStore]): the same one the "Devam et" button uses.
 */
internal object WatchMarks {

    class State(
        /** How much of the film or episode is watched, 0..1; null when it was finished or never timed. */
        val fraction: Float?,
        /** "S2 · B5" for a series, the episode last played (or the next one after a finished one). */
        val episode: String?,
        /** The last thing played was watched to the end. */
        val finished: Boolean,
        /** When it was last played (epoch ms). */
        val at: Long
    ) {
        /** All of it is watched: a film to its end, a series up to its last episode out (not one episode of it). */
        val over: Boolean get() = finished && episode == null
    }

    private const val LONG_CREDITS = 0.85f
    private const val LONG_CREDITS_MS = 10 * 60_000L

    /** Nine digits at most: an add-on's id may end in a number no episode has ("…:20240115123456"), and it is read at every start. */
    private val EPISODE = Regex(":(\\d{1,9}):(\\d{1,9})$")
    private val GENERIC1 = Regex("""(?i)^(episode|bölüm)\s*\d+$""")
    private val GENERIC2 = Regex("""(?i)^\d+\.\s*bölüm$""")

    /** Where [p] was left, or null if it was never played in LeXia. */
    fun of(store: MediaPlaybackStore, p: Pick): State? {
        val last = store.last(p.key)
        if (last.isBlank()) return null
        val kept = store.progress(last)
        // "Neredeyse bitirdin": closed in the credits ([MediaPlaybackStore.atEnd]) counts as watched; a film also
        // in a long roll of credits (16 Aralık, TV: a film watched to the end stayed in "Yarım
        // kalanlar"): 85 % and on with ten minutes or less to go, unless it is known where they start.
        val credits = store.atEnd(last) || kept != null && !p.isSeries && kept >= LONG_CREDITS && store.creditsMs(last) == 0L &&
            store.durationMs(last).let { it > 0L && it - store.resumePositionMs(last) <= LONG_CREDITS_MS }
        val finished = store.isFinished(last) || credits
        val fraction = kept?.takeIf { it > 0.01f && !credits }
        if (fraction == null && !finished) {
            // An episode only looked at after one watched to its end (the next one starts by itself): the
            // series is between the two, not gone from "Yarım kalanlar" (23 Aralık).
            val before = if (p.isSeries) previous(store, p.key, last) else null
            return if (before != null && store.isFinished(before)) State(null, label(last), true, store.updatedAt(last)) else null
        }
        val m = EPISODE.find(last)
        val episode = if (p.isSeries && m != null) {
            if (finished && fraction == null) next(store, p, last)?.takeIf { !comingLater(store, p, it) }?.let { label(it) }
            else "S${m.groupValues[1]} · B${m.groupValues[2]}"
        } else null
        return State(fraction, episode, finished && fraction == null, store.updatedAt(last))
    }

    /**
     * [episodeKey] ("…:2:6") is the series' announced next episode, not out yet: every episode out
     * is watched (16 Aralık, TV: a weekly series watched up to date stayed in "Yarım kalanlar").
     */
    private fun comingLater(store: MediaPlaybackStore, p: Pick, episodeKey: String): Boolean {
        val m = EPISODE.find(episodeKey) ?: return false
        val season = m.groupValues[1].toInt()
        val number = m.groupValues[2].toInt()
        val n = Episodes.of(p) ?: return false
        // Its day is today or later, but it is on the sources already.
        if (SeriesMemory(store).newest(p)?.let { it >= Ep(season, number) } == true) return false
        return n.season > season || (n.season == season && n.episode >= number)
    }

    /** An episode's name that is no name yet ("TBA", "Bölüm 3"). */
    fun placeholderName(title: String): Boolean {
        val t = title.trim()
        return t.isEmpty() || t.equals("TBA", true) || t.equals("TBD", true) ||
            GENERIC1.matches(t) || GENERIC2.matches(t)
    }

    /**
     * The episode is out: its date is today or before; with no date, it has a name or a still (an
     * announced "TBA" with neither is not). The source page and [keepSeasons] use the same rule.
     */
    fun aired(e: MediaEpisode): Boolean {
        val day = e.released.take(10)
        if (day.length < 10) return !placeholderName(e.title) || e.thumbnail.isNotBlank()
        return day <= java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.ROOT).format(java.util.Date())
    }

    /**
     * Keeps how many episodes each season of [watchKey] has out, from its episode list just loaded:
     * a new season counts once its first episode is out, never while it is only announced.
     */
    fun keepSeasons(store: MediaPlaybackStore, watchKey: String, episodes: List<MediaEpisode>) {
        val out = episodes.filter { it.season > 0 && it.episode > 0 && aired(it) }
        store.saveSeasons(watchKey, out.groupBy { it.season }.mapValues { (_, list) -> list.maxOf { it.episode } })
    }

    /** "S2 · B1" for an episode key "…:2:1". */
    private fun label(key: String): String? =
        EPISODE.find(key)?.let { "S${it.groupValues[1]} · B${it.groupValues[2]}" }

    /**
     * The episode to go on with after [last] (a finished "…:season:episode" of the series
     * [watchKey]): the next one of its season, or the next season's first once the season is over
     * (as its episode list last showed it), not a "1. Sezon 11. Bölüm" that does not exist. Null
     * when every episode out is watched; the next number when the list was never seen.
     */
    fun next(store: MediaPlaybackStore, watchKey: String, last: String): String? {
        val m = EPISODE.find(last) ?: return null
        val season = m.groupValues[1].toInt()
        val number = m.groupValues[2].toInt()
        val base = last.substring(0, m.range.first)
        val sizes = store.seasons(watchKey)
        val size = sizes[season] ?: return "$base:$season:${number + 1}"
        if (number < size) return "$base:$season:${number + 1}"
        val following = sizes.keys.filter { it > season }.minOrNull() ?: return null
        return "$base:$following:1"
    }

    /**
     * [next] of the series [p], also when it came out after its episode list was last seen: the day's list knows
     * (23 Aralık: a series watched up to date stayed "izlendi" and out of "Yarım kalanlar" until its page was opened).
     */
    fun next(store: MediaPlaybackStore, p: Pick, last: String): String? {
        next(store, p.key, last)?.let { return it }
        val e = Ep.of(last) ?: return null
        val out = SeriesMemory(store).newest(p)?.takeIf { it > e } ?: return null
        val more = out.season == e.season || (SeasonWatch.facts(p.id)?.sizes?.get(e.season) ?: 0) > e.number
        return EPISODE.replace(last, if (more) ":${e.season}:${e.number + 1}" else ":${e.season + 1}:1")
    }

    /** The episode before [key] ("…:2:1" → the first season's last one), or null when there is none known. */
    private fun previous(store: MediaPlaybackStore, watchKey: String, key: String): String? {
        val m = EPISODE.find(key) ?: return null
        val season = m.groupValues[1].toInt()
        val number = m.groupValues[2].toInt()
        val base = key.substring(0, m.range.first)
        if (number > 1) return "$base:$season:${number - 1}"
        return store.seasons(watchKey)[season - 1]?.let { "$base:${season - 1}:$it" }
    }

    /** [p] is all watched: marked "İzledim" ([watched]: Prefs.watched), a film to its end, a series to its last episode out. */
    fun seen(store: MediaPlaybackStore, watched: Set<String>, p: Pick): Boolean = p.key in watched || of(store, p)?.over == true

    /**
     * A poster's corners, the same on every page: "İzledin" for what is all watched, else where it was left; and
     * what was found for it ([TrMarks]; its quality only where the top right is [topFree]). Done again, the old
     * ones go ([dressAgain]). True when it is all watched: "Yükselişte" has no place beside it. Without [found],
     * only what was watched; on a [narrow] poster the episode without "Sırada" (the two were cut).
     */
    fun dress(
        ui: Ui, card: FrameLayout, p: Pick, store: MediaPlaybackStore, watched: Set<String>, topFree: Boolean = true, found: Boolean = true,
        narrow: Boolean = false, inset: Int = 0
    ): Boolean {
        val mark = of(store, p)
        val seen = p.key in watched || mark?.over == true
        for (i in card.childCount - 1 downTo 0) {
            val kind = card.getChildAt(i).getTag(R.id.lexia_mark)
            if (kind == MARK || seen && kind == RISING) card.removeViewAt(i)
        }
        val from = card.childCount
        if (seen) addSeen(ui, card) else add(ui, card, mark, short = narrow, inset = inset)
        if (found && (seen || mark?.episode == null)) TrMarks.addBadge(ui, card, p, aboveLine = !seen && mark?.fraction != null, topFree = topFree && !seen)
        for (i in from until card.childCount) card.getChildAt(i).setTag(R.id.lexia_mark, MARK)
        card.setTag(R.id.lexia_mark, Dressed(p, topFree, found, narrow, inset))
        return seen
    }

    /** Back from the player or a film's page: the posters under [root] dressed anew, in their places. */
    fun dressAgain(ui: Ui, root: View, store: MediaPlaybackStore, watched: Set<String>) {
        val how = root.getTag(R.id.lexia_mark) as? Dressed
        if (root is FrameLayout && how != null) {
            dress(ui, root, how.pick, store, watched, how.topFree, how.found, how.narrow, how.inset)
            return
        }
        if (root is ViewGroup) for (i in 0 until root.childCount) dressAgain(ui, root.getChildAt(i), store, watched)
    }

    /** On a poster: how [dress] drew it, to draw it again. */
    private class Dressed(val pick: Pick, val topFree: Boolean, val found: Boolean, val narrow: Boolean, val inset: Int)

    private const val MARK = "mark"
    /** [Ui.risingBadge]. */
    const val RISING = "rising"

    /** "✓ İzledin" at the top right. */
    private fun addSeen(ui: Ui, card: FrameLayout) {
        val pill = LinearLayout(card.context)
        pill.gravity = Gravity.CENTER_VERTICAL
        pill.background = ui.round(Color.argb(215, 10, 12, 18), D.BADGE)
        pill.setPadding(ui.u(7), ui.u(3), ui.u(9), ui.u(3))
        val tick = ImageView(card.context)
        tick.setImageResource(R.drawable.ic_check)
        tick.setColorFilter(C.TEXT)
        pill.addView(tick, ui.ll(ui.u(14), ui.u(14)))
        pill.addView(ui.text("İzledin", 13, C.TEXT, 700), ui.ll(ui.wrap, ui.wrap, left = 4))
        val lp = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.END)
        lp.setMargins(0, ui.u(10), ui.u(10), 0)
        card.addView(pill, lp)
    }

    /**
     * The bar (and the episode) at the bottom of [card], a poster [widthDp] wide. [aboveStrip]
     * lifts them over a strip already there ("Yeni bölüm çıktı"). Nothing for a finished film.
     */
    /** Returns the watched part's bar (to take the film's colour later), or null without one. */
    fun add(ui: Ui, card: FrameLayout, state: State?, aboveStrip: Boolean = false, short: Boolean = false, inset: Int = 0): View? {
        state ?: return null
        val lift = if (aboveStrip) ui.u(30) else 0
        if (state.episode != null) {
            val label = ui.text(if (state.fraction == null && !short) "Sırada  ${state.episode}" else state.episode, 13, C.TEXT, 700)
            label.maxLines = 1
            label.ellipsize = TextUtils.TruncateAt.END
            label.background = ui.round(Color.argb(215, 10, 12, 18), D.BADGE)
            label.setPadding(ui.u(8), ui.u(3), ui.u(8), ui.u(3))
            val lp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.START)
            lp.setMargins(ui.u(10 + inset), 0, ui.u(10), lift + ui.u(if (state.fraction != null) 18 else 10))
            card.addView(label, lp)
        }
        val fraction = state.fraction ?: return null
        // A dark track the width of the poster, the watched part filled in LeXia's lime.
        val track = FrameLayout(card.context)
        track.background = ui.round(Color.argb(150, 0, 0, 0), 3)
        val fill = View(card.context)
        fill.background = ui.round(C.LIME, 3)
        track.addView(fill, FrameLayout.LayoutParams(0, FrameLayout.LayoutParams.MATCH_PARENT))
        track.addOnLayoutChangeListener { v, l, _, r, _, _, _, _, _ ->
            val w = ((r - l) * fraction).toInt().coerceAtLeast(ui.u(6))
            if (fill.layoutParams.width != w) {
                fill.layoutParams = FrameLayout.LayoutParams(w, FrameLayout.LayoutParams.MATCH_PARENT)
            }
        }
        val lp = ui.fl(ui.match, ui.u(5), Gravity.BOTTOM)
        lp.setMargins(ui.u(10 + inset), 0, ui.u(10), lift + ui.u(8))
        card.addView(track, lp)
        return fill
    }
}
