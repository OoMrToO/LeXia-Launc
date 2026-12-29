// LeXia stand-in for a part of NuvioTV that the copied files refer to but LeXia does not
// have (accounts, sync, profiles, CloudStream extensions, Hilt). Not Nuvio code: keep it minimal.
package com.nuvio.tv

import com.nuvio.tv.core.cloud.CloudLibraryPlaybackProgressStore
import com.nuvio.tv.core.cloud.CloudLibraryPlaybackSessionStore
import com.nuvio.tv.core.cloud.CloudLibraryRepository
import com.nuvio.tv.core.player.EpisodeShufflePlayback
import com.nuvio.tv.core.player.TrailerPlayerPool
import com.nuvio.tv.core.recommendations.TvRecommendationManager
import com.nuvio.tv.core.tmdb.TmdbMetadataService
import com.nuvio.tv.data.local.AnimeSkipSettingsDataStore
import com.nuvio.tv.data.local.AudioDelayRouteDataStore
import com.nuvio.tv.data.local.DeviceLocalPlayerPreferences
import com.nuvio.tv.data.local.EpisodeShuffleStore
import com.nuvio.tv.data.local.LayoutPreferenceDataStore
import com.nuvio.tv.data.local.MDBListSettingsDataStore
import com.nuvio.tv.data.local.TmdbSettingsDataStore
import com.nuvio.tv.data.local.TrackPreferenceDataStore
import com.nuvio.tv.data.local.TrailerSettingsDataStore
import com.nuvio.tv.data.local.TraktAuthDataStore
import com.nuvio.tv.data.local.TraktSettingsDataStore
import com.nuvio.tv.data.local.WatchedItemsPreferences
import com.nuvio.tv.data.local.WatchedSeriesStateHolder
import com.nuvio.tv.data.remote.api.AniSkipApi
import com.nuvio.tv.data.remote.api.AnimeSkipApi
import com.nuvio.tv.data.remote.api.IntroDbApi
import com.nuvio.tv.data.remote.api.ParentalGuideApi
import com.nuvio.tv.data.remote.api.PlaybackIssueReportApi
import com.nuvio.tv.data.repository.LeXiaProgress
import com.nuvio.tv.data.repository.MDBListRepository
import com.nuvio.tv.data.repository.ParentalGuideRepository
import com.nuvio.tv.data.repository.PlaybackIssueReportRepository
import com.nuvio.tv.data.repository.SimklIdResolver
import com.nuvio.tv.data.repository.SkipIntroRepository
import com.nuvio.tv.data.repository.TraktEpisodeMappingService
import com.nuvio.tv.data.repository.TraktRelatedService
import com.nuvio.tv.data.simkl.SimklAuthRepository
import com.nuvio.tv.data.simkl.SimklRelatedService
import com.nuvio.tv.data.simkl.defaultSimklApiConfiguration
import com.nuvio.tv.data.trailer.TrailerService
import com.nuvio.tv.domain.model.EpisodeShuffle
import com.nuvio.tv.ui.screens.player.PlayerViewModel
import kotlinx.coroutines.Dispatchers
import android.app.Activity
import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.CreationExtras
import com.nuvio.tv.core.auth.AuthManager
import com.nuvio.tv.core.plugin.PluginManager
import com.nuvio.tv.core.plugin.PluginRuntime
import com.nuvio.tv.core.plugin.cloudstream.ExternalExtensionLoader
import com.nuvio.tv.core.plugin.cloudstream.ExternalExtensionRunner
import com.nuvio.tv.core.plugin.cloudstream.ExternalRepoParser
import com.nuvio.tv.core.profile.ProfileManager
import com.nuvio.tv.core.sync.PluginSyncService
import com.nuvio.tv.data.local.PluginDataStore
import androidx.datastore.preferences.core.edit
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.core.debrid.DebridStreamPresentation
import com.nuvio.tv.core.debrid.DirectDebridResolver
import com.nuvio.tv.core.debrid.DirectDebridStreamPreparer
import com.nuvio.tv.core.debrid.LocalDebridAvailabilityService
import com.nuvio.tv.core.network.NoDelaySocketFactory
import com.nuvio.tv.core.party.PartyRepository
import com.nuvio.tv.core.player.ExternalPlaybackTracker
import com.nuvio.tv.core.player.SubtitleFileCache
import com.nuvio.tv.core.streams.StreamBadgePresentation
import com.nuvio.tv.core.streams.YouTubeStreamResolver
import com.nuvio.tv.core.sync.AddonSyncService
import com.nuvio.tv.core.tmdb.TmdbService
import com.nuvio.tv.core.torrent.TorrentService
import com.nuvio.tv.core.torrent.TorrentSettings
import com.nuvio.tv.core.tracking.TrackingProvider
import com.nuvio.tv.core.tracking.TrackingProviderRegistry
import com.nuvio.tv.core.tracking.TrackingScrobbleCoordinator
import com.nuvio.tv.data.local.AddonPreferences
import com.nuvio.tv.data.local.BingeGroupCacheDataStore
import com.nuvio.tv.data.local.DebridSettingsDataStore
import com.nuvio.tv.data.local.PlayerSettingsDataStore
import com.nuvio.tv.data.local.StreamBadgeSettingsDataStore
import com.nuvio.tv.data.local.StreamLinkCacheDataStore
import com.nuvio.tv.data.mediaserver.ServerPlayback
import com.nuvio.tv.data.mediaserver.ServerStreams
import com.nuvio.tv.data.remote.api.AddonApi
import com.nuvio.tv.data.remote.dto.AddonBehaviorHintsAdapterFactory
import com.nuvio.tv.data.remote.api.TmdbApi
import com.nuvio.tv.data.mediaserver.ServerCatalog
import com.nuvio.tv.data.repository.AddonRepositoryImpl
import com.nuvio.tv.data.repository.MetaRepositoryImpl
import com.nuvio.tv.domain.repository.MetaRepository
import com.nuvio.tv.data.repository.LeXiaMetaRepository
import com.nuvio.tv.data.repository.LeXiaSubtitleRepository
import com.nuvio.tv.data.repository.LeXiaWatchProgressRepository
import com.nuvio.tv.data.repository.StreamRepositoryImpl
import com.nuvio.tv.data.trailer.InAppYouTubeExtractor
import com.nuvio.tv.domain.repository.AddonRepository
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.Cache
import okhttp3.OkHttpClient
import retrofit2.Retrofit
import retrofit2.converter.moshi.MoshiConverterFactory
import java.io.File
import java.util.concurrent.TimeUnit
import com.squareup.moshi.Moshi
import com.squareup.moshi.kotlin.reflect.KotlinJsonAdapterFactory

/**
 * What Hilt does in NuvioTV, by hand: Nuvio's singletons are made once for the app, and Nuvio's
 * view models are built from them.
 */
object LeXiaNuvio {
    /**
     * One of each settings store for the whole app, as NuvioTV has them (@Singleton): each new one
     * started its own never-ending watch, so every film opened left a few more running.
     */
    private val singles = java.util.concurrent.ConcurrentHashMap<Class<*>, Any>()
    @Suppress("UNCHECKED_CAST")
    private inline fun <reified T : Any> single(make: () -> T): T =
        singles[T::class.java] as T? ?: synchronized(singles) { singles[T::class.java] as T? ?: make().also { singles[T::class.java] = it } }

    /** LeXia's subtitle add-ons for the player: (type, video id) → subtitles. Blocks; set by the app. */
    @Volatile
    var subtitleSource: ((String, String) -> List<com.nuvio.tv.domain.model.Subtitle>)? = null

    /**
     * The episode after the one playing will soon be wanted (the last minutes are on): (season,
     * episode). The source page sets it while it plays an episode, so it can look the next one up.
     */
    @Volatile
    var nextEpisodeSoon: ((Int, Int) -> Unit)? = null

    /**
     * While a film plays, the add-ons' scripts (up to ten at once, one per source site) wait: on a
     * weak TV they took the processor and network the film needs as it starts (10 Aralık, "oynatıcı
     * donuyor"). Nuvio's own pause ([StreamRepository.setLocalPluginSearchPaused]); the player's
     * Kaynak panel starts them again while it is open. When the player closes they go on, so what
     * they find still comes onto the source page. [pausedAt]: when the last pause began, so an
     * add-on's answer time that includes a pause is not counted as slowness.
     */
    @Volatile
    var pausedAt = 0L
        private set

    /** When the searches last went on again (uptime): the providers a pause stopped are asked anew from then. */
    @Volatile
    var resumedAt = 0L
        private set

    /** The searches wait now ([pauseSearches]). */
    @Volatile
    var searchesPaused = false
        private set

    fun pauseSearches(context: Context, paused: Boolean) {
        if (paused) pausedAt = System.currentTimeMillis()
        else if (searchesPaused) resumedAt = android.os.SystemClock.uptimeMillis()
        searchesPaused = paused
        try { streamRepository(context).setLocalPluginSearchPaused(paused) } catch (_: Exception) {}
    }

    @Volatile private var dataStore: PluginDataStore? = null
    @Volatile private var manager: PluginManager? = null
    @Volatile private var client: OkHttpClient? = null
    @Volatile private var permissiveClient: OkHttpClient? = null
    @Volatile private var addons: AddonRepository? = null
    @Volatile private var api: AddonApi? = null
    @Volatile private var preferences: AddonPreferences? = null
    @Volatile private var meta: MetaRepository? = null
    @Volatile private var factory: ProfileDataStoreFactory? = null
    /** Set only by off-device screen tests, to show fixed sources. */
    @Volatile var streams: StreamRepository? = null
    val profileManager: ProfileManager by lazy { ProfileManager() }

    fun pluginDataStore(context: Context): PluginDataStore = dataStore ?: synchronized(this) {
        dataStore ?: PluginDataStore(
            context.applicationContext,
            Moshi.Builder().add(KotlinJsonAdapterFactory()).build(),
            dataStoreFactory(context),
            profileManager
        ).also { dataStore = it }
    }

    fun pluginManager(context: Context): PluginManager = manager ?: synchronized(this) {
        manager ?: PluginManager(
            pluginDataStore(context),
            PluginRuntime(),
            PluginSyncService(),
            AuthManager(),
            ExternalRepoParser(),
            ExternalExtensionLoader(),
            ExternalExtensionRunner()
        ).also { manager = it }
    }

    /** As Nuvio's NetworkModule builds them: one validating client, and a permissive one for addon addresses. */
    internal val moshi: Moshi by lazy {
        Moshi.Builder().add(AddonBehaviorHintsAdapterFactory).add(KotlinJsonAdapterFactory()).build()
    }

    private fun okHttpClient(context: Context): OkHttpClient = client ?: synchronized(this) {
        client ?: OkHttpClient.Builder()
            .dns(LeXiaDns)
            .socketFactory(NoDelaySocketFactory)
            .cache(Cache(File(context.cacheDir, "http_cache_v2"), 50L * 1024 * 1024))
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .addInterceptor { chain ->
                chain.proceed(chain.request().newBuilder().header("User-Agent", "Nuvio/dev").build())
            }
            .addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                if (response.code in 400..599) response.newBuilder().header("Cache-Control", "no-store").build() else response
            }
            .build().also { client = it }
    }

    private fun addonClient(context: Context): OkHttpClient = permissiveClient ?: synchronized(this) {
        permissiveClient ?: run {
            // Add-on addresses often carry the user's own keys: their certificates are checked
            // (the TV's list plus the two Let's Encrypt roots in network_security_config), so a
            // stranger on the network cannot pose as the add-on. Before, every certificate passed.
            okHttpClient(context).newBuilder()
                .cache(Cache(File(context.cacheDir, "addon_http_cache"), 50L * 1024 * 1024))
                // An answer without an end cannot fill the TV's memory (29 Aralık).
                .addInterceptor(LeXiaPluginGuard.sizedLong)
                .build().also { permissiveClient = it }
        }
    }

    private fun retrofit(baseUrl: String, client: OkHttpClient): Retrofit = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(client)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    /** Nuvio's Stremio addon store and client (AddonPreferences, AddonRepositoryImpl). */
    fun addonRepository(context: Context): AddonRepository = addons ?: synchronized(this) {
        addons ?: AddonRepositoryImpl(
            addonApi(context),
            addonPreferences(context),
            AddonSyncService(),
            AuthManager(),
            context.applicationContext
        ).also { addons = it }
    }

    private fun addonPreferences(context: Context): AddonPreferences = preferences ?: synchronized(this) {
        preferences ?: AddonPreferences(dataStoreFactory(context), profileManager).also { preferences = it }
    }

    /**
     * Makes Nuvio's list of Stremio addons the given one, in that order. LeXia's own settings screen
     * still keeps the list; this hands it to Nuvio's store before a search.
     */
    suspend fun setStremioAddons(context: Context, given: List<String>) {
        // Cinemeta stays, as in Nuvio's defaults (AddonPreferences): it is where episode lists and
        // details come from when no other add-on gives them; it gives no streams.
        val urls = if (given.any { it.contains("v3-cinemeta.strem.io") }) given else given + CINEMETA
        val store = addonPreferences(context)
        val have = store.installedAddonUrls.first()
        fun key(url: String) = url.trim().trimEnd('/').removeSuffix("/manifest.json").lowercase()
        val wanted = urls.map(::key).toSet()
        have.filter { key(it) !in wanted }.forEach { store.removeAddon(it) }
        val kept = have.map(::key).toSet()
        urls.filter { key(it) !in kept }.forEach { store.addAddon(it) }
        if (urls.isNotEmpty()) store.setAddonOrder(urls)
        // Nuvio's add-on list starts empty and fills only once its saved manifests are read (or
        // fetched): on the first search after the TV starts, the search took that empty list and
        // asked no add-on at all, so only the slow plugin repositories answered. It is waited for
        // here, a few seconds at most.
        withTimeoutOrNull(ADDONS_WAIT_MS) {
            addonRepository(context).getInstalledAddons().first { it.size >= urls.size }
        }
    }

    private const val ADDONS_WAIT_MS = 5_000L

    /**
     * Sets up the source search ahead of time, off the main thread: Nuvio's add-on list and saved
     * manifests, the plugin providers and their settings. The first source page then starts at once.
     */
    suspend fun warmSources(context: Context, addonUrls: List<String>) {
        setStremioAddons(context, addonUrls)
        streamRepository(context).getCachedStreamsFromAllAddons("movie", "tt0000000", null, null)
    }

    /** Nuvio's details source (MetaRepositoryImpl): film and episode information from the add-ons. */
    fun metaRepository(context: Context): MetaRepository = meta ?: synchronized(this) {
        meta ?: LeXiaMetaDates.Repository(MetaRepositoryImpl(context.applicationContext, addonApi(context), addonRepository(context), ServerCatalog()))
            .also { meta = it }
    }

    /** The same, with the episodes' names as the add-ons wrote them (LeXia's own episode list). */
    fun rawMeta(context: Context): MetaRepository = metaRepository(context).let { (it as? LeXiaMetaDates.Repository)?.raw ?: it }

    private const val CINEMETA = "https://v3-cinemeta.strem.io"

    private fun addonApi(context: Context): AddonApi = api ?: synchronized(this) {
        api ?: retrofit("https://placeholder.nuvio.tv/", addonClient(context)).create(AddonApi::class.java).also { api = it }
    }

    /**
     * One for the whole app, as Hilt's @Singleton gives Nuvio: a second one on the same file made
     * DataStore throw "multiple DataStores active" and closed LeXia the second time a film was opened.
     */
    @Volatile
    private var devicePrefs: DeviceLocalPlayerPreferences? = null

    private fun deviceLocalPlayerPreferences(context: Context): DeviceLocalPlayerPreferences = devicePrefs ?: synchronized(this) {
        devicePrefs ?: DeviceLocalPlayerPreferences(context.applicationContext).also { devicePrefs = it }
    }

    private fun dataStoreFactory(context: Context): ProfileDataStoreFactory = factory ?: synchronized(this) {
        factory ?: ProfileDataStoreFactory(context.applicationContext).also { factory = it }
    }

    val tmdbService: TmdbService by lazy {
        TmdbService(
            Retrofit.Builder()
                .baseUrl("https://api.themoviedb.org/3/")
                .client(OkHttpClient.Builder().dns(LeXiaDns).build())
                .addConverterFactory(MoshiConverterFactory.create(moshi))
                .build()
                .create(TmdbApi::class.java)
        )
    }

    private val serverStreams = ServerStreams()
    private val debridPresentation = DebridStreamPresentation()

    /** Nuvio's stream search (StreamRepositoryImpl): Stremio addons and plugin scrapers together. */
    fun streamRepository(context: Context): StreamRepository = streams ?: synchronized(this) {
        streams ?: context.applicationContext.let { app -> LeXiaSearches { newStreamRepository(app) } }.also { streams = it }
    }

    private fun newStreamRepository(context: Context): StreamRepository = StreamRepositoryImpl(
        context,
        addonApi(context),
        addonRepository(context),
        pluginManager(context),
        profileManager,
        single { DebridSettingsDataStore(dataStoreFactory(context), profileManager) },
        tmdbService,
        debridPresentation,
        LocalDebridAvailabilityService(),
        serverStreams
    )

    /** The viewer waits for [videoId]'s sources: the searches of titles left behind wait ([LeXiaSearches]). */
    fun searchFirst(context: Context, videoId: String) {
        (streamRepository(context) as? LeXiaSearches)?.only(videoId)
    }


    private val playerClient: OkHttpClient by lazy { OkHttpClient.Builder().dns(LeXiaDns).build() }

    private fun playerRetrofit(baseUrl: String): Retrofit = Retrofit.Builder()
        .baseUrl(baseUrl)
        .client(playerClient)
        .addConverterFactory(MoshiConverterFactory.create(moshi))
        .build()

    /** Nuvio's skip-intro lookups (IntroDB, AniSkip, Anime Skip), with NuvioTV's addresses. */
    private val skipIntroRepository: (Context) -> SkipIntroRepository = { context ->
        SkipIntroRepository(
            playerRetrofit(BuildConfig.INTRODB_API_URL.ifEmpty { "https://localhost/" }).create(IntroDbApi::class.java),
            playerRetrofit("https://api.aniskip.com/v2/").create(AniSkipApi::class.java),
            playerRetrofit("https://api.anime-skip.com/").create(AnimeSkipApi::class.java),
            SimklIdResolver(playerClient, defaultSimklApiConfiguration()),
            single { AnimeSkipSettingsDataStore(dataStoreFactory(context), profileManager) },
            tmdbService
        )
    }

    private val tmdbApi: TmdbApi by lazy {
        Retrofit.Builder()
            .baseUrl("https://api.themoviedb.org/3/")
            .client(OkHttpClient.Builder().dns(LeXiaDns).build())
            .addConverterFactory(MoshiConverterFactory.create(moshi))
            .build()
            .create(TmdbApi::class.java)
    }

    /**
     * LeXia's choices among the player settings NuvioTV leaves off by default, written once into
     * Nuvio's own settings store: the next episode's sources are found while this one plays, the
     * next episode starts in the player (same provider first), and a source that will not start
     * gives way to the next one. Raise [PLAYER_DEFAULTS] to write a new set.
     */
    fun applyPlayerDefaults(context: Context) {
        val app = context.applicationContext
        val marks = app.getSharedPreferences("lexia_nuvio", Context.MODE_PRIVATE)
        val done = marks.getInt("player_defaults", 0)
        if (done >= PLAYER_DEFAULTS) return
        val settings = single { PlayerSettingsDataStore(dataStoreFactory(app), profileManager, app) }
        kotlinx.coroutines.runBlocking {
            if (done < 2) {
                // A video that will not start in ExoPlayer is tried once more in MPV (Nuvio's setting, off by default there).
                settings.setAutoSwitchInternalPlayerOnError(true)
            }
            if (done < 3) {
                // Nuvio's own TMDB lookups (the pause overlay's synopsis, localized titles) in Turkish.
                try { single { com.nuvio.tv.data.local.TmdbSettingsDataStore(dataStoreFactory(app), profileManager) }.setLanguage("tr") } catch (_: Exception) {}
            }
            if (done < 4) {
                // Films move as in the cinema: the TV switches to the film's frame rate (24 Hz) and back after.
                settings.setFrameRateMatchingMode(com.nuvio.tv.data.local.FrameRateMatchingMode.START_STOP)
            }
            if (done < 5) {
                // "Sonraki bölüm" when the credits begin, not in the last seconds: Nuvio waits for 99 %
                // (34 s before the end of a 56-minute episode), and with no credits data that is
                // after the credits. 97 %: about a minute and a half before the end of an hour.
                settings.setNextEpisodeThresholdMode(com.nuvio.tv.data.local.NextEpisodeThresholdMode.PERCENTAGE)
                settings.setNextEpisodeThresholdPercent(97f)
            }
            if (done < 6) {
                // Films are fetched over two connections at once (Nuvio's own feature, off by default):
                // a slow site fills the buffer sooner, so films start sooner and stop less while playing.
                // Nuvio skips it for streams (HLS/DASH) and torrents by itself.
                settings.setParallelNetworkEnabled(true)
                settings.setUseParallelConnections(true)
            }
            if (done < 7) {
                // HDR films: subtitles a little dimmer, so a white line does not glare at full HDR
                // brightness (Nuvio's own HDR subtitle option, off by default there).
                val s = settings.playerSettings.first().subtitleStyle
                settings.setSubtitleHdrTextColor(s.textColor)
                settings.setSubtitleHdrBrightness(HDR_SUB_LEVELS[2])
                settings.setSubtitleHdrStyleEnabled(true)
            }
            if (done < 8) {
                // The player's own "watch this next" at a film's end never shows in LeXia, but it was looked for
                // near every end, up to eight seconds, and Geri in that time closed the film whatever was open.
                settings.setPostPlayRecommendationsEnabled(false)
            }
            if (done < 9) {
                // The film's own scenes (Diğer › Sahneler, their marks on the bar, ▶▶| between them). They are read
                // from every file anyway, for "Girişi atla"; the switch to show them was never put on (25 Aralık).
                settings.setExoChaptersEnabled(true)
            }
            if (done >= 1) return@runBlocking
            settings.setPreloadNextEpisodeSources(true)
            settings.setStreamAutoPlayNextEpisodeEnabled(true)
            settings.setStreamAutoPlayPreferBingeGroupForNextEpisode(true)
            settings.setStreamAutoPlayMode(com.nuvio.tv.data.local.StreamAutoPlayMode.FIRST_STREAM)
            settings.setStreamAutoPlayFallbackOnFailure(true)
            settings.setStreamReuseLastLinkCacheHours(6)
            settings.setSkipIntroEnabled(true)
        }
        marks.edit().putInt("player_defaults", PLAYER_DEFAULTS).apply()
    }

    private const val PLAYER_DEFAULTS = 9

    /** How many connections fetch the next film and the size of each piece ([LeXiaFourK]); written only when it changes. */
    fun setLines(context: Context, count: Int, pieceKb: Int) = kotlinx.coroutines.runBlocking {
        val store = playerSettingsStore(context)
        val now = store.playerSettings.first()
        if (now.parallelConnectionCount == count && now.parallelChunkSizeKb == pieceKb) return@runBlocking
        // The smaller part first: at no moment more memory than the larger of the two sets.
        if (pieceKb < now.parallelChunkSizeKb) {
            store.setParallelChunkSizeKb(pieceKb)
            store.setParallelConnectionCount(count)
        } else {
            store.setParallelConnectionCount(count)
            store.setParallelChunkSizeKb(pieceKb)
        }
    }

    /** Nuvio's HDR subtitle brightness for LeXia's levels: Kapalı (not used), Hafif, Orta, Belirgin. */
    private val HDR_SUB_LEVELS = intArrayOf(100, 70, 45, 20)

    /** Ayarlar › Altyazı görünümü › "HDR'de altyazı": 0 Kapalı, 1 Hafif, 2 Orta, 3 Belirgin kısık. */
    fun hdrSubtitleDim(context: Context): Int {
        val s = playerSettings(context).subtitleStyle
        if (!s.hdrStyleEnabled) return 0
        return (1..3).minByOrNull { kotlin.math.abs(HDR_SUB_LEVELS[it] - s.hdrBrightness) } ?: 2
    }

    fun setHdrSubtitleDim(context: Context, level: Int) = kotlinx.coroutines.runBlocking {
        val store = playerSettingsStore(context)
        store.setSubtitleHdrTextColor(store.playerSettings.first().subtitleStyle.textColor)
        if (level in 1..3) store.setSubtitleHdrBrightness(HDR_SUB_LEVELS[level])
        store.setSubtitleHdrStyleEnabled(level in 1..3)
    }

    /**
     * LeXia's own language choices (Ayarlar › Oynatma ve Takip) for Nuvio's player: the audio and
     * subtitle language it picks by itself. Empty = the TV's language (Nuvio's default).
     */
    /** One shared lookup (it keeps what it found): IMDb's parents guide, as the player shows it. */
    private val parentalGuide by lazy {
        ParentalGuideRepository(playerRetrofit("https://api.tiffara.com/").create(ParentalGuideApi::class.java))
    }

    /**
     * The content warnings the player shows when a film starts ("Şiddet" to "Orta"), most severe
     * first, five at most; for LeXia's trailers. Blocks: call it off the main thread. Empty when
     * unknown.
     */
    fun contentWarnings(context: Context, imdbId: String): List<Pair<String, String>> {
        if (!imdbId.startsWith("tt")) return emptyList()
        val guide = try {
            kotlinx.coroutines.runBlocking { parentalGuide.getParentalGuide(imdbId) }
        } catch (e: Exception) {
            null
        } ?: return emptyList()
        val r = context.applicationContext.resources
        val order = mapOf("severe" to 0, "moderate" to 1, "mild" to 2)
        return listOfNotNull(
            guide.nudity?.let { R.string.parental_nudity to it },
            guide.violence?.let { R.string.parental_violence to it },
            guide.profanity?.let { R.string.parental_profanity to it },
            guide.alcohol?.let { R.string.parental_alcohol to it },
            guide.frightening?.let { R.string.parental_frightening to it }
        ).sortedBy { order[it.second.lowercase()] ?: 3 }.map { (label, level) ->
            r.getString(label) to when (level.lowercase()) {
                "severe" -> r.getString(R.string.parental_severity_severe)
                "moderate" -> r.getString(R.string.parental_severity_moderate)
                "mild" -> r.getString(R.string.parental_severity_mild)
                else -> level
            }
        }.take(5)
    }

    /**
     * LeXia's language choices for Nuvio's player. [smart]: "Ses aynı dildeyse altyazı açılmasın"
     * = Nuvio's forced-subtitles rule (when the sound is in the subtitle language, only forced ones).
     */
    fun syncLanguages(context: Context, audio: String, subtitle: String, smart: Boolean = true) {
        val store = playerSettingsStore(context)
        val now = playerSettings(context)
        kotlinx.coroutines.runBlocking {
            if (now.subtitleStyle.useForcedSubtitles != smart) store.setUseForcedSubtitles(smart)
            val a = audio.ifBlank { com.nuvio.tv.data.local.AudioLanguageOption.DEVICE }
            if (now.preferredAudioLanguage != a) store.setPreferredAudioLanguage(a)
            if (subtitle.isNotBlank() && subtitle != "off" && now.subtitleStyle.preferredLanguage != subtitle) {
                store.setSubtitlePreferredLanguage(subtitle)
            }
        }
    }

    /** LeXia's subtitle looks (Ayarlar › Oynatma ve Takip › Altyazı görünümü): 0 Klasik, 1 Kutulu, 2 Kalın, 3 Sarı. */
    fun subtitleLook(context: Context): Int = lookOf(playerSettings(context).subtitleStyle)

    internal fun lookOf(s: com.nuvio.tv.data.local.SubtitleStyleSettings): Int = when {
        s.textColor == SUB_YELLOW -> 3
        android.graphics.Color.alpha(s.backgroundColor) > 0 -> 1
        s.bold -> 2
        else -> 0
    }

    fun setSubtitleLook(context: Context, look: Int) = kotlinx.coroutines.runBlocking {
        val store = playerSettingsStore(context)
        store.setSubtitleTextColor(if (look == 3) SUB_YELLOW else android.graphics.Color.WHITE)
        // HDR films keep the same colour, only dimmer.
        store.setSubtitleHdrTextColor(if (look == 3) SUB_YELLOW else android.graphics.Color.WHITE)
        store.setSubtitleBackgroundColor(if (look == 1) subtitleBoxColor(context) else android.graphics.Color.TRANSPARENT)
        store.setSubtitleBackgroundRadius(if (look == 1) 6 else 0)
        val edge = subtitleEdge(context)
        store.setSubtitleOutlineEnabled(look != 1 && edge > 0)
        store.setSubtitleOutlineColor(android.graphics.Color.BLACK)
        store.setSubtitleOutlineWidth(if (look == 2) edge + 1 else edge.coerceAtLeast(1))
        store.setSubtitleBold(look == 2)
    }

    private fun marks(context: Context) = context.applicationContext.getSharedPreferences("lexia_nuvio", Context.MODE_PRIVATE)

    /** Ayarlar › Altyazı görünümü › Kutu koyuluğu: the box's darkness in percent (45, 70, 90); Kutulu only. */
    fun subtitleBox(context: Context): Int = marks(context).getInt("subBox", 70)

    private fun subtitleBoxColor(context: Context): Int =
        android.graphics.Color.argb(subtitleBox(context) * 255 / 100, 0, 0, 0)

    fun setSubtitleBox(context: Context, percent: Int) {
        marks(context).edit().putInt("subBox", percent).commit()
        if (subtitleLook(context) == 1) kotlinx.coroutines.runBlocking {
            playerSettingsStore(context).setSubtitleBackgroundColor(subtitleBoxColor(context))
        }
    }

    /** Ayarlar › Altyazı görünümü › Yazı kenarı: 0 none, 2 thin, 3 thick (Klasik, Kalın and Sarı). */
    fun subtitleEdge(context: Context): Int = marks(context).getInt("subEdge", 2)

    fun setSubtitleEdge(context: Context, edge: Int) {
        marks(context).edit().putInt("subEdge", edge).commit()
        setSubtitleLook(context, subtitleLook(context))
    }

    /** How far above the bottom the subtitles sit, percent (Nuvio: -20…50, default 5). */
    fun subtitleOffset(context: Context): Int = playerSettings(context).subtitleStyle.verticalOffset

    fun setSubtitleOffset(context: Context, offset: Int) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setSubtitleVerticalOffset(offset)
    }

    fun subtitleSize(context: Context): Int = playerSettings(context).subtitleStyle.size

    /** Ayarlar › Altyazı görünümü back to its first state: Klasik, Normal size, Normal place, Kısık on HDR. */
    fun resetSubtitleLook(context: Context) {
        marks(context).edit().remove("subBox").remove("subEdge").commit()
        setSubtitleLook(context, 0)
        setSubtitleSize(context, 120)
        setSubtitleOffset(context, 5)
        setHdrSubtitleDim(context, 2)
    }

    /** Style, size and place in one read (the settings page keeps them, not reading on every row). */
    fun subtitleLookNow(context: Context): Triple<Int, Int, Int> {
        val s = playerSettings(context).subtitleStyle
        return Triple(lookOf(s), s.size, s.verticalOffset)
    }

    /** Subtitle size, percent (Nuvio: 50…200, default 120). */
    fun setSubtitleSize(context: Context, percent: Int) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setSubtitleSize(percent)
    }

    const val SUB_YELLOW = 0xFFFFD54A.toInt()

    private fun playerSettingsStore(context: Context) =
        single { PlayerSettingsDataStore(dataStoreFactory(context.applicationContext), profileManager, context.applicationContext) }

    private fun playerSettings(context: Context): com.nuvio.tv.data.local.PlayerSettings =
        kotlinx.coroutines.runBlocking { playerSettingsStore(context).playerSettings.first() }

    /**
     * The player's start buffer: whether its own buffer settings are used, how much it holds before
     * the picture starts, and after a stall. Live TV starts on less, like a TV box.
     */
    fun startBuffer(context: Context): Triple<Boolean, Int, Int> = playerSettings(context).let {
        Triple(it.bufferEngineEnabled, it.bufferSettings.bufferForPlaybackMs, it.bufferSettings.bufferForPlaybackAfterRebufferMs)
    }

    fun setStartBuffer(context: Context, engine: Boolean, startMs: Int, afterStallMs: Int) = kotlinx.coroutines.runBlocking {
        val store = playerSettingsStore(context)
        store.setBufferEngineEnabled(engine)
        store.setBufferForPlaybackMs(startMs)
        store.setBufferForPlaybackAfterRebufferMs(afterStallMs)
    }

    /** Nuvio's frame rate matching: the TV takes the film's own rate while it plays. */
    /** Ayarlar › Sonraki bölüm: the next episode starts by itself after the card's count (true) or only when chosen. */
    fun nextEpisodeAuto(context: Context): Boolean = playerSettings(context).streamAutoPlayNextEpisodeEnabled

    fun setNextEpisodeAuto(context: Context, on: Boolean) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setStreamAutoPlayNextEpisodeEnabled(on)
    }

    /**
     * When the next episode's card comes: a share of the episode played (97, 99) or, negative,
     * minutes before the end (-2 = the last two minutes).
     */
    fun nextEpisodeCard(context: Context): Int {
        val s = playerSettings(context)
        return if (s.nextEpisodeThresholdMode == com.nuvio.tv.data.local.NextEpisodeThresholdMode.MINUTES_BEFORE_END)
            -s.nextEpisodeThresholdMinutesBeforeEnd.toInt().coerceAtLeast(1)
        else s.nextEpisodeThresholdPercent.toInt()
    }

    fun setNextEpisodeCard(context: Context, at: Int) = kotlinx.coroutines.runBlocking {
        val store = playerSettingsStore(context)
        if (at < 0) {
            store.setNextEpisodeThresholdMode(com.nuvio.tv.data.local.NextEpisodeThresholdMode.MINUTES_BEFORE_END)
            store.setNextEpisodeThresholdMinutesBeforeEnd(-at.toFloat())
        } else {
            store.setNextEpisodeThresholdMode(com.nuvio.tv.data.local.NextEpisodeThresholdMode.PERCENTAGE)
            store.setNextEpisodeThresholdPercent(at.toFloat())
        }
    }

    fun frameRateMatching(context: Context): Boolean =
        playerSettings(context).frameRateMatchingMode != com.nuvio.tv.data.local.FrameRateMatchingMode.OFF

    fun setFrameRateMatching(context: Context, on: Boolean) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setFrameRateMatchingMode(
            if (on) com.nuvio.tv.data.local.FrameRateMatchingMode.START_STOP else com.nuvio.tv.data.local.FrameRateMatchingMode.OFF
        )
    }

    /**
     * What was chosen in the player for each film or series (sound and subtitle, their timing, speed) and the intros and
     * credits learned, for the backup: name to value (text, whole or broken number). Reads files.
     */
    fun chosen(context: Context): Map<String, Map<String, Any>> {
        val app = context.applicationContext
        val tracks = kotlinx.coroutines.runBlocking { tracks(app).data.first() }.asMap().entries.associate { it.key.name to it.value }
        return mapOf(TRACKS to tracks) + LEARNED.associateWith { file ->
            app.getSharedPreferences(file, Context.MODE_PRIVATE).all.mapNotNull { (k, v) -> v?.let { k to it } }.toMap()
        }
    }

    /** From the backup: what this TV does not know. A title chosen for here keeps all of its own choice. */
    fun putChosen(context: Context, from: Map<String, Map<String, Any>>) {
        val app = context.applicationContext
        for (file in LEARNED) {
            val sp = app.getSharedPreferences(file, Context.MODE_PRIVATE)
            val e = sp.edit()
            from[file].orEmpty().forEach { (k, v) -> if (v is String && !sp.contains(k)) e.putString(k, v) }
            e.commit()
        }
        val theirs = from[TRACKS].orEmpty()
        if (theirs.isEmpty()) return
        kotlinx.coroutines.runBlocking {
            tracks(app).edit { p ->
                // Sound and subtitle are one choice: half of one and half of another would be neither.
                fun of(name: String) = name.substringAfter('|') + when (name.substringBefore('|')) { "sub_delay_ms" -> "|d"; "playback_speed" -> "|s"; else -> "" }
                val here = p.asMap().keys.map { of(it.name) }.toSet()
                for ((k, v) in theirs) {
                    if ('|' !in k || of(k) in here) continue
                    when {
                        k.startsWith("sub_delay_ms|") -> (v as? Number)?.let { p[androidx.datastore.preferences.core.intPreferencesKey(k)] = it.toInt() }
                        k.startsWith("playback_speed|") -> (v as? Number)?.let { p[androidx.datastore.preferences.core.floatPreferencesKey(k)] = it.toFloat() }
                        v is String -> p[androidx.datastore.preferences.core.stringPreferencesKey(k)] = v
                    }
                }
            }
        }
    }

    /** The file of [TrackPreferenceDataStore]. */
    private const val TRACKS = "track_preference"
    private val LEARNED = listOf(LeXiaIntroMemory.FILE, LeXiaEndMemory.FILE)
    private fun tracks(app: Context) = dataStoreFactory(app).get(profileManager.activeProfileId.value, TRACKS)

    /** The player's picture fit (an AspectMode's name), kept on this device. */
    fun aspectMode(context: Context): String = kotlinx.coroutines.runBlocking {
        deviceLocalPlayerPreferences(context).aspectMode.first().name
    }

    fun setAspectMode(context: Context, name: String) = kotlinx.coroutines.runBlocking {
        val mode = runCatching { com.nuvio.tv.ui.screens.player.AspectMode.valueOf(name) }.getOrNull() ?: return@runBlocking
        deviceLocalPlayerPreferences(context).setAspectMode(mode)
    }

    /** Nuvio's night sound ("off", "light", "medium", "strong"): loud scenes come down, quiet ones up. */
    fun nightMode(context: Context): String = playerSettings(context).nightMode.settingValue

    fun setNightMode(context: Context, value: String) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setNightMode(com.nuvio.tv.data.local.NightMode.fromSettingValue(value))
    }

    /** Nuvio's centre channel level (dB): voices stand out over music and effects. */
    fun dialogueBoost(context: Context): Int = playerSettings(context).centerMixLevelDb

    fun setDialogueBoost(context: Context, db: Int) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setCenterMixLevelDb(db)
    }

    /** "Sesi yükselt" (dB) when it is kept for the next films; 0 otherwise. */
    fun keptLouder(context: Context): Int = playerSettings(context).let { if (it.persistAudioAmplification) it.audioAmplificationDb else 0 }

    /** The player's sound path: "decoder priority|downmix|channels" (to put back with [setSoundPath]). */
    fun soundPath(context: Context): String = playerSettings(context).let {
        "${it.decoderPriority}|${it.downmixEnabled}|${it.audioOutputChannels.settingValue}"
    }

    fun setSoundPath(context: Context, path: String) = kotlinx.coroutines.runBlocking {
        val p = path.split('|')
        if (p.size != 3) return@runBlocking
        val store = playerSettingsStore(context)
        store.setDecoderPriority(p[0].toIntOrNull() ?: 1)
        store.setAudioOutputChannels(com.nuvio.tv.data.local.AudioOutputChannels.fromSettingValue(p[2]))
        store.setDownmixEnabled(p[1].toBoolean())
    }

    /** True when the sound is already decoded here with its channels for LeXia's own mix (nothing goes to the TV as Dolby). */
    fun ownMix(context: Context): Boolean = playerSettings(context).let {
        it.decoderPriority == 2 && it.downmixEnabled && it.audioOutputChannels == com.nuvio.tv.data.local.AudioOutputChannels.CHANNELS_5_1
    }

    /** The sound decoded here (the app's decoder first), 5.1 at most: [LeXiaSurround] mixes it to two. */
    fun setOwnMix(context: Context) = kotlinx.coroutines.runBlocking {
        val store = playerSettingsStore(context)
        store.setDecoderPriority(2)
        store.setAudioOutputChannels(com.nuvio.tv.data.local.AudioOutputChannels.CHANNELS_5_1)
    }

    /** The bass channel's share in the decoder's mix for two speakers: "off", "50" or "100". */
    fun setBassInMix(context: Context, value: String) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setDownmixLfeLevel(com.nuvio.tv.data.local.DownmixLfeLevel.fromSettingValue(value))
    }

    /** A sound system on the optical cable (which cannot tell what it plays): Dolby and DTS go to it as they are. */
    fun opticalPassthrough(context: Context): Boolean = playerSettings(context).forceOpticalPassthrough

    fun setOpticalPassthrough(context: Context, on: Boolean) = kotlinx.coroutines.runBlocking {
        playerSettingsStore(context).setForceOpticalPassthrough(on)
    }

    /**
     * Nuvio's player view model (ui/screens/player/PlayerViewModel.kt), built as Hilt builds it in
     * NuvioTV. [arguments] are its route arguments; [progress] is LeXia's record of where films stop.
     */
    fun playerViewModel(context: Context, arguments: Map<String, String?>, progress: LeXiaProgress?): PlayerViewModel {
        val app = context.applicationContext
        val stores = dataStoreFactory(app)
        val badgeSettings = single { StreamBadgeSettingsDataStore(stores, profileManager) }
        val watchProgress = LeXiaWatchProgressRepository(progress)
        val watchedItems = single { WatchedItemsPreferences(stores, profileManager) }
        val layout = LayoutPreferenceDataStore()
        val model = PlayerViewModel(
            context = app,
            watchProgressRepository = watchProgress,
            metaRepository = metaRepository(app),
            // What it finds for the next episode comes in LeXia's order, the dubbed one before the first one.
            streamRepository = LeXiaStreamOrder(streamRepository(app)) {
                com.nuvio.tv.ui.screens.player.LeXiaPanels.player?.let { p -> p.currentSeason?.let { s -> p.currentEpisode?.let { e -> s to e } } }
            },
            addonRepository = addonRepository(app),
            pluginManager = pluginManager(app),
            subtitleRepository = LeXiaSubtitleRepository(),
            parentalGuideRepository = ParentalGuideRepository(
                playerRetrofit("https://api.tiffara.com/").create(ParentalGuideApi::class.java)
            ),
            trackingScrobbleCoordinator = TrackingScrobbleCoordinator(TrackingProviderRegistry(emptyList<TrackingProvider>())),
            traktEpisodeMappingService = TraktEpisodeMappingService(),
            skipIntroRepository = skipIntroRepository(app),
            playerSettingsDataStore = PlayerSettingsDataStore(LeXiaFitRate.stores(stores) {
                LeXiaFitRate.opensZoomed(app, arguments["contentId"].orEmpty(), deviceLocalPlayerPreferences(app).aspectMode.first())
            }, profileManager, app),
            deviceLocalPlayerPreferences = deviceLocalPlayerPreferences(app),
            streamLinkCacheDataStore = single { StreamLinkCacheDataStore(stores, profileManager) },
            streamBadgeSettingsDataStore = badgeSettings,
            bingeGroupCacheDataStore = single { BingeGroupCacheDataStore(stores, profileManager) },
            layoutPreferenceDataStore = layout,
            episodeShufflePlayback = EpisodeShufflePlayback(
                EpisodeShuffleStore(stores, profileManager, layout),
                EpisodeShuffle(),
                watchProgress,
                watchedItems,
                profileManager
            ),
            watchedItemsPreferences = watchedItems,
            watchedSeriesStateHolder = single { WatchedSeriesStateHolder(stores, profileManager) },
            trackPreferenceDataStore = single { TrackPreferenceDataStore(stores, profileManager) },
            audioDelayRouteDataStore = single { AudioDelayRouteDataStore(stores, profileManager) },
            torrentService = TorrentService(),
            torrentSettings = single { TorrentSettings(app) },
            tmdbService = tmdbService,
            tmdbMetadataService = TmdbMetadataService(tmdbApi, Dispatchers.IO),
            tmdbSettingsDataStore = single { TmdbSettingsDataStore(stores, profileManager) },
            mdbListRepository = MDBListRepository(),
            mdbListSettingsDataStore = single { MDBListSettingsDataStore(stores, profileManager) },
            trailerPlayerPool = TrailerPlayerPool(),
            trailerService = TrailerService(),
            trailerSettingsDataStore = single { TrailerSettingsDataStore(app, stores, profileManager) },
            traktRelatedService = TraktRelatedService(),
            traktAuthDataStore = TraktAuthDataStore(),
            traktSettingsDataStore = single { TraktSettingsDataStore(stores, profileManager) },
            simklRelatedService = SimklRelatedService(),
            simklAuthRepository = SimklAuthRepository(),
            directDebridResolver = DirectDebridResolver(),
            youTubeStreamResolver = YouTubeStreamResolver(InAppYouTubeExtractor()),
            directDebridStreamPreparer = DirectDebridStreamPreparer(),
            cloudLibraryRepository = CloudLibraryRepository(),
            cloudPlaybackProgressStore = CloudLibraryPlaybackProgressStore(app),
            cloudPlaybackSessionStore = CloudLibraryPlaybackSessionStore(app),
            streamBadgePresentation = StreamBadgePresentation(badgeSettings),
            playbackIssueReportRepository = PlaybackIssueReportRepository(
                playerRetrofit("https://localhost/").create(PlaybackIssueReportApi::class.java)
            ),
            externalPlaybackTracker = ExternalPlaybackTracker(),
            subtitleFileCache = SubtitleFileCache(app, addonClient(app)),
            tvRecommendationManager = TvRecommendationManager(),
            serverPlayback = ServerPlayback(),
            serverStreams = serverStreams,
            partyRepository = PartyRepository(),
            profileManager = profileManager,
            savedStateHandle = SavedStateHandle(arguments)
        )
        val player = model.controller
        watchProgress.credits = { LeXiaCredits.startMs(player.skipIntervals, it) }
        watchProgress.ended = { p, over ->
            // Not for the episode before, when the next one already plays.
            if (p.season == player.currentSeason && p.episode == player.currentEpisode) player.hasMarkedCurrentEpisodeCompleted = over
        }
        return model
    }

    /** Nuvio's plugin screen asks before switching on such a scraper (PluginSafety is internal to this module). */
    fun isVideoEasyScraper(id: String, name: String, filename: String): Boolean =
        com.nuvio.tv.core.plugin.PluginSafety.isVideoEasyScraper(id, name, filename)

    /** What Nuvio's navigation hands a screen as route arguments: here, the opening activity's text extras. */
    private fun navigationArguments(context: Context): Map<String, String?> {
        val extras = (context as? Activity)?.intent?.extras ?: return emptyMap()
        return extras.keySet().associateWith { key -> extras.getString(key) }
    }

    fun viewModelFactory(context: Context): ViewModelProvider.Factory {
        val app = context.applicationContext
        return object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>, extras: CreationExtras): T = when (modelClass) {
                else -> throw IllegalArgumentException("No Nuvio view model for ${modelClass.name}")
            } as T
        }
    }
}
