package tv.lexia.launcher

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * How the player asks video hosts for a film, as NuvioTV's player does
 * (PlayerPlaybackNetworking.createHttpDataSourceFactory and PlayerMediaSourceFactory):
 * a browser User-Agent unless the source names its own, the source's headers on every request
 * (redirects and HLS segments included), IPv4 first, HTTP/1.1. Hosts that scrapers find answer
 * an unknown player ("ExoPlayerLib") with 403 or 429.
 */
@UnstableApi
internal object PlaybackHttp {

    /** NuvioTV's PlayerMediaSourceFactory.DEFAULT_USER_AGENT. */
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 13; Android TV) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .dispatcher(okhttp3.Dispatcher().apply {
                maxRequests = 64
                maxRequestsPerHost = 32
            })
            .dns(com.nuvio.tv.LeXiaDns)
            .protocols(listOf(okhttp3.Protocol.HTTP_1_1))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    /** At most this many headers, each value at most this long (as the add-on reader keeps them). */
    private const val MAX_HEADERS = 24
    private const val MAX_VALUE = 2048

    /** Never sent over plain http after https; sign-in headers only to the source's own host. */
    private val PRIVATE = setOf("authorization", "proxy-authorization", "cookie")

    /**
     * Blank names and values and any Range header are dropped (Nuvio's sanitizeHeaders). So is a
     * name or value OkHttp refuses (a line break, a non-ASCII letter): OkHttp throws on such a
     * header, so the whole video failed to open instead of opening without that one header.
     */
    fun sanitize(headers: Map<String, String>): Map<String, String> =
        headers.mapNotNull { (rawKey, rawValue) ->
            val key = rawKey.trim()
            val value = rawValue.trim()
            if (key.isEmpty() || value.isEmpty() || key.equals("Range", ignoreCase = true)) null
            else if (value.length > MAX_VALUE || !validName(key) || !validValue(value)) null
            else key to value
        }.take(MAX_HEADERS).toMap()

    /** OkHttp's Headers.checkName: visible ASCII only. */
    internal fun validName(name: String): Boolean = name.length <= 256 && name.all { it in '\u0021'..'\u007e' && it != ':' }

    /** OkHttp's Headers.checkValue: tab or visible ASCII and space. */
    internal fun validValue(value: String): Boolean = value.all { it == '\t' || it in '\u0020'..'\u007e' }

    /**
     * Whether a source header goes with this request. Every request carries the source's headers
     * (redirects and HLS segments too, as Nuvio does), except that a sign-in header is not handed
     * to another host a redirect leads to (OkHttp's own rule, which the re-adding undid), and
     * neither it nor a cookie is sent in the clear after https.
     */
    internal fun sendsTo(name: String, original: okhttp3.HttpUrl, now: okhttp3.HttpUrl): Boolean {
        if (name.lowercase() !in PRIVATE) return true
        if (original.isHttps && !now.isHttps) return false
        return name.equals("cookie", ignoreCase = true) || original.host.equals(now.host, ignoreCase = true)
    }

    fun factory(headers: Map<String, String>): OkHttpDataSource.Factory {
        val clean = sanitize(headers)
        val withHeaders = if (clean.isEmpty()) client else client.newBuilder()
            .addNetworkInterceptor { chain ->
                val now = chain.request()
                val original = chain.call().request().url
                val next = now.newBuilder()
                clean.forEach { (key, value) ->
                    if (sendsTo(key, original, now.url)) next.header(key, value) else next.removeHeader(key)
                }
                chain.proceed(next.build())
            }
            .build()
        return OkHttpDataSource.Factory(withHeaders).apply {
            setDefaultRequestProperties(clean)
            if (clean.keys.none { it.equals("User-Agent", ignoreCase = true) }) setUserAgent(USER_AGENT)
        }
    }
}
