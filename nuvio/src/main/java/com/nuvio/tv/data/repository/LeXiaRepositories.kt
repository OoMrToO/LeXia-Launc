// LeXia stand-in for a part of NuvioTV that the copied files refer to but LeXia does not
// have (accounts, sync, profiles, CloudStream extensions, Hilt). Not Nuvio code: keep it minimal.
package com.nuvio.tv.data.repository

import com.nuvio.tv.LeXiaResume
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.model.Subtitle
import com.nuvio.tv.domain.model.WatchProgress
import com.nuvio.tv.domain.model.WatchedItem
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.domain.repository.SubtitleRepository
import com.nuvio.tv.domain.repository.WatchProgressRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf

/**
 * LeXia's own record of where each film or episode was left ("Devam et"), which Nuvio's player
 * reads and writes through [LeXiaWatchProgressRepository]. Keys are LeXia's: a film's id
 * ("tt…" or "tmdb:…"), an episode's "<id>:<season>:<episode>".
 */
interface LeXiaProgress {
    fun positionMs(key: String): Long
    fun durationMs(key: String): Long
    /** [creditsMs]: where its closing credits start, 0 when not known. Answers true when this is its end. */
    fun save(key: String, positionMs: Long, durationMs: Long, creditsMs: Long = 0L): Boolean
    fun finished(key: String)
    /** "Ses gecikmesi" the viewer set for this film or series on the site [url] is from (ms); null: the site is not known. */
    fun soundDelayMs(url: String): Int? = null
    /** "Sesi yükselt" the viewer set for this film or series (dB). */
    fun louderDb(): Int = 0
    /** The viewer changed one of the two while [url] played; null: that one stayed. */
    fun keepSound(url: String, delayMs: Int?, louderDb: Int?) {}
    /** The usual subtitle timing of the site [url] is from (ms, 0 when it has none); null: the site is not known. */
    fun subtitleDelayMs(url: String): Int? = null
    /** Another source's picture came: it is what plays from now on (its watching numbers are not in yet). */
    fun plays(now: LeXiaLeft) {}
    /** The player was left, by any way out. */
    fun left(now: LeXiaLeft) {}
}

/**
 * How the player stood when it was left: Geri, the TV going to sleep, or the Home key, with which Android
 * closes the source page too (it hears of nothing else then: [silent]). [url], [name], [addonName] and
 * [headers] are the last source whose picture came; [changed]: not the one the player was opened with (the
 * viewer's own choice in here, LeXia's, another episode).
 */
class LeXiaLeft(
    val url: String,
    val name: String,
    val addonName: String,
    val headers: Map<String, String>,
    val changed: Boolean,
    /** The episode gone on to in here, named as [LeXiaProgress.save] names it; null for what it was opened with. */
    val elsewhere: String?,
    /** How the source it was opened with played ([com.nuvio.tv.LeXiaStalls]). */
    val playedMs: Long,
    val stalls: Int,
    val stallMs: Long,
    val silent: Boolean,
    /** What the source says of itself (its sound, its picture), when the player has it. */
    val description: String = ""
)

/** Nuvio's watch history, kept in LeXia's record ([progress]); with none, it stays empty. */
class LeXiaWatchProgressRepository(private val progress: LeXiaProgress? = null) : WatchProgressRepository {
    /** Where the credits of what plays start, for its length; set with the player ([com.nuvio.tv.LeXiaNuvio]). */
    var credits: (durationMs: Long) -> Long = { 0L }
    /** Told whether what was just kept is the end: the player stops keeping places from there on, and only there. */
    var ended: (WatchProgress, Boolean) -> Unit = { _, _ -> }

    private fun keep(p: WatchProgress): Boolean =
        progress?.save(key(p.contentId, p.season, p.episode), p.position, p.duration, credits(p.duration)) == true

    private fun key(contentId: String, season: Int?, episode: Int?): String =
        if (season != null && episode != null) "$contentId:$season:$episode" else contentId

    private fun saved(contentId: String, season: Int?, episode: Int?): WatchProgress? {
        val store = progress ?: return null
        val key = key(contentId, season, episode)
        val position = store.positionMs(key)
        // Noted even when there is none, so an earlier film's place never stays behind.
        LeXiaResume.offered(position.coerceAtLeast(0L), if (position > 0L) store.durationMs(key) else 0L)
        if (position <= 0L) return null
        return WatchProgress(
            contentId = contentId,
            contentType = if (season != null) "series" else "movie",
            name = "",
            poster = null,
            backdrop = null,
            logo = null,
            videoId = key,
            season = season,
            episode = episode,
            episodeTitle = null,
            position = position,
            duration = store.durationMs(key),
            lastWatched = System.currentTimeMillis(),
            // A place is kept only while it is not over: gone on from past 90 % too, which the player calls the end.
            completionThresholdOverride = 1f
        )
    }

    override val allProgress: Flow<List<WatchProgress>> = flowOf(emptyList())
    override val continueWatching: Flow<List<WatchProgress>> = flowOf(emptyList())
    override val watchedItems: Flow<List<WatchedItem>> = flowOf(emptyList())
    override fun getProgress(contentId: String): Flow<WatchProgress?> = flowOf(saved(contentId, null, null))
    override fun getEpisodeProgress(contentId: String, season: Int, episode: Int): Flow<WatchProgress?> =
        flowOf(saved(contentId, season, episode))
    override fun getAllEpisodeProgress(contentId: String): Flow<Map<Pair<Int, Int>, WatchProgress>> = flowOf(emptyMap())
    override fun getAiredEpisodeOrder(contentId: String): Flow<List<Pair<Int, Int>>> = flowOf(emptyList())
    override fun observeNextUpSeeds(): Flow<List<WatchProgress>> = flowOf(emptyList())
    override fun observeRemoteProgressLoaded(): Flow<Boolean> = flowOf(true)
    override fun observeOptimisticContinueWatchingUpdates(): Flow<WatchProgress> = emptyFlow()
    override suspend fun prepareNextUpSeed(progress: WatchProgress): WatchProgress = progress
    override fun isWatched(contentId: String, videoId: String?, season: Int?, episode: Int?): Flow<Boolean> = flowOf(false)
    override fun observeWatchedMovieIds(): Flow<Set<String>> = flowOf(emptySet())
    override suspend fun getWatchedShowEpisodes(): Map<String, Set<Pair<Int, Int>>> = emptyMap()
    override suspend fun getShowIdSiblings(): Map<String, Set<String>> = emptyMap()
    override suspend fun saveProgress(progress: WatchProgress, syncRemote: Boolean) {
        if (keep(progress)) ended(progress, true)
    }
    override suspend fun saveProgressBatch(progressList: List<WatchProgress>, syncRemote: Boolean) =
        progressList.forEach { saveProgress(it, syncRemote) }
    override suspend fun removeProgress(contentId: String, season: Int?, episode: Int?) = Unit
    override suspend fun removeFromHistory(contentId: String, videoId: String?, season: Int?, episode: Int?) = Unit
    override suspend fun markAsCompleted(progress: WatchProgress, broadcastTrackingHistory: Boolean) {
        // The player says so at 90 % already: 14 minutes before the end of a 140-minute episode. LeXia decides
        // by the credits, and the place is kept until then (23 Aralık).
        if (progress.duration <= 0L || progress.position >= progress.duration)
            this.progress?.finished(key(progress.contentId, progress.season, progress.episode))
        else if (!keep(progress)) ended(progress, false)
    }
    override suspend fun markAsCompletedBatch(progressList: List<WatchProgress>) =
        progressList.forEach { markAsCompleted(it, true) }
    override suspend fun removeFromHistoryBatch(contentId: String, videoId: String?, episodes: List<Triple<Int, Int, String?>>) = Unit
    override suspend fun clearAll() = Unit
    override fun isDroppedShow(contentId: String): Boolean = false
    override fun hasActiveTrackingProgressProvider(): Boolean = false
    override fun activeProviderOwnsCompletedHistoryProjection(): Boolean = false
    override fun activeProviderContinueWatchingCutoffEpochMs(daysCap: Int, nowEpochMs: Long): Long? = null
    override fun shouldUseAsNextUpSeed(progress: WatchProgress, nowEpochMs: Long): Boolean = false
    override suspend fun normalizeParentContentId(parentContentId: String, videoId: String?): String = parentContentId
}

/** Film and episode details are LeXia's own (its film list), so Nuvio's meta lookups find nothing. */
class LeXiaMetaRepository : MetaRepository {
    private fun none(): Flow<NetworkResult<Meta>> = flowOf(NetworkResult.Error("Not available in LeXia"))
    override fun getMeta(addonBaseUrl: String, type: String, id: String): Flow<NetworkResult<Meta>> = none()
    override fun getMetaFromAllAddons(type: String, id: String, sourceAddonBaseUrl: String?): Flow<NetworkResult<Meta>> = none()
    override fun getMetaFromPrimaryAddon(type: String, id: String): Flow<NetworkResult<Meta>> = none()
    override fun getCachedMeta(type: String, id: String): Meta? = null
    override fun clearCache() = Unit
}

/** Only asked when handing a stream to an outside player, which LeXia never does. */
class LeXiaSubtitleRepository : SubtitleRepository {
    override suspend fun getSubtitles(
        type: String,
        id: String,
        videoId: String?,
        videoHash: String?,
        videoSize: Long?,
        filename: String?,
        onProgress: ((completed: Int, total: Int, addonName: String?) -> Unit)?,
        onSubtitlesEmitted: ((List<Subtitle>) -> Unit)?
    ): List<Subtitle> {
        // LeXia's subtitle add-ons (and OpenSubtitles when none has Turkish), asked by the player
        // itself once the film runs: a film started before the list arrived still gets its
        // subtitles, and the player picks the preferred language by itself.
        val source = com.nuvio.tv.LeXiaNuvio.subtitleSource ?: return emptyList()
        val target = videoId?.takeIf { it.isNotBlank() } ?: id
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            try {
                source(type, target)
            } catch (e: Exception) {
                emptyList()
            }
        }
        onSubtitlesEmitted?.invoke(found)
        return found
    }
}
