package com.nuvio.tv

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.Flow

/**
 * The source searches, each title's (or episode's) in its own [StreamRepository], so one can be made to wait
 * without the others. Only ten providers are asked at a time, and a search goes on after its page was left:
 * the films looked at before kept those ten busy, and the film just opened stood in the queue behind them
 * (kullanıcı, 27 Aralık: "uzun süre kaynak aranıyorda kalıyor"). [only] lets the one on screen go first.
 * A search that waits keeps what it found, and goes on when its title is asked for again.
 */
internal class LeXiaSearches(private val most: Int = 12, private val make: () -> StreamRepository) : StreamRepository {
    private class Search(val of: StreamRepository) { var waits = false }

    private val searches = LinkedHashMap<String, Search>(16, 0.75f, true)
    private var paused = false
    /** What belongs to no one title. */
    private val common by lazy(make)

    /** [videoId]'s own, asked for now: it no longer waits. */
    private fun asked(videoId: String): StreamRepository = synchronized(searches) {
        val search = searches.getOrPut(videoId) { Search(make()) }
        search.waits = false
        search.of.setLocalPluginSearchPaused(paused)
        while (searches.size > most) {
            val oldest = searches.entries.iterator()
            // Forgotten, not left running with nobody to stop it.
            oldest.next().value.of.setLocalPluginSearchPaused(true)
            oldest.remove()
        }
        search.of
    }

    /** [videoId] is waited for on screen: every other search waits until its title is asked for again. */
    fun only(videoId: String) = synchronized(searches) {
        searches.forEach { (id, search) ->
            search.waits = id != videoId
            search.of.setLocalPluginSearchPaused(paused || search.waits)
        }
    }

    override fun setLocalPluginSearchPaused(paused: Boolean) = synchronized(searches) {
        this.paused = paused
        searches.values.forEach { it.of.setLocalPluginSearchPaused(paused || it.waits) }
    }

    override fun getStreamsFromAllAddons(
        type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
        priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
    ): Flow<NetworkResult<List<AddonStreams>>> =
        asked(videoId).getStreamsFromAllAddons(type, videoId, season, episode, forceRefresh, priorityBingeGroup, preferredPluginOnly, continuePluginOnly)

    override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? =
        (synchronized(searches) { searches[videoId]?.of } ?: common).getCachedStreamsFromAllAddons(type, videoId, season, episode)

    override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String) = common.getStreamsFromAddon(addon, type, videoId)
}
