package tv.lexia.launcher

import java.util.Calendar

/** An episode by its season and number, in the order they are watched. */
internal data class Ep(val season: Int, val number: Int) : Comparable<Ep> {
    override fun compareTo(other: Ep): Int = compareValuesBy(this, other, { it.season }, { it.number })

    /** "3. sezon 15. bölüm" */
    val label: String get() = "$season. sezon $number. bölüm"

    companion object {
        private val KEY = Regex(":(\\d{1,9}):(\\d{1,9})$")

        /** Of "tt123:3:15"; null for a film's key. */
        fun of(key: String): Ep? = KEY.find(key)?.let { make(it.groupValues[1].toIntOrNull(), it.groupValues[2].toIntOrNull()) }

        fun of(n: Episodes.Next?): Ep? = n?.let { make(it.season, it.episode) }

        private fun make(season: Int?, number: Int?): Ep? =
            if (season != null && number != null && season > 0 && number > 0) Ep(season, number) else null
    }
}

/**
 * Dizi hafızası (kullanıcı, 23 Aralık: "uygulamayı kullananı takip etmeli"): where the owner is in a series,
 * worked out from what LeXia already keeps, and the one thing worth telling about it now. It changes as they
 * watch: the episode's day, the episode out, nothing once it is started, the next one's trailer once it is
 * finished. Nothing is asked of the internet and nothing new is kept; cheap enough for the main thread.
 */
internal class SeriesMemory(private val store: MediaPlaybackStore, private val now: Long = System.currentTimeMillis()) {
    /**
     * Where [p] was left: [at] the furthest episode opened, [done] watched to its end; [newest] the last one out
     * and [behind] how many came out after [at], in [missed] times (a whole season on one day is one); [quiet]:
     * three new episodes in a row were not opened, or the series is being watched from [far] behind; [regular]:
     * two episodes in a row were watched. [next] is the one to watch, [waiting] it and those after it.
     */
    class Place(
        val at: Ep, val done: Boolean, val newest: Ep?, val behind: Int, val quiet: Boolean, val regular: Boolean,
        val next: Ep, val waiting: List<Ep> = emptyList(), val missed: Int = 0, val far: Boolean = false
    )

    /**
     * What to tell about [pick] ([kind] is the bell's: "ep", "season", "new", "ready", "eptrailer", "trailer").
     * [days]: days left for something coming. [badge] and [unit] go on the card ("3" "GÜN", "YENİ").
     * [episode] opens the sources, [trailer] or [video] a trailer; none of them: the series' page.
     * [waiting]: the episodes it is about, out and not watched here ("Bunu başka yerde izledim").
     */
    class News(
        val kind: String, val id: String, val pick: Pick, val title: String, val tag: String, val sub: String,
        val badge: String, val unit: String = "", val days: Int? = null, val episode: String = "",
        val trailer: EpisodeTrailers.Found? = null, val video: String = "", val waiting: List<Ep> = emptyList(),
        /** Only good to know (next week's episode): in the bell, without calling the owner to it. */
        val quiet: Boolean = false
    ) {
        /** Where the owner is in it ("2. bölümü bitirdin"). */
        var left = ""
    }

    /** New episodes of a series watched up to date: [next] to watch, [count] of them. */
    class Fresh(val next: Ep, val count: Int) {
        /** "YENİ BÖLÜM", "2 YENİ BÖLÜM", "YENİ SEZON". */
        val label: String get() = if (next.number == 1 && next.season > 1) "YENİ SEZON" else if (count > 1) "$count YENİ BÖLÜM" else "YENİ BÖLÜM"
    }

    /** [p]'s episode ids as LeXia keeps them: "tt…" and "tmdb:…". */
    private fun ids(p: Pick): List<String> = listOfNotNull(
        EPISODE_ID.find(store.last(p.key))?.groupValues?.get(1),
        p.imdbId.takeIf { it.isNotBlank() },
        "tmdb:${p.id}".takeIf { p.id > 0 }
    ).distinct()

    private fun done(ids: List<String>, e: Ep) = ids.any {
        val key = "$it:${e.season}:${e.number}"
        store.isFinished(key) || store.atEnd(key)
    }

    /** Watched for a minute at least, as "İzlediklerim" counts it: one looked at for a moment is not started. */
    private fun opened(ids: List<String>, e: Ep) = ids.any {
        val key = "$it:${e.season}:${e.number}"
        store.isFinished(key) || store.resumePositionMs(key) >= MediaPlaybackStore.WATCHED_MS
    }

    /** The episode [n] of [p] was started (or finished) in LeXia. */
    fun opened(p: Pick, n: Episodes.Next): Boolean = Ep.of(n)?.let { opened(ids(p), it) } == true

    /** When [e] was first found on the sources (0: not yet). */
    private fun readyAt(ids: List<String>, e: Ep) = ids.maxOfOrNull { store.readyAt("$it:${e.season}:${e.number}") } ?: 0L

    /** The last episode out, and the one coming after it. One already on the sources or opened is out. */
    private fun dates(p: Pick, ids: List<String>): Pair<Episodes.Next?, Episodes.Next?> {
        val coming = Episodes.of(p)
        val e = Ep.of(coming)
        if (e != null && (opened(ids, e) || readyAt(ids, e) > 0L)) return coming to null
        return Episodes.recent(p, OUT_DAYS) to coming
    }

    /** The last episode of [p] out in the last two months, and the one coming (null once it is opened or on the sources). */
    fun airing(p: Pick): Pair<Episodes.Next?, Episodes.Next?> = if (!p.isSeries) null to null else dates(p, ids(p))

    /** Where [p] was left, or null when no episode of it was opened in LeXia. */
    fun place(p: Pick): Place? = if (!p.isSeries) null else ids(p).let { place(p, it, Ep.of(dates(p, it).first)) }

    /** The last episode of [p] out in the last two months, by the lists or because it was found on the sources. */
    fun newest(p: Pick): Ep? = if (!p.isSeries) null else Ep.of(dates(p, ids(p)).first)

    /**
     * [p] was watched to the end of what was out, and something new came this week: it goes first in "Yarım
     * kalanlar" (kullanıcı, 23 Aralık). Null for one left half way in an episode, fallen quiet, or gone back in.
     */
    fun fresh(p: Pick): Fresh? {
        if (!p.isSeries) return null
        val ids = ids(p)
        val out = dates(p, ids).first ?: return null
        if ((Episodes.daysUntil(out.date) ?: -99) !in -NEWS_DAYS..0) return null
        val place = place(p, ids, Ep.of(out)) ?: return null
        if (!place.done || place.behind == 0 || place.quiet) return null
        val last = Ep.of(store.last(p.key))
        return if (last == place.at || last == place.next) Fresh(place.next, place.behind) else null
    }

    /** It is not the owner who stopped: all was watched, and what waits came out in the last two weeks. */
    fun wasUpToDate(p: Pick): Boolean = place(p)?.let { it.done && it.behind > 0 && it.missed <= 1 } == true && Episodes.recent(p, 14) != null

    /**
     * What LeXia makes of [p], for Kütüphanem › Diziler: "Güncelsin  ·  yeni bölüm Cuma", "2 bölüm geridesin",
     * "3 bölümdür açmadın, haber vermiyorum". Null for a series with nothing new these days: its card says it all.
     */
    fun status(p: Pick, batching: Boolean = false): String? {
        if (!p.isSeries) return null
        if (store.isLeft(p.key)) return "Bıraktın"
        val again = if (again(p)) "Yeniden izliyorsun" else null
        val ids = ids(p)
        val (out, coming) = dates(p, ids)
        if (out == null && coming == null) return again
        val place = place(p, ids, Ep.of(out)) ?: return again
        val soon = coming?.let { n -> Episodes.day(n).takeIf { it.isNotEmpty() }?.let { "  ·  ${Episodes.what(n).lowercase(TR)} $it" } }.orEmpty()
        return when {
            again != null -> again + if (place.behind > 0 && !place.quiet) "  ·  ${place.behind} yeni bölüm var" else ""
            batching && place.behind > 0 -> "Biriktiriyorsun  ·  ${place.behind} bölüm oldu"
            place.quiet && place.far -> "${place.behind} bölüm geridesin, haber vermiyorum"
            place.quiet -> "${place.missed} bölümdür açmadın, haber vermiyorum"
            place.behind > 0 -> "${place.behind} bölüm geridesin"
            // Nothing came out lately: up to date only when no episode is known after it.
            out == null && WatchMarks.next(store, p.key, "${ids.first()}:${place.at.season}:${place.at.number}") != null &&
                Ep.of(coming) != Ep(place.at.season, place.at.number + 1) -> null
            place.done -> "Güncelsin$soon"
            else -> "Son çıkan bölümdesin$soon"
        }
    }

    /** [episodes] of [p] as they are kept, in order. */
    fun keys(p: Pick, episodes: List<Ep>): List<String> {
        val id = ids(p).firstOrNull() ?: return emptyList()
        return episodes.sorted().map { "$id:${it.season}:${it.number}" }
    }

    /**
     * The owner is on a second round of [p]: the episode to go on with was watched before, and it is not simply the
     * last one watched opened again. The marks of the first round stay, and say so (kullanıcı, 23 Aralık).
     */
    fun again(p: Pick): Boolean {
        if (!p.isSeries) return false
        val last = store.last(p.key).ifBlank { return false }
        val here = if (store.resumePositionMs(last) > 0L) last else WatchMarks.next(store, p, last) ?: return false
        if (!store.isFinished(here)) return false
        return here != last || WatchMarks.next(store, p, here)?.let { store.isFinished(it) } != false
    }

    /** [episodes] of [p] were watched somewhere else (on its channel, in another app): watched here too. Their ids. */
    fun watchedElsewhere(p: Pick, episodes: List<Ep>): List<String> {
        val keys = keys(p, episodes)
        keys.forEach { store.finish(it) }
        keys.lastOrNull()?.let { store.saveLast(p.key, it) }
        return keys
    }

    private fun place(p: Pick, ids: List<String>, newest: Ep?): Place? {
        val facts = SeasonWatch.facts(p.id)
        val sizes = store.seasons(p.key) + facts?.sizes.orEmpty()
        fun before(x: Ep): Ep? = if (x.number > 1) Ep(x.season, x.number - 1) else sizes[x.season - 1]?.let { Ep(x.season - 1, it) }
        /** The last one opened of [from] and the [LOOK_BACK] before it. */
        fun furthest(from: Ep?): Ep? = generateSequence(from) { before(it) }.take(LOOK_BACK + 1).firstOrNull { opened(ids, it) }
        // An old episode opened again, or episodes marked by hand: the furthest one counts.
        val e = listOfNotNull(furthest(Ep.of(store.last(p.key))), furthest(newest)).maxOrNull() ?: return null
        val finished = done(ids, e)
        val previous = before(e)
        val regular = previous != null && done(ids, previous) && (finished || before(previous)?.let { done(ids, it) } == true)
        // "Diziyi bıraktım": nothing is told of it, whatever comes out.
        val left = store.isLeft(p.key)
        if (newest == null || newest <= e) return Place(e, finished, newest, 0, quiet = left, regular = regular, next = e)
        val rest = if (e.season == newest.season) newest.number - e.number else maxOf(0, (sizes[e.season] ?: 0) - e.number)
        val behind = if (e.season == newest.season) rest
            else rest + (e.season + 1 until newest.season).sumOf { sizes[it] ?: 0 } + newest.number
        val next = when {
            !finished -> e
            e.season == newest.season || rest > 0 -> Ep(e.season, e.number + 1)
            else -> Ep(e.season + 1, 1)
        }
        val waiting = when {
            next.season == newest.season -> (next.number..newest.number).map { Ep(newest.season, it) }
            next.season + 1 == newest.season -> (next.number..(sizes[next.season] ?: next.number)).map { Ep(next.season, it) } +
                (1..newest.number).map { Ep(newest.season, it) }
            else -> listOf(next)
        }
        // How many times something new came out since: a whole season on one day is one time.
        val airings = (facts?.past.orEmpty() + newest).distinct().sorted()
        val fromSeasonEnd = rest == 0 && newest.season == e.season + 1
        val missed = when {
            airings.first() <= e -> airings.count { it > e }
            fromSeasonEnd ->
                if ((facts?.since?.let { Episodes.daysUntil(it) } ?: 0) <= -SEASON_NEWS_DAYS) newest.number else 1
            else -> behind
        }
        return Place(e, finished, newest, behind, quiet = left || missed >= MISSED, regular = regular, next = next,
            waiting = waiting, missed = missed, far = airings.first() > e && !fromSeasonEnd)
    }

    /**
     * [p]'s coming episode has a trailer to show: only of a series opened in LeXia, watched to the end of its last
     * episode, and in Listem or watched two episodes in a row (kullanıcı: "dizileri açmadan vermesi mantıklı değil").
     */
    fun trailer(p: Pick, listed: Boolean): EpisodeTrailers.Found? {
        if (!p.isSeries || !EpisodeTrailers.has(p)) return null
        val ids = ids(p)
        val out = dates(p, ids).first
        val place = place(p, ids, Ep.of(out)) ?: return null
        return if (upToDate(place, listed)) EpisodeTrailers.coming(p, out) else null
    }

    private fun upToDate(place: Place, listed: Boolean) = !place.quiet && place.behind == 0 && place.done && (listed || place.regular)

    /** A new trailer of [p] itself (a season's) is worth telling: the same rule as [trailer]. */
    fun wantsTrailers(p: Pick, listed: Boolean): Boolean = place(p)?.let { upToDate(it, listed) } == true

    /**
     * What can be told about [p] now, the most useful first (the bell takes the first one it may tell).
     * [listed]: it is in Listem; [fresh]: a new trailer TMDB has for it.
     */
    fun news(p: Pick, listed: Boolean, fresh: TrailerWatch.Fresh? = null): List<News> {
        if (!p.isSeries) return emptyList()
        // Most series have nothing on: known from the dates alone.
        if (Episodes.of(p) == null && Episodes.recent(p) == null && fresh == null && !EpisodeTrailers.has(p)) return emptyList()
        val ids = ids(p)
        val (out, coming) = dates(p, ids)
        val newest = Ep.of(out)
        val place = place(p, ids, newest)
        if (place == null && !listed || place?.quiet == true) return emptyList()
        val follows = listed || place?.regular == true
        val news = ArrayList<News>()
        val left = coming?.let { Episodes.daysUntil(it.date) }
        if (coming != null && left == 0 && follows) news.add(countdown(p, coming, 0))
        waiting(p, listed, ids, place, out, newest)?.let { news.add(it) }
        if (place != null && upToDate(place, listed)) {
            EpisodeTrailers.coming(p, out)?.let { t ->
                val day = coming?.let { Episodes.day(it) }.orEmpty()
                news.add(News("eptrailer", "eptrailer:${t.video}", p, "${p.title}  ·  ${t.label} çıktı", "YENİ FRAGMAN",
                    t.episodeLabel + (if (day.isEmpty()) "" else "  ·  $day"), "FRAGMAN", trailer = t))
            }
            fresh?.let { news.add(News("trailer", "trailer:${it.video}", p, "Yeni fragman çıktı: ${p.title}", "YENİ FRAGMAN",
                it.name.ifBlank { "Fragman" }, "FRAGMAN", video = it.video)) }
        }
        if (coming != null && left != null && left > 0) {
            val season = coming.kind == "premiere" && coming.season > 1
            when {
                // Started and not finished: the next one can wait until its eve.
                follows && left <= (if (place != null && place.behind == 0 && !place.done) 1 else 7) -> news.add(countdown(p, coming, left))
                season && !listed && place != null && place.behind == 0 && place.done && left <= 14 ->
                    news.add(News("season", "season:${p.key}:${coming.season}:${stage(left)}", p, ahead(left, "yeni sezon") + p.title, "YENİ SEZON",
                        "${coming.season}. sezon", number(left), unit(left), left))
            }
        }
        val at = BellWords.left(place)
        for (n in news) n.left = at
        return news
    }

    /** The episode out and not opened, or how many of them; the next one to watch opens. */
    private fun waiting(p: Pick, listed: Boolean, ids: List<String>, place: Place?, out: Episodes.Next?, newest: Ep?): News? {
        if (out == null || newest == null || ids.isEmpty() || (Episodes.daysUntil(out.date) ?: -99) !in -NEWS_DAYS..0) return null
        val found = readyAt(ids, newest)
        val ready = found > 0L
        if (ready && now - found > READY_DAYS * DAY_MS) return null
        // Never opened: only its very first episode is news.
        if (place == null) return if (ready && newest == Ep(1, 1)) episode(p, "ready", ids, newest, newest, 1, listOf(newest)) else null
        if (place.behind == 0 || !(listed || place.regular || place.done)) return null
        return episode(p, if (ready) "ready" else "new", ids, newest, place.next, place.behind, place.waiting)
    }

    private fun episode(p: Pick, kind: String, ids: List<String>, newest: Ep, next: Ep, count: Int, waiting: List<Ep>): News {
        val season = next.number == 1 && next.season > 1
        val title = when {
            season -> "Yeni sezon çıktı: "
            count > 1 -> "$count yeni bölüm seni bekliyor: "
            kind == "ready" -> "Artık izlenebilir: "
            else -> "Yeni bölüm çıktı: "
        }
        val sub = when {
            next == newest -> next.label
            season -> next.label + "den başla"
            else -> next.label + "den devam"
        }
        return News(kind, "$kind:${p.key}:${newest.season}:${newest.number}", p, title + p.title, if (season) "YENİ SEZON" else if (kind == "ready") "İZLENEBİLİR" else "YENİ BÖLÜM", sub,
            if (count > 1) "$count" else "YENİ", if (count > 1) "BÖLÜM" else "", episode = "${ids[0]}:${next.season}:${next.number}", waiting = waiting)
    }

    private fun countdown(p: Pick, n: Episodes.Next, left: Int): News {
        val what = Episodes.what(n)
        // A channel's series comes in the evening.
        val tonight = left == 0 && YerliTv.shows.any { it.pick.id == p.id }
        return News("ep", "ep:${p.key}:${n.date}:${stage(left)}", p,
            (if (tonight) "Bu akşam ${what.lowercase(TR)}: " else ahead(left, what.lowercase(TR))) + p.title, what.uppercase(TR),
            Ep.of(n)?.label ?: what, if (tonight) "BU AKŞAM" else number(left), unit(left), left,
            waiting = if (left == 0) listOfNotNull(Ep.of(n)) else emptyList(),
            quiet = left > 0 && n.kind != "premiere" && n.kind != "finale")
    }

    private fun number(d: Int) = when (d) { 0 -> "BUGÜN"; 1 -> "YARIN"; else -> "$d" }
    private fun unit(d: Int) = if (d > 1) "GÜN" else ""

    companion object {
        private const val DAY_MS = 24 * 60 * 60 * 1000L
        private const val OUT_DAYS = 60
        /** An episode out is news for a week. */
        private const val NEWS_DAYS = 7
        private const val LOOK_BACK = 12
        const val LET_GO = "Diziyi bıraktım"

        fun letGoLine(p: Pick) = "“${p.title}” bırakıldı, artık haber vermem. İzlediğin yer silinmedi; bir bölümünü izlersen geri gelir."

        /** This many new episodes in a row not opened: the series falls quiet until it is opened again. */
        private const val MISSED = 3
        private const val SEASON_NEWS_DAYS = 14
        private const val READY_DAYS = 3
        private val EPISODE_ID = Regex("^(.+):\\d+:\\d+$")
        private val TR = java.util.Locale("tr", "TR")

        /** A countdown's id changes as its day comes near; it is told once and again on the day ([NoticeLog.about]). */
        fun stage(d: Int) = if (d <= 3) "$d" else "w"

        fun ahead(d: Int, what: String) = when (d) {
            0 -> "Bugün $what: "
            1 -> "Yarın $what: "
            else -> "$d gün sonra $what: "
        }

        /**
         * How often [key] was played at about this hour on this weekday in the last two months; after midnight
         * still counts as the evening before. Two or more: it is what the owner watches now.
         */
        fun habit(plays: List<Taste.Play>, key: String, at: Calendar = Calendar.getInstance()): Int {
            fun evening(dow: Int, hour: Int) = if (hour < 5) (dow + 5) % 7 + 1 to hour + 24 else dow to hour
            val (day, hour) = evening(at.get(Calendar.DAY_OF_WEEK), at.get(Calendar.HOUR_OF_DAY))
            return plays.count {
                val (d, h) = evening(it.dow, it.hour)
                it.key == key && d == day && kotlin.math.abs(h - hour) <= 2 && at.timeInMillis - it.at in 0..60 * DAY_MS
            }
        }
    }
}
