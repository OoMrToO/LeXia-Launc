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
        /** The add-ons that have answered so far (lower case), found something or not. */
        @Volatile var answered: Set<String> = emptySet()
        val torrents = AtomicInteger()
        val unplayable = AtomicInteger()
        @Volatile var error: String = ""
    }

    /** Answers sooner than this came from a search already running. */
    private const val JOINED_MS = 400L

    @Volatile var notes = Notes()
        private set

    /** One search being waited for: [drop] ends the wait, with nothing. */
    private class Waiting(val videoId: String, val drop: () -> Unit)
    private val waiting = java.util.concurrent.ConcurrentHashMap.newKeySet<Waiting>()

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
     *
     * One the viewer waits for (not [quiet]) goes before all others: those wait, and whoever waited for
     * them is told nothing was found. [anew]: asked again from the beginning, not joined: the addresses
     * found a moment ago would not open.
     */
    fun streams(
        context: Context,
        type: String,
        videoId: String,
        season: Int?,
        episode: Int?,
        favoriteScraperId: String = "",
        quiet: Boolean = false,
        anew: Boolean = false,
        onUpdate: (List<MediaStream>) -> Unit
    ): List<MediaStream> {
        // Live TV providers saying "tv" (Kool, TvVoo) are not asked for series.
        com.nuvio.tv.LeXiaLiveSources.keepOutOfSearch(context)
        // No film on screen: a search the player paused and left paused (player kept behind) must not
        // hold this one ([com.nuvio.tv.LeXiaNuvio.pauseSearches]).
        if (!com.nuvio.tv.LeXiaCinema.playing) com.nuvio.tv.LeXiaNuvio.pauseSearches(context, false)
        val found = Notes()
        if (!quiet) notes = found
        val memory = SourceMemory(context)
        val waitFor = memory.worthWaiting()?.takeIf { it.isNotEmpty() }
        // Add-ons that usually answer late: once there is something to play they are not waited for;
        // they go on behind and what they find still comes onto the page (10 Aralık, "hız istiyorum").
        val slow = memory.slowAddons()
        val started = System.currentTimeMillis()
        // Per add-on: when it answered, how many playable sources, whether one was Türkçe dublaj.
        val answers = java.util.concurrent.ConcurrentHashMap<String, Triple<Long, Int, Boolean>>()
        val enough = CompletableDeferred<List<MediaStream>>()
        val attached = AtomicBoolean(true)
        val flow = LeXiaNuvio.streamRepository(context)
            .getStreamsFromAllAddons(
                type, videoId, season, episode,
                forceRefresh = anew,
                // Nuvio's own "keep to this provider": it runs alone first; the other providers
                // run only when it finds nothing (PluginManager.executeScrapersStreaming).
                priorityBingeGroup = favoriteScraperId.takeIf { it.isNotBlank() }?.let { pluginBingeGroup(scraperId = it) },
                preferredPluginOnly = favoriteScraperId.isNotBlank()
            )
        val dropped = AtomicBoolean(false)
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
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
                            val now = System.currentTimeMillis() - started
                            result.data.forEach { group ->
                                val name = group.addonName.trim().lowercase()
                                if (name.isNotEmpty() && !answers.containsKey(name)) {
                                    val ok = group.streams.filter { !it.isTorrent() }.mapNotNull { toMediaStream(it) }
                                    answers[name] = Triple(now, ok.size, ok.any { it.tags.turkish == "Dublaj" })
                                }
                            }
                            found.answered = answers.keys.toSet()
                            found.torrents.set(torrents)
                            found.unplayable.set(unplayable)
                            if (latest.isNotEmpty() && attached.get()) onUpdate(latest)
                            // Every provider that found something lately has answered (the slow ones too
                            // once there is something to play): the rest are not waited for. What comes
                            // later still reaches the page through [onUpdate].
                            if (waitFor != null) {
                                val answered = result.data.mapTo(HashSet()) { it.addonName.trim().lowercase() }
                                val needed = if (latest.isNotEmpty()) waitFor - slow else waitFor
                                if (needed.all { it in answered }) enough.complete(latest)
                            }
                        }
                        is NetworkResult.Error -> found.error = result.message
                        NetworkResult.Loading -> Unit
                    }
                }
                memory.answered(videoId, gave)
                // An answer within a moment is a search already running (or done) being joined: it
                // says nothing of the add-on's speed and is not counted.
                // An answer that waited through the player's pause ([LeXiaNuvio.pauseSearches]) says nothing of
                // its speed either.
                val paused = com.nuvio.tv.LeXiaNuvio.pausedAt - started
                val timed = answers.filterValues { it.first >= JOINED_MS && (paused < 0 || it.first < paused) }
                memory.addonsAnswered(timed)
                // Açılış süreleri: the slowest provider of a search the viewer waited for.
                if (!quiet) timed.maxByOrNull { it.value.first }?.let { (name, a) -> Timings.add(context, Timings.SLOWEST, a.first, name) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                if (found.error.isBlank()) found.error = e.message.orEmpty()
            } finally {
                attached.set(false)
                // Half a search is not kept as the title's sources.
                enough.complete(if (dropped.get()) emptyList() else latest)
            }
        }
        val mine = Waiting(videoId) {
            dropped.set(true)
            job.cancel()
            // Dropped before it began, it never comes to its end above.
            enough.complete(emptyList())
        }
        if (!quiet) {
            waiting.filter { it.videoId != videoId }.forEach { it.drop() }
            LeXiaNuvio.searchFirst(context, videoId)
        }
        waiting.add(mine)
        job.invokeOnCompletion { waiting.remove(mine) }
        job.start()
        // Not detached on return: add-ons not waited for still bring their sources to the page
        // ([onUpdate]) until the whole search is over; the page drops answers of a search it left.
        return runBlocking { enough.await() }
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
            streamType = stream.declaredType.orEmpty(),
            fileName = hints?.filename.orEmpty(),
            sizeBytes = hints?.videoSize ?: 0L,
            audioDelayMs = hints?.audioDelayMs?.toLong(),
            audioDelayLanguage = hints?.audioDelayLanguage.orEmpty()
        )
    }
}
