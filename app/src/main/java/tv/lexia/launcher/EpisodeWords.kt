package tv.lexia.launcher

import com.nuvio.tv.LeXiaEpisodeWords

/**
 * A season's episode names and stories in Turkish, for the film page, the source page and the player (26 Aralık, TV:
 * "The Boy Who Lived" under a Turkish story). TMDB's Turkish page often has the English name as it is, so a name counts
 * as Turkish only when it reads so; the rest is put into Turkish once ([Smart.episodes], kept on the TV).
 */
internal object EpisodeWords {
    private val NUMBERS = Regex(":\\d+:\\d+$")

    /** A Turkish series: its episodes' own words are never foreign. */
    fun isLocal(film: Pick) = "TR" in film.countries || TmdbDiscover.language("tv", film.id) == "tr"

    private fun reads(name: String, local: Boolean) = local || LeXiaEpisodeWords.turkish(name)

    /**
     * [list] with [season]'s Turkish words, stills and days in it; null when nothing came (the network may only have
     * been away). Stories are put into Turkish from episode [from] on, a few at a time; before that wait [soon] gets
     * what is there already. Asks the network: off the main thread.
     */
    fun season(film: Pick, season: Int, list: List<MediaEpisode>, from: Int, tmdb: (Int, Int) -> Map<Int, MediaEpisode>, soon: (List<MediaEpisode>) -> Unit = {}): List<MediaEpisode>? {
        val local = isLocal(film)
        val turkish = try { tmdb(film.id, season) } catch (_: Exception) { emptyMap() }
        fun nameOf(e: MediaEpisode) = turkish[e.episode]?.title?.takeUnless { WatchMarks.placeholderName(it) }
        val ask = if (local) emptyList() else list.filter { it.season == season && it.episode > 0 }.mapNotNull { e ->
            val name = (nameOf(e) ?: e.title.takeUnless { WatchMarks.placeholderName(it) }).orEmpty().takeUnless { reads(it, false) }.orEmpty()
            val story = e.overview.takeIf { turkish[e.episode]?.overview.isNullOrBlank() && !reads(it, false) }.orEmpty()
            if (name.isBlank() && story.isBlank()) null else Triple(e.episode, name, story)
        }
        fun with(put: Map<Int, Pair<String, String>>) = list.map { e ->
            val tr = turkish[e.episode]
            val own = put[e.episode]
            if (e.season != season || (tr == null && own == null)) return@map e
            val name = nameOf(e)
            e.copy(
                // "TBA" on the add-on's list, already named on TMDB: it counts as out by its name ([WatchMarks.aired]).
                title = if (name != null && WatchMarks.placeholderName(e.title)) name else e.title,
                name = name?.takeIf { reads(it, local) } ?: own?.first?.takeIf { it.isNotBlank() }
                    // Nobody put it into Turkish, but TMDB's Turkish page has another name than the add-on: that one.
                    ?: name?.takeIf { !it.trim().equals(e.title.trim(), true) } ?: e.name,
                story = tr?.overview?.takeIf { it.isNotBlank() } ?: own?.second?.takeIf { it.isNotBlank() } ?: e.story,
                thumbnail = e.thumbnail.ifBlank { tr?.thumbnail.orEmpty() },
                released = e.released.ifBlank { tr?.released.orEmpty() },
                runtime = if (e.runtime > 0) e.runtime else tr?.runtime ?: 0
            )
        }
        val before = Smart.known(film.id, season)
        if (turkish.isNotEmpty() && ask.any { (n, name, story) -> (name.isNotEmpty() && before[n]?.first.isNullOrEmpty()) || (story.isNotEmpty() && before[n]?.second.isNullOrEmpty()) }) soon(with(before))
        val put = if (ask.isEmpty()) emptyMap() else try { Smart.episodes(film.id, season, ask, from) } catch (_: Exception) { before }
        return if (turkish.isEmpty() && put.isEmpty()) null else with(put)
    }

    /** Its name as it may stand on the screen; empty when there is none in Turkish (its number stands there). */
    fun name(e: MediaEpisode, local: Boolean): String =
        e.name.ifBlank { e.title.takeIf { !WatchMarks.placeholderName(it) && reads(it, local) }.orEmpty() }

    fun story(e: MediaEpisode, local: Boolean): String = e.story.ifBlank { e.overview.takeIf { reads(it, local) }.orEmpty() }

    /** The player gets them too: its own details are the add-ons'. */
    fun toPlayer(film: Pick, imdb: String, videoId: String, list: List<MediaEpisode>) {
        val ids = setOf(imdb, "tmdb:${film.id}", videoId.replace(NUMBERS, "")).filterTo(HashSet()) { it.isNotBlank() }
        // Only what was put into Turkish: the rest the player judges itself, one name at a time.
        LeXiaEpisodeWords.show = LeXiaEpisodeWords.Show(ids, isLocal(film), list.filter { it.name.isNotEmpty() || it.story.isNotEmpty() }
            .associate { "${it.season}:${it.episode}" to LeXiaEpisodeWords.Words(it.name, it.story) })
    }
}
