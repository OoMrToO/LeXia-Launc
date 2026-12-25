package com.nuvio.tv

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

/**
 * The player's search as LeXia would try what it finds (25 Aralık). The player goes on to the next episode by itself
 * and takes the first source of the first add-on: an episode watched dubbed went on with subtitles. For any episode
 * but the one [playing] the sources come as one list in the order of LeXia's source page ([LeXiaSources]: Türkçe
 * dublaj first, the site it plays from, the picture, each site's record), so the first is the best.
 */
class LeXiaStreamOrder(private val search: StreamRepository, private val playing: () -> Pair<Int, Int>?) : StreamRepository by search {
    override fun getStreamsFromAllAddons(
        type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
        priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
    ) = search.getStreamsFromAllAddons(type, videoId, season, episode, forceRefresh, priorityBingeGroup, preferredPluginOnly, continuePluginOnly).let { found ->
        val now = playing()
        if (season == null || episode == null || now == null || now == season to episode) found
        else found.map { if (it is NetworkResult.Success) NetworkResult.Success(best(it.data)) else it }.flowOn(Dispatchers.Default)
    }

    private fun best(groups: List<AddonStreams>): List<AddonStreams> {
        val all = groups.flatMap { it.streams }
        val order = LeXiaSources.order(all)?.map { all[it.at] } ?: return groups
        return listOf(AddonStreams(order.first().addonName, null, order))
    }
}

/** [streams] as LeXia's source page would try them; null when it is not there to say, or there is nothing to order. */
internal fun LeXiaSources.order(streams: List<Stream>): List<LeXiaSources.Row>? {
    if (streams.isEmpty()) return null
    val given = streams.map {
        LeXiaSources.Given(
            it.addonName, it.name.orEmpty(), it.getDisplayDescription().orEmpty(), it.getStreamUrl().orEmpty(),
            it.behaviorHints?.filename.orEmpty(), it.behaviorHints?.videoSize ?: 0L, it.quality.orEmpty()
        )
    }
    return runCatching { read?.invoke(given) }.getOrNull()?.takeIf { it.size == streams.size }
        ?.onEach { know(given[it.at].url, it.badges) }
}
