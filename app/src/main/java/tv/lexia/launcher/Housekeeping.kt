package tv.lexia.launcher

import android.content.Context
import android.util.Log
import com.nuvio.tv.LeXiaCinema
import com.nuvio.tv.LeXiaNuvio
import kotlinx.coroutines.runBlocking
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Quiet work done while nobody is watching:
 * - the Nuvio repositories are refreshed once a day (sites move; their owners update the code,
 *   and an old copy finds nothing);
 * - while the screensaver is on, sources are looked up for the films in Listem, so "Oynat" opens
 *   one at once and the poster's "izlenebilir" mark is true.
 */
internal object Housekeeping {
    private const val REFRESH_MS = 20 * 60 * 60 * 1000L
    private const val PREFETCH_FILMS = 6
    private const val PREFETCH_EPISODES = 4

    private val refreshing = AtomicBoolean(false)
    private val prefetching = AtomicBoolean(false)
    @Volatile private var stop = false

    @Volatile private var tidiedAt = 0L

    /**
     * Quiet upkeep, at most every six hours: when the cache (pictures, kept source lists, a left-over
     * update file) grows past 400 MB, the oldest files go until it is under 250 MB. An update being
     * downloaded is never touched. Off the main thread.
     */
    fun tidy(ctx: Context) {
        val now = System.currentTimeMillis()
        if (now - tidiedAt < 6 * 60 * 60 * 1000L) return
        tidiedAt = now
        val app = ctx.applicationContext
        val dir = app.cacheDir
        Thread {
            Perf.belowScreen()
            forgetLiveTv(app)
            try {
                val files = dir.walkBottomUp().filter { it.isFile && it.name != "update.apk" }.toList()
                var size = files.sumOf { it.length() }
                if (size < 400L * 1024 * 1024) return@Thread
                for (f in files.sortedBy { it.lastModified() }) {
                    if (size < 250L * 1024 * 1024) break
                    val n = f.length()
                    if (f.delete()) size -= n
                }
            } catch (e: Throwable) {
            }
        }.start()
    }

    /** What Canlı TV (removed, 9 Aralık) left on the TV: its lists and its settings. */
    private fun forgetLiveTv(app: Context) {
        try {
            for (n in listOf("live_tv.json", "live_tv.json.tmp", "live_portal.json", "live_guide2.json", "live_radio.json", "lexia_live_crashed.txt")) {
                java.io.File(app.filesDir, n).takeIf { it.exists() }?.delete()
            }
            app.filesDir.listFiles { f -> f.name.startsWith("lexia_live_run_") }?.forEach { it.delete() }
            val p = app.getSharedPreferences("launcher", Context.MODE_PRIVATE)
            val gone = p.all.keys.filter { it.startsWith("live") }
            if (gone.isNotEmpty()) p.edit().apply { gone.forEach { remove(it) } }.apply()
        } catch (_: Throwable) {
        }
    }

    /** Refreshes every Nuvio repository when the last refresh is older than a day. Off the main thread. */
    fun refreshRepos(ctx: Context) {
        val app = ctx.applicationContext
        tidy(app)
        val prefs = Prefs(app)
        if (LeXiaCinema.playing || System.currentTimeMillis() - prefs.reposRefreshedAt < REFRESH_MS) return
        if (!refreshing.compareAndSet(false, true)) return
        Thread {
            Perf.belowScreen()
            try {
                val repo = NuvioJsRepository(app)
                val all = repo.installedRepositories()
                var ok = all.isEmpty()
                for (r in all) {
                    if (LeXiaCinema.playing) break
                    try {
                        repo.refreshRepository(r.id)
                        ok = true
                    } catch (e: Throwable) {
                        Log.w("LeXiaHousekeeping", "Repository not refreshed: ${e.message}")
                    }
                }
                if (ok) prefs.reposRefreshedAt = System.currentTimeMillis()
            } catch (e: Throwable) {
                Log.w("LeXiaHousekeeping", "Repositories not refreshed: ${e.message}")
            } finally {
                refreshing.set(false)
            }
        }.start()
    }

    private val warming = AtomicBoolean(false)

    /**
     * Gece önceden hazırlık: once a day, while the TV is idle (the screensaver), the posters of the
     * day's lists (home rows and Keşfet's first rows) go to the disk folder, so in the morning
     * everything shows at once. About 5–10 MB; Ayarlar › Görünüm can turn it off.
     */
    fun warmPictures(ctx: Context) {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val today = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(java.util.Date())
        if (!prefs.warmPictures || prefs.picturesWarmed == today || LeXiaCinema.playing || !warming.compareAndSet(false, true)) return
        Thread {
            Perf.belowScreen()
            try {
                val o = PickFile.json(app) ?: throw IllegalStateException()
                val posters = LinkedHashSet<String>()
                for (n in listOf("picks", "top10", "top10tv", "cinema", "platforms", "local", "soon")) {
                    val a = o.optJSONArray(n) ?: continue
                    for (i in 0 until minOf(a.length(), 20)) {
                        a.optJSONObject(i)?.optString("poster")?.takeIf { it.startsWith("/") }?.let { posters.add(it) }
                    }
                }
                var done = true
                for (p in posters) {
                    if (stop || LeXiaCinema.playing) { done = false; break }
                    // The home screen's size and Keşfet's.
                    Net.keep("https://image.tmdb.org/t/p/w500$p")
                    Net.keep("https://image.tmdb.org/t/p/w342$p")
                }
                if (done) prefs.picturesWarmed = today
            } catch (e: Throwable) {
                Log.w("LeXiaHousekeeping", "Pictures not readied: ${e.message}")
            } finally {
                warming.set(false)
            }
        }.start()
    }

    private val marking = AtomicBoolean(false)

    /** The screensaver is on: the marks of the kept titles are looked over, a few at a time and each once ([Logos.putRight]). */
    fun putLogosRight(ctx: Context) {
        val app = ctx.applicationContext
        if (LeXiaCinema.playing || !marking.compareAndSet(false, true)) return
        Thread {
            Perf.belowScreen()
            try {
                val prefs = Prefs(app)
                val kept = prefs.watchlist + prefs.myLists.flatMap { it.second } + WatchHistory(app).entries().map { it.pick }
                TmdbDiscover.putLogosRight(prefs, kept) { !stop && !LeXiaCinema.playing }
            } catch (e: Throwable) {
                Log.w("LeXiaHousekeeping", "Marks not looked over: ${e.message}")
            } finally {
                marking.set(false)
            }
        }.start()
    }

    /** The screensaver came on: Listem's films get their sources looked up, one after another. */
    fun prefetch(ctx: Context) {
        val app = ctx.applicationContext
        stop = false
        if (LeXiaCinema.playing || !prefetching.compareAndSet(false, true)) return
        Thread {
            Perf.belowScreen()
            try {
                val prefs = Prefs(app)
                val addons = MediaAddonRepository(app)
                val nuvio = NuvioJsRepository(app)
                if (addons.installedAddons().isEmpty() && nuvio.installedRepositories().isEmpty()) return@Thread
                val store = MediaPlaybackStore(app)
                val films = filmsToFind(prefs, store).take(PREFETCH_FILMS)
                for (film in films) {
                    if (stop || LeXiaCinema.playing) break
                    val first = !store.everFound(film.key)
                    val found = findSources(app, film)
                    if (found.isNotEmpty() && first) store.markReady(film.key)
                    if (found.isNotEmpty() && !film.turkishMade) store.noteDub(film.key, found.any { it.tags.turkish == "Dublaj" })
                }
                // Followed series: a new episode is on the air before it is on the sources (often
                // hours later); the first time it is found, the bell says "artık izlenebilir".
                for ((series, episode) in freshEpisodes(app, prefs, store).take(PREFETCH_EPISODES)) {
                    if (stop || LeXiaCinema.playing) break
                    if (findEpisodeSources(app, series, episode).isNotEmpty()) store.markReady(episode)
                }
            } catch (e: Throwable) {
                Log.w("LeXiaHousekeeping", "Sources not looked up: ${e.message}")
            } finally {
                prefetching.set(false)
            }
        }.start()
    }

    /** Listem's films out and not watched yet: those whose sources are looked for while the TV rests. */
    internal fun filmsToFind(prefs: Prefs, store: MediaPlaybackStore): List<Pick> =
        prefs.watched.let { seen -> prefs.watchlist.filter { !it.isSeries && Surprise.watchable(it) && it.key !in seen && !store.isDone(it.key) } }

    /**
     * The followed series' (Listem and İzlediklerim) episodes out this week, not started and not
     * found on the sources yet: (series, "tt…:2:5"). Only what the bell would tell of ([SeriesMemory]):
     * no search for a series never opened (but its first episode) or fallen quiet.
     */
    fun freshEpisodes(ctx: Context, prefs: Prefs, store: MediaPlaybackStore): List<Pair<Pick, String>> {
        val series = (prefs.watchlist.filter { it.isSeries } + WatchHistory(ctx).entries().map { it.pick }.filter { it.isSeries })
            .distinctBy { it.key }
        val memory = SeriesMemory(store)
        return series.mapNotNull { p ->
            val r = Episodes.recent(p) ?: return@mapNotNull null
            val place = memory.place(p)
            if (if (place == null) Ep.of(r) != Ep(1, 1) else place.quiet || place.behind == 0) return@mapNotNull null
            val id = p.imdbId.ifBlank { if (p.id > 0) "tmdb:${p.id}" else "" }
            if (id.isEmpty() || r.season <= 0 || r.episode <= 0) return@mapNotNull null
            val episode = "$id:${r.season}:${r.episode}"
            if (store.isFinished(episode) || store.readyAt(episode) > 0L) null else p to episode
        }
    }

    /**
     * [film]'s sources (a film, not a series): the ones kept from the last few hours, else Nuvio's
     * search now (the favourite source first). Found ones are kept for "Oynat", which then starts at
     * once, and the poster is marked "izlenebilir". Empty when nothing is found or no source add-on is
     * set up. Slow: never on the main thread.
     */
    fun findSources(ctx: Context, film: Pick): List<MediaStream> {
        val app = ctx.applicationContext
        val prefs = Prefs(app)
        val addons = MediaAddonRepository(app)
        if (addons.installedAddons().isEmpty() && NuvioJsRepository(app).installedRepositories().isEmpty()) return emptyList()
        val memory = SourceMemory(app)
        val imdb = film.imdbId.ifBlank { addons.imdbId("movie", film.id) }
        val key = imdb.ifBlank { "tmdb:${film.id}" }
        memory.kept(key).takeIf { it.isNotEmpty() }?.let { return it }
        runBlocking { LeXiaNuvio.setStremioAddons(app, addons.installedAddons().filter { it.enabled }.map { it.baseUrl }) }
        if (imdb.isNotBlank()) LeXiaNuvio.tmdbService.preCacheMapping(imdb, film.id, "movie")
        val found = NuvioSearch.streams(app, "movie", key, null, null, prefs.favSource, quiet = true) { }
        if (found.isNotEmpty()) {
            memory.keep(key, found)
            MediaPlaybackStore(app).markAvailable(film.key)
        }
        return found
    }

    /**
     * One episode's sources ([videoId] "tt…:2:5", as the source page asks for it), looked up in the
     * background and kept, so its source page starts at once. Nuvio keeps the search running for the
     * source page to join, should it open before this ends. Slow: never on the main thread.
     */
    fun findEpisodeSources(ctx: Context, film: Pick, videoId: String): List<MediaStream> {
        val app = ctx.applicationContext
        val match = Regex(":(\\d{1,9}):(\\d{1,9})$").find(videoId) ?: return emptyList()
        val addons = MediaAddonRepository(app)
        if (addons.installedAddons().isEmpty() && NuvioJsRepository(app).installedRepositories().isEmpty()) return emptyList()
        val memory = SourceMemory(app)
        memory.kept(videoId).takeIf { it.isNotEmpty() }?.let { return it }
        runBlocking { LeXiaNuvio.setStremioAddons(app, addons.installedAddons().filter { it.enabled }.map { it.baseUrl }) }
        if (film.imdbId.isNotBlank()) LeXiaNuvio.tmdbService.preCacheMapping(film.imdbId, film.id, "tv")
        val s = match.groupValues[1].toInt()
        val e = match.groupValues[2].toInt()
        val found = NuvioSearch.streams(
            app, "series", videoId, s.takeIf { it > 0 && e > 0 }, e.takeIf { s > 0 && it > 0 }, Prefs(app).favSource, quiet = true
        ) { }
        if (found.isNotEmpty()) memory.keep(videoId, found)
        return found
    }

    /**
     * A few seconds after the home screen opens: the source search is set up in the background, so
     * the first source page after the TV starts shows its sources at once. Once per run of LeXia.
     */
    fun warmSources(ctx: Context) {
        if (sourcesWarm.get()) return
        val app = ctx.applicationContext
        Perf.fetch("sourcesWarm") {
            if (!hasSources(app) || !sourcesWarm.compareAndSet(false, true)) return@fetch
            val urls = MediaAddonRepository(app).installedAddons().filter { it.enabled }.map { it.baseUrl }
            runBlocking { LeXiaNuvio.warmSources(app, urls) }
        }
    }

    private val sourcesWarm = AtomicBoolean(false)

    /** Whether any source add-on or Nuvio repository is set up (without one, nothing can be found). */
    fun hasSources(ctx: Context): Boolean {
        val app = ctx.applicationContext
        return MediaAddonRepository(app).installedAddons().isNotEmpty() || NuvioJsRepository(app).installedRepositories().isNotEmpty()
    }

    /** The viewer is back: no new film is started (the one under way finishes on its own). */
    fun stopPrefetch() {
        stop = true
    }
}
