package com.nuvio.tv

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.domain.repository.MetaRepository
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Episodes' air dates LeXia knows from TMDB, laid over the details add-ons' own (16 Aralık, TV: a
 * new weekly series' add-on gave its episodes no date, so the player took the next one, not out
 * yet, as out and went looking for it when an episode ended). Nuvio's code is not changed: its
 * details source is wrapped.
 */
object LeXiaMetaDates {
    /** Series id ("tt…", "tmdb:…") → "season:episode" → "yyyy-MM-dd". */
    private val dates = ConcurrentHashMap<String, Map<String, String>>()

    /** Set by the app once it has a series' dates, under every id the series goes by. */
    fun put(ids: Collection<String>, byEpisode: Map<String, String>) {
        if (byEpisode.isEmpty()) return
        ids.filter { it.isNotBlank() }.forEach { dates[it] = byEpisode }
    }

    fun fix(meta: Meta): Meta {
        val known = dates[meta.id] ?: return meta
        var changed = false
        val videos = meta.videos.map { v ->
            val day = known["${v.season}:${v.episode}"]
            if (day == null || v.released?.take(10) == day) v else { changed = true; v.copy(released = day) }
        }
        return if (changed) meta.copy(videos = videos) else meta
    }

    internal class Repository(private val inner: MetaRepository) : MetaRepository by inner {
        /** LeXia's own look at them: the names as the add-on wrote them, to be put into Turkish ([LeXiaEpisodeWords]). */
        internal val raw: MetaRepository = object : MetaRepository by inner {
            override fun getMetaFromAllAddons(type: String, id: String, sourceAddonBaseUrl: String?) =
                inner.getMetaFromAllAddons(type, id, sourceAddonBaseUrl).map { if (it is NetworkResult.Success) NetworkResult.Success(fix(it.data)) else it }
        }

        private fun shown(meta: Meta) = LeXiaEpisodeWords.fix(fix(meta))
        private fun Flow<NetworkResult<Meta>>.fixed() = map { if (it is NetworkResult.Success) NetworkResult.Success(shown(it.data)) else it }
        override fun getMeta(addonBaseUrl: String, type: String, id: String) = inner.getMeta(addonBaseUrl, type, id).fixed()
        override fun getMetaFromAllAddons(type: String, id: String, sourceAddonBaseUrl: String?) =
            inner.getMetaFromAllAddons(type, id, sourceAddonBaseUrl).fixed()
        override fun getMetaFromPrimaryAddon(type: String, id: String) = inner.getMetaFromPrimaryAddon(type, id).fixed()
        override fun getCachedMeta(type: String, id: String): Meta? = inner.getCachedMeta(type, id)?.let { shown(it) }
    }
}
