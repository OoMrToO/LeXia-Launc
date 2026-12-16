package com.nuvio.tv

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import okhttp3.HttpUrl
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import javax.net.ssl.HostnameVerifier
import javax.net.ssl.SSLException

/**
 * LeXia: not Nuvio code. The player's connection rules (16 Aralık), used by Nuvio's
 * PlayerPlaybackNetworking through its "LeXia:" lines:
 *
 * - **Certificates.** A video server whose certificate cannot be checked is still opened when it is
 *   on the home network (a NAS, Plex, Jellyfin with a self-made certificate: [isLocalHost]); a server
 *   on the internet is not: its connection may be listened to or changed on the way.
 * - **Headers on redirects.** A provider's login headers (Authorization, Cookie, keys and tokens:
 *   [isSensitiveHeader]) go only to the provider's own site; a redirect to another site, or from
 *   https to http, gets the rest (User-Agent, Referer, Origin…), so the video still opens.
 *
 * Every request of the player (the video, HLS playlists and pieces, subtitles, test reads) passes
 * through the same client, so the same rules hold for all of them.
 */
object LeXiaPlaybackSecurity {

    /**
     * A server on the home network or this TV, by its written address alone (no lookup): localhost,
     * private and link-local IPv4/IPv6, 100.64/10 (Tailscale and carrier networks), and names that
     * only a home network answers (one word, .local, .lan, .home, .home.arpa, .internal).
     */
    fun isLocalHost(rawHost: String?): Boolean {
        val host = rawHost.orEmpty().trim().trim('[', ']').trimEnd('.').lowercase()
        if (host.isEmpty()) return false
        if (host == "localhost" || host.endsWith(".localhost")) return true
        ipv4(host)?.let { (a, b) ->
            return a == 127 || a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) ||
                (a == 169 && b == 254) || (a == 100 && b in 64..127)
        }
        if (':' in host) {
            val h = host.substringBefore('%')
            if (h == "::1") return true
            if (h.startsWith("::ffff:")) return isLocalHost(h.removePrefix("::ffff:"))
            val first = h.substringBefore(':').toIntOrNull(16) ?: return false
            return (first and 0xffc0) == 0xfe80 || (first and 0xfe00) == 0xfc00
        }
        if ('.' !in host) return true
        return LOCAL_SUFFIXES.any { host.endsWith(it) }
    }

    private val LOCAL_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal")

    private fun ipv4(host: String): Pair<Int, Int>? {
        val parts = host.split('.')
        if (parts.size != 4) return null
        val n = parts.map { p -> p.toIntOrNull()?.takeIf { p.isNotEmpty() && p.length <= 3 && it in 0..255 } ?: return null }
        return n[0] to n[1]
    }

    /** May a certificate that could not be checked be accepted for [url]? Only on the home network. */
    fun insecureTlsAllowed(url: HttpUrl): Boolean = url.isHttps && isLocalHost(url.host)

    /**
     * For the client that accepts any certificate: the name is not checked on the home network
     * (a self-made certificate rarely carries it), and every other server is refused, so a redirect
     * from a home server to the internet cannot fall back to an unchecked connection.
     */
    val localOnlyHostnameVerifier = HostnameVerifier { host, _ -> isLocalHost(host) }

    /**
     * An application interceptor: when the checked connection fails on its certificate, a home
     * server is tried again with [fallback] (it accepts any certificate); anything else fails.
     */
    fun tlsFallback(fallback: () -> OkHttpClient) = Interceptor { chain ->
        val request = chain.request()
        try {
            chain.proceed(request)
        } catch (e: SSLException) {
            if (!insecureTlsAllowed(request.url)) throw e
            fallback().newCall(request).execute()
        }
    }

    /** Login headers: they are sent only to the site they belong to. */
    fun isSensitiveHeader(name: String): Boolean {
        val n = name.trim().lowercase()
        if (n in SENSITIVE_NAMES) return true
        return SENSITIVE_PARTS.any { it in n }
    }

    private val SENSITIVE_NAMES = setOf("authorization", "proxy-authorization", "cookie", "x-api-key")
    private val SENSITIVE_PARTS = listOf("auth", "token", "secret", "session", "passw", "cookie", "apikey", "api-key", "api_key")

    /**
     * The same site: the same host, or the same registered domain (api.example.com and
     * cdn.example.com), from the public suffix list. Addresses written as numbers must match.
     */
    fun sameSite(a: HttpUrl, b: HttpUrl): Boolean {
        if (a.host == b.host) return true
        val da = runCatching { a.topPrivateDomain() }.getOrNull() ?: return false
        val db = runCatching { b.topPrivateDomain() }.getOrNull() ?: return false
        return da == db
    }

    /** May [hop] get the login headers given for [original]? Same site and no https → http step. */
    fun keepsCredentials(original: HttpUrl, hop: HttpUrl): Boolean =
        sameSite(original, hop) && !(original.isHttps && !hop.isHttps)

    /** The headers to put on [hop] of a request first sent to [original]. */
    fun headersForHop(headers: Map<String, String>, original: HttpUrl, hop: HttpUrl): Map<String, String> =
        if (keepsCredentials(original, hop)) headers else headers.filterKeys { !isSensitiveHeader(it) }

    /**
     * A network interceptor (it sees every redirect step): on a step outside the first address's
     * site, the login headers the request was given are taken off. A header with another value
     * than the first request's (a cookie the cookie jar keeps for that site) is that site's own
     * and stays.
     */
    val headerGuard = Interceptor { chain ->
        val request = chain.request()
        val original = chain.call().request()
        if (keepsCredentials(original.url, request.url)) return@Interceptor chain.proceed(request)
        var builder: okhttp3.Request.Builder? = null
        for (name in request.headers.names()) {
            if (!isSensitiveHeader(name)) continue
            val given = original.headers.values(name)
            val now = request.headers.values(name)
            if (given.isNotEmpty() && given == now) {
                builder = (builder ?: request.newBuilder()).removeHeader(name)
            }
        }
        chain.proceed(builder?.build() ?: request)
    }

    /** The player's own client with [headers] (tests and LeXia's test reads use it). */
    fun httpClient(headers: Map<String, String> = emptyMap()): OkHttpClient =
        PlayerPlaybackNetworking.createHttpClient(headers)

    /** The player's own HTTP reader with [headers], as the video and HLS use it (tests use it). */
    @UnstableApi
    fun httpDataSourceFactory(headers: Map<String, String> = emptyMap()): DataSource.Factory =
        PlayerPlaybackNetworking.createHttpDataSourceFactory(headers)
}
