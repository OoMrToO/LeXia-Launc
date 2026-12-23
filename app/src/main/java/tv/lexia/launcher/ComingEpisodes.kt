package tv.lexia.launcher

import org.json.JSONObject

/**
 * The episodes for Takvim and Hafta sonu. The owner's series first: in Listem, or opened in LeXia and not let go of
 * ([SeriesMemory]), wherever their days are known from; the day's list only has a few dozen series, and its
 * calendar knew nothing of what is watched (23 Aralık). Then the rest of the day's list [o]. An episode already
 * opened is not coming any more. Read off the main thread; nothing is asked of the internet.
 */
internal class ComingEpisodes(o: JSONObject, prefs: Prefs, history: List<Pick>, store: MediaPlaybackStore) {
    /** [mine]: one of the owner's, [listed] in Listem; [waiting]: how many are out and not opened ([missed]). */
    class One(val pick: Pick, val next: Episodes.Next, val mine: Boolean, val listed: Boolean = false, val waiting: Int = 0)

    private class Own(val pick: Pick, val out: Episodes.Next?, val coming: Episodes.Next?, val place: SeriesMemory.Place?)

    private val listem = prefs.watchlist.filter { it.isSeries }
    private val listed = listem.map { it.key }.toSet()
    private val batching = prefs.batchSeries
    private val known = (listem + history.filter { it.isSeries }).distinctBy { it.key }.filter { !Remote.isHidden(it) }
    /** "Diziyi bıraktım": not here at all, not even among the day's others. */
    private val left = known.filter { store.isLeft(it.key) }
    private val followed = known - left.toSet()
    private val find = Episodes.finder(o, followed)

    private val own: List<Own> = SeriesMemory(store).let { memory ->
        followed.mapNotNull { p ->
            val (out, coming) = memory.airing(p)
            if (out == null && coming == null) return@mapNotNull null
            Own(p, out, coming, memory.place(p)).takeIf { p.key in listed || it.place?.quiet == false }
        }
    }

    /** The day's own record of [p] is fuller (trailer, logo), when it is the same title. */
    private fun full(p: Pick, n: Episodes.Next) = find(Episodes.Show(p.id, p.title, p.identityBackdrop, n)).takeIf { it.key == p.key } ?: p

    private fun same(p: Pick, s: Episodes.Show) = p.id > 0 && p.id == s.id || p.identityBackdrop == s.backdrop

    /** What comes within [days] days ([ownDays] for the owner's series), soonest first, the owner's first on a day. */
    fun coming(days: Int, ownDays: Int = days): List<One> {
        val mine = own.mapNotNull { s ->
            s.coming?.takeIf { (Episodes.daysUntil(it.date) ?: -1) in 0..ownDays }?.let { One(full(s.pick, it), it, true, s.pick.key in listed) }
        }
        val others = Episodes.upcoming(days)
            .filter { s -> s.backdrop.isNotEmpty() && own.none { same(it.pick, s) } && left.none { same(it, s) } }
            .map { One(find(it), it.next, false) }
        return (mine + others).sortedWith(compareBy({ it.next.date }, { if (it.mine) 0 else 1 }))
    }

    /** The owner's series with an episode of the last week waiting; one let to pile up ("Biriktir") from three on. */
    fun missed(): List<One> = own.mapNotNull { s ->
        val out = s.out?.takeIf { (Episodes.daysUntil(it.date) ?: -99) >= -7 } ?: return@mapNotNull null
        val place = s.place
        val waiting = when {
            // In Listem, never opened: only its very first episode.
            place == null -> if (Ep.of(out) == Ep(1, 1)) 1 else 0
            place.quiet || s.pick.key in batching && place.behind < 3 -> 0
            else -> place.behind
        }
        if (waiting == 0) null else One(full(s.pick, out), out, true, s.pick.key in listed, waiting)
    }
}
