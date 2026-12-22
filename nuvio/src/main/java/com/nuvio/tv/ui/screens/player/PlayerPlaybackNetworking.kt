package com.nuvio.tv.ui.screens.player

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.nuvio.tv.core.network.IPv4FirstDns
import com.nuvio.tv.core.network.PlaybackSocketFactory
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.util.Collections
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.HttpsURLConnection
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLException
import javax.net.ssl.TrustManager
import javax.net.ssl.X509TrustManager

internal object PlayerPlaybackNetworking {
    private const val LOOPBACK_READ_TIMEOUT_SECONDS = 65L

    // Nuvio upstream 64bd09ada (+ later host memory): a source that refuses a browser User-Agent
    // with 428/403 is asked again with a player one.
    internal const val FALLBACK_USER_AGENT = "NuvioPlayer/1.0"
    internal val UA_REJECTION_CODES = setOf(428, 403)
    private const val FALLBACK_UA_HOSTS_MAX = 64

    /**
     * Hosts that rejected a browser (Mozilla) User-Agent with 428/403 and accepted
     * [FALLBACK_USER_AGENT]. Kept in memory only (never persisted) so later range/segment
     * requests skip the failing browser-UA attempt. Bounded in size.
     */
    private val fallbackUaHosts: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())

    private object FallbackUserAgentTag

    internal val userAgentFallbackInterceptor: Interceptor = UserAgentFallbackInterceptor()

    internal fun isBrowserUserAgent(userAgent: String?): Boolean =
        userAgent?.trim()?.startsWith("Mozilla/", ignoreCase = true) == true

    private fun rememberFallbackUserAgentHostName(host: String) {
        if (host == "localhost" || host == "127.0.0.1" || host == "::1" || host == "[::1]") return
        if (fallbackUaHosts.size >= FALLBACK_UA_HOSTS_MAX) fallbackUaHosts.clear()
        fallbackUaHosts.add(host)
    }

    internal fun clearFallbackUserAgentHostsForTest() {
        fallbackUaHosts.clear()
    }

    private fun withFallbackUserAgent(request: Request): Request =
        request.newBuilder()
            .header("User-Agent", FALLBACK_USER_AGENT)
            .tag(FallbackUserAgentTag::class.java, FallbackUserAgentTag)
            .build()

    internal class UserAgentFallbackInterceptor : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            val initialUa = request.header("User-Agent")
            val initialHost = request.url.host.lowercase(Locale.ROOT)
            if (isBrowserUserAgent(initialUa) && initialHost in fallbackUaHosts) {
                val cachedResponse = chain.proceed(withFallbackUserAgent(request))
                if (cachedResponse.code !in UA_REJECTION_CODES) {
                    return cachedResponse
                }
                fallbackUaHosts.remove(initialHost)
                cachedResponse.close()
                return chain.proceed(request)
            }

            val response = chain.proceed(request)
            val sentUa = initialUa ?: response.networkResponse?.request?.header("User-Agent")
            if (response.code !in UA_REJECTION_CODES || !isBrowserUserAgent(sentUa)) {
                return response
            }

            val rejectedHost = response.request.url.host.lowercase(Locale.ROOT)
            response.close()
            val retry = chain.proceed(withFallbackUserAgent(request))
            if (retry.isSuccessful) {
                rememberFallbackUserAgentHostName(rejectedHost)
            }
            return retry
        }
    }

    private val trustAllManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    // LeXia: names unchecked only on the home network; servers on the internet are refused here.
    private val playbackHostnameVerifier: HostnameVerifier = com.nuvio.tv.LeXiaPlaybackSecurity.localOnlyHostnameVerifier

    private val sslContext: SSLContext by lazy {
        SSLContext.getInstance("TLS").apply {
            init(null, arrayOf<TrustManager>(trustAllManager), SecureRandom())
        }
    }

    /**
     * Fallback OkHttpClient equipped with trust-all SSL configuration for self-signed
     * or untrusted local media servers (e.g. self-signed WebDAV / Plex / Jellyfin).
     */
    internal val trustAllPlaybackHttpClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        }
        OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(IPv4FirstDns())
            .socketFactory(PlaybackSocketFactory)
            .eventListenerFactory(PlaybackConnectionEvents)
            .sslSocketFactory(sslContext.socketFactory, trustAllManager)
            .hostnameVerifier(playbackHostnameVerifier)
            .addNetworkInterceptor(com.nuvio.tv.LeXiaPlaybackSecurity.headerGuard) // LeXia: login headers stay on their site
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /**
     * Primary OkHttpClient using standard system SSL certificates and full SNI support.
     * Includes an automatic fallback to [trustAllPlaybackHttpClient] if an [SSLException]
     * occurs on self-signed local media servers.
     */
    internal val playbackHttpClient: OkHttpClient by lazy {
        val dispatcher = okhttp3.Dispatcher().apply {
            maxRequests = 64
            maxRequestsPerHost = 32
        }
        val http1Client = OkHttpClient.Builder()
            .dispatcher(dispatcher)
            .dns(IPv4FirstDns())
            .socketFactory(PlaybackSocketFactory)
            .eventListenerFactory(PlaybackConnectionEvents)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .addInterceptor(userAgentFallbackInterceptor)
            .addInterceptor { chain ->
                val request = chain.request()
                try {
                    chain.proceed(request)
                } catch (e: SSLException) {
                    if (!com.nuvio.tv.LeXiaPlaybackSecurity.insecureTlsAllowed(request.url)) throw e // LeXia: home servers only
                    // Fallback to trust-all client if standard system SSL fails (e.g. self-signed local server)
                    trustAllPlaybackHttpClient.newCall(request).execute()
                }
            }
            .addNetworkInterceptor(com.nuvio.tv.LeXiaPlaybackSecurity.headerGuard) // LeXia: login headers stay on their site
            .build()
        withHttp2Fallback(http1Client = http1Client, retryCodes = HTTP2_UPGRADE_ONLY_CODES)
    }

    // Nuvio upstream (6a6346ab5, 2cba17e43; 1.2.0-beta.9): HTTP/2 retry after 403/426.
    /**
     * Hosts that rejected an HTTP/1.1 request with 403 or 426 (Upgrade Required) but accepted
     * the same request over HTTP/2. Kept in memory only (never persisted) so later requests to
     * that host skip the failing HTTP/1.1 attempt. Bounded so it can never grow without limit.
     */
    private val http2Hosts: MutableSet<String> =
        Collections.newSetFromMap(ConcurrentHashMap<String, Boolean>())
    private const val HTTP2_HOSTS_MAX = 64
    private val HTTP2_UPGRADE_ONLY_CODES = setOf(426)
    private val HTTP2_PROXY_FALLBACK_CODES = setOf(403, 426)

    private object Http2DelegatedTag

    internal fun clearHttp2HostsForTest() {
        http2Hosts.clear()
    }

    /**
     * Playback stays on HTTP/1.1 by default. If an HTTPS request gets a protocol-upgrade refusal
     * (426 Upgrade Required on any playback client, or 403 on streams carrying addon proxyHeaders),
     * it is repeated once over HTTP/2 (ALPN, falling back to HTTP/1.1). A successful retry marks
     * the host so subsequent requests go straight to HTTP/2. Cleartext URLs never negotiate HTTP/2
     * and are left alone. If the retry also fails, the original response is returned unchanged.
     */
    private class Http2FallbackInterceptor(
        private val http2Client: OkHttpClient,
        private val retryCodes: Set<Int>
    ) : Interceptor {
        override fun intercept(chain: Interceptor.Chain): Response {
            val request = chain.request()
            if (request.tag(Http2DelegatedTag::class.java) != null) {
                return chain.proceed(request)
            }
            if (!request.url.isHttps) return chain.proceed(request)
            val host = request.url.host
            if (host in http2Hosts) return http2Client.newCall(request).execute()

            val forwarded = request.newBuilder()
                .tag(Http2DelegatedTag::class.java, Http2DelegatedTag)
                .build()
            val response = chain.proceed(forwarded)
            if (response.code !in retryCodes) return response

            val retry = try {
                http2Client.newCall(request).execute()
            } catch (e: IOException) {
                return response
            }
            return if (retry.isSuccessful) {
                if (http2Hosts.size >= HTTP2_HOSTS_MAX) http2Hosts.clear()
                http2Hosts.add(host)
                response.close()
                retry
            } else {
                retry.close()
                response
            }
        }
    }

    private fun withHttp2Fallback(
        http1Client: OkHttpClient,
        retryCodes: Set<Int>
    ): OkHttpClient {
        // Same client (same pool, dispatcher, SSL fallback and network interceptors, LeXia's
        // header guard included) but allowed to negotiate HTTP/2. It does not contain
        // Http2FallbackInterceptor, so it cannot loop.
        val http2Client = http1Client.newBuilder()
            .apply {
                // A User-Agent refusal cannot falsely mark a host as HTTP/2.
                interceptors().removeAll { it is UserAgentFallbackInterceptor || it is Http2FallbackInterceptor }
            }
            .protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
            .build()
        val builder = http1Client.newBuilder()
        val interceptor = Http2FallbackInterceptor(http2Client, retryCodes)
        val existingIndex = builder.interceptors().indexOfFirst { it is Http2FallbackInterceptor }
        if (existingIndex >= 0) {
            // The caller-scoped fallback runs first, so its http2Client (with proxyHeaders) owns
            // the retry; Http2DelegatedTag makes the inner one a no-op.
            builder.interceptors().add(existingIndex, interceptor)
        } else {
            builder.addInterceptor(interceptor)
        }
        return builder.build()
    }

    internal fun withHttp2On403Fallback(http1Client: OkHttpClient): OkHttpClient =
        withHttp2Fallback(http1Client, HTTP2_PROXY_FALLBACK_CODES)

    fun createHttpClient(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false
    ): OkHttpClient {
        val builder = playbackHttpClient.newBuilder()
        if (useLongReadTimeout) {
            builder.readTimeout(LOOPBACK_READ_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        }
        val proxyHeaders = defaultHeaders.filterKeys { key ->
            !key.equals("Range", ignoreCase = true)
        }
        if (proxyHeaders.isNotEmpty()) {
            builder.addNetworkInterceptor { chain ->
                val request = chain.request()
                val next = request.newBuilder()
                val usingFallbackUa = request.tag(FallbackUserAgentTag::class.java) != null
                for ((key, value) in com.nuvio.tv.LeXiaPlaybackSecurity.headersForHop(proxyHeaders, chain)) { // LeXia:
                    if (usingFallbackUa && key.equals("User-Agent", ignoreCase = true)) continue
                    next.header(key, value)
                }
                chain.proceed(next.build())
            }
            builder.addNetworkInterceptor(com.nuvio.tv.LeXiaPlaybackSecurity.headerGuard) // LeXia: after the headers above
            com.nuvio.tv.LeXiaPlaybackSecurity.guardFilm(builder) // LeXia: pieces asked where a redirect led
        }
        val http1Client = builder
            .let { NuvioExoPlayerPerformanceHelper.applyNetworkOptimizations(it) }
            .build()
        if (proxyHeaders.isEmpty()) return http1Client
        return withHttp2On403Fallback(http1Client)
    }

    @UnstableApi
    fun createHttpDataSourceFactory(
        defaultHeaders: Map<String, String> = emptyMap(),
        useLongReadTimeout: Boolean = false
    ): DataSource.Factory {
        val requestHeaders = defaultHeaders.mapNotNull { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty() || key.equals("Range", ignoreCase = true)) {
                null
            } else {
                key to value
            }
        }.toMap()
        val client = createHttpClient(requestHeaders, useLongReadTimeout)
        val httpFactory = OkHttpDataSource.Factory(client).apply {
            setDefaultRequestProperties(requestHeaders)
            if (requestHeaders.none { it.key.equals("User-Agent", ignoreCase = true) }) {
                setUserAgent(PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
        }
        return LoggingDataSourceFactory(httpFactory, "HTTP")
    }

    @UnstableApi
    fun createDataSourceFactory(
        context: android.content.Context,
        defaultHeaders: Map<String, String> = emptyMap()
    ): DataSource.Factory {
        return DefaultDataSource.Factory(context, createHttpDataSourceFactory(defaultHeaders))
    }

    fun openConnection(
        url: String,
        headers: Map<String, String>,
        method: String,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
        range: String? = null
    ): HttpURLConnection {
        return (URL(url).openConnection() as HttpURLConnection).apply {
            instanceFollowRedirects = true
            connectTimeout = connectTimeoutMs
            readTimeout = readTimeoutMs
            requestMethod = method
            setRequestProperty("User-Agent", headers["User-Agent"] ?: PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            headers.forEach { (key, value) ->
                if (key.equals("Range", ignoreCase = true)) return@forEach
                if (key.equals("User-Agent", ignoreCase = true)) return@forEach
                setRequestProperty(key, value)
            }
            range?.let { setRequestProperty("Range", it) }
        }
    }
}
