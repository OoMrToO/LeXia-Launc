package tv.lexia.launcher

import android.content.Context
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.model.pluginBingeGroup
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * LeXia's source page asks NuvioTV's own search (StreamRepositoryImpl.getStreamsFromAllAddons:
 * the Stremio add-ons and the plugin repositories together, exactly as Nuvio's stream screen
 * does) and shows what comes back in LeXia's own list. Nothing of Nuvio's screens is opened.
 */
internal object NuvioSearch {

    /** What the last search ran into, for telling the viewer why nothing came. */
    class Notes {
        val providers = AtomicInteger()
        val torrents = AtomicInteger()
        val unplayable = AtomicInteger()
        @Volatile var error: String = ""
    }

    @Volatile var notes = Notes()
        private set

    /** Searches go on here after the caller stops waiting, so what each provider found is learnt. */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /**
     * Searches [videoId] ("tt…", "tt…:1:2" or "tmdb:…"); [onUpdate] gets every source found so far
     * each time a provider answers (on a worker thread). Returns them all when every provider worth
     * waiting for is done: one that found nothing in the last [SourceMemory.ANSWER_SEARCHES]
     * searches is not waited for (its search goes on behind, and is learnt from). [quiet]: a search
     * made ahead in the background, which leaves [notes] to the source page.
     *
     * Nuvio keeps a search running by itself (StreamSearchSessionCache, 15 minutes): the same search
     * asked again, here or from the source page, joins the one already running instead of starting over.
     */
    fun streams(
        context: Context,
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        favoriteScraperId: String = "",
        quiet: Boolean = false,
        onUpdate: (List<MediaStream>) -> Unit
    ): List<MediaStream> {
        // Live TV providers saying "tv" (Kool, TvVoo) are not asked for series.
        com.nuvio.tv.LeXiaLiveSources.keepOutOfSearch(context)
        val found = Notes()
        if (!quiet) notes = found
        val memory = SourceMemory(context)
        val waitFor = memory.worthWaiting()?.takeIf { it.isNotEmpty() }
        val enough = CompletableDeferred<List<MediaStream>>()
        val attached = AtomicBoolean(true)
        val flow = LeXiaNuvio.streamRepository(context)
            .getStreamsFromAllAddons(
                type, videoId, season, episode,
                // Nuvio's own "keep to this provider": it runs alone first; the other providers
                // run only when it finds nothing (PluginManager.executeScrapersStreaming).
                priorityBingeGroup = favoriteScraperId.takeIf { it.isNotBlank() }?.let { pluginBingeGroup(scraperId = it) },
                preferredPluginOnly = favoriteScraperId.isNotBlank()
            )
        scope.launch {
            var latest: List<MediaStream> = emptyList()
            try {
                var gave: Set<String> = emptySet()
                flow.collect { result ->
                    when (result) {
                        is NetworkResult.Success -> {
                            found.providers.set(result.data.count { it.streams.isNotEmpty() })
                            var torrents = 0
                            var unplayable = 0
                            val playable = HashSet<String>()
                            latest = result.data.flatMap { group ->
                                group.streams.mapNotNull { stream ->
                                    when {
                                        stream.isTorrent() -> { torrents++; null }
                                        else -> toMediaStream(stream) ?: run { unplayable++; null }
                                    }
                                }.also { if (it.isNotEmpty()) playable.add(group.addonName) }
                            }
                            gave = playable
                            found.torrents.set(torrents)
                            found.unplayable.set(unplayable)
                            if (latest.isNotEmpty() && attached.get()) onUpdate(latest)
                            // Every provider that found something lately has answered: the rest are not waited for.
                            if (waitFor != null) {
                                val answered = result.data.mapTo(HashSet()) { it.addonName.trim().lowercase() }
                                if (waitFor.all { it in answered }) {
                                    attached.set(false)
                                    enough.complete(latest)
                                }
                            }
                        }
                        is NetworkResult.Error -> found.error = result.message
                        NetworkResult.Loading -> Unit
                    }
                }
                memory.answered(videoId, gave)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (found.error.isBlank()) found.error = e.message.orEmpty()
            } finally {
                attached.set(false)
                enough.complete(latest)
            }
        }
        return try {
            runBlocking { enough.await() }
        } finally {
            attached.set(false)
        }
    }

    /** A Nuvio stream as LeXia's list and player take it; null when it is no video address. */
    private fun toMediaStream(stream: Stream): MediaStream? {
        val url = stream.url?.takeIf { it.toHttpUrlOrNull() != null } ?: return null
        val name = stream.getDisplayName()
        val hints = stream.behaviorHints
        return MediaStream(
            addonName = stream.addonName,
            name = name.take(120),
            description = stream.getDisplayDescription()?.takeIf { it != name }.orEmpty().take(300),
            url = url,
            headers = hints?.proxyHeaders?.request.orEmpty(),
            subtitles = stream.subtitles.mapNotNull { sub ->
                if (sub.url.toHttpUrlOrNull() == null) null else MediaSubtitle(sub.url, sub.lang, sub.getDisplayLanguage())
            },
            quality = stream.quality.orEmpty(),
            fileName = hints?.filename.orEmpty(),
            sizeBytes = hints?.videoSize ?: 0L,
            audioDelayMs = hints?.audioDelayMs?.toLong(),
            audioDelayLanguage = hints?.audioDelayLanguage.orEmpty()
        )
    }
}
