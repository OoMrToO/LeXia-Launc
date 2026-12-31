package com.nuvio.tv

import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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
 * - **Headers on redirects.** What a provider gives for its own site (Authorization, Cookie, keys,
 *   tokens and any header of its own) goes only there; a redirect to another site, or from https to
 *   http, gets the harmless ones (User-Agent, Referer, Origin…: [isHarmless]), so the video still
 *   opens, and nothing after it gets the others again.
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

    // --- Redirects, 22 Aralık ----------------------------------------------------------------------
    // Outside the provider's site only headers known to be harmless go along (a header with any other
    // name may be a key); and a request that has left does not get them again, wherever it goes next.

    private val HARMLESS = setOf(
        "user-agent", "referer", "origin", "accept", "accept-language", "accept-encoding", "accept-charset",
        "range", "if-range", "cache-control", "pragma", "connection", "keep-alive", "te", "dnt", "priority",
        "upgrade-insecure-requests", "x-requested-with", "icy-metadata", "content-type", "content-length", "transfer-encoding"
    )

    /** May this header go to a site that is not the provider's? A Referer with a name and password in it may not. */
    fun isHarmless(name: String, value: String): Boolean {
        val n = name.trim().lowercase()
        if (n !in HARMLESS && !n.startsWith("sec-") || isSensitiveHeader(n)) return false
        return n != "referer" && n != "origin" || '@' !in value.substringAfter("//").substringBefore('/')
    }

    /** On a request to an address a redirect led to, away from the provider's site (see [FilmGuard]). */
    private object Away

    private class Walk(var at: HttpUrl) { var left = false }

    /** Where each running request has been; an entry goes away with its request. */
    private val walks = java.util.WeakHashMap<okhttp3.Call, Walk>()

    /** Does the step from [from] to [to] leave the site of [original], or https? */
    internal fun leaves(original: HttpUrl, from: HttpUrl, to: HttpUrl) =
        !keepsCredentials(original, to) || (from.isHttps && !to.isHttps)

    /** Has this request left the provider's site (or https) on this step or on any before it? */
    private fun left(chain: Interceptor.Chain): Boolean {
        // The mark is on the running request: the call keeps the one from before the interceptors.
        if (chain.request().tag(Away::class.java) != null) return true
        val call = chain.call()
        val original = call.request()
        val hop = chain.request().url
        return synchronized(walks) {
            val walk = walks.getOrPut(call) { Walk(original.url) }
            if (leaves(original.url, walk.at, hop)) walk.left = true
            walk.at = hop
            walk.left
        }
    }

    /** May the later reads of a file at [original] ask the address a redirect led to directly, with all of [headers]? */
    fun mayGoStraight(original: String, end: String, headers: Map<String, String>): Boolean {
        val from = original.toHttpUrlOrNull() ?: return false
        val to = end.toHttpUrlOrNull() ?: return false
        return keepsCredentials(from, to) || headers.all { (name, value) -> isHarmless(name, value) }
    }

    private class AtHome(val home: HttpUrl, all: Map<String, String>) : Map<String, String> by all

    /** [headers] of the film at [url], for a reader that also asks what the film's list names: see [goingTo]. */
    fun atHome(url: String, headers: Map<String, String>): Map<String, String> =
        url.toHttpUrlOrNull()?.let { AtHome(it, headers) } ?: headers

    /** Those of [headers] that go to [url]: away from the film's own site only the harmless ones. */
    fun goingTo(url: String, headers: Map<String, String>): Map<String, String> {
        val home = (headers as? AtHome)?.home ?: return headers
        val to = url.toHttpUrlOrNull()
        return if (to != null && keepsCredentials(home, to)) headers else headers.filter { (name, value) -> isHarmless(name, value) }
    }

    /** Those of the client's own [headers] that go on this step of the request. */
    fun headersForHop(headers: Map<String, String>, chain: Interceptor.Chain): Map<String, String> =
        if (left(chain)) headers.filter { (name, value) -> isHarmless(name, value) }
            .also { LeXiaWithheld.hold(chain.call(), headers.keys - it.keys) } else headers

    /**
     * A network interceptor (it sees every redirect step): once the request has left the first
     * address's site, every header it was given is taken off, except the harmless ones. A header
     * with another value than the first request's (a cookie the cookie jar keeps for that site) is
     * that site's own and stays.
     */
    val headerGuard = Interceptor { chain ->
        val request = chain.request()
        if (!left(chain)) return@Interceptor chain.proceed(request).also { LeXiaWithheld.answered(chain.call(), request, it, left = false) }
        val given = chain.call().request().headers
        val next = request.newBuilder()
        for (name in request.headers.names()) {
            val now = request.headers.values(name)
            if (now != given.values(name) || now.all { isHarmless(name, it) }) continue
            if (name.equals("Host", ignoreCase = true)) next.header("Host", hostHeader(request.url)) else next.removeHeader(name)
        }
        val sent = next.build()
        chain.proceed(sent).also { LeXiaWithheld.answered(chain.call(), sent, it, left = true) }
    }

    private fun hostHeader(url: HttpUrl): String {
        val host = if (':' in url.host) "[${url.host}]" else url.host
        return if (url.port == HttpUrl.defaultPort(url.scheme)) host else "$host:${url.port}"
    }

    /**
     * The later requests of the same film. The player asks the address a redirect led to directly (the
     * pieces of a film, of an HLS list), a new request that has left nowhere by itself: it is marked
     * [Away] here, and the guards above treat it as the redirect it continues. With [home] (the film's
     * own address), every other site counts as such; without it only the places a redirect of this
     * client led to, so another site the provider's own list names is asked as before.
     */
    private class FilmGuard(private val home: HttpUrl?) : Interceptor {
        private val led: MutableSet<String> = if (home != null) ledFrom else java.util.Collections.synchronizedSet(HashSet())

        /** The film this client is for, only for the explanation ([LeXiaWithheld]): its first address. */
        @Volatile private var film: LeXiaWithheld.Film? = home?.let { LeXiaWithheld.Film(it) }

        private fun page(url: HttpUrl) = "${home ?: ""} $url"
        private fun site(url: HttpUrl) = "${home ?: ""} ${url.scheme}://${runCatching { url.topPrivateDomain() }.getOrNull() ?: url.host}"

        override fun intercept(chain: Interceptor.Chain): okhttp3.Response {
            val asked = chain.request()
            if (asked.tag(Away::class.java) != null) return chain.proceed(asked)
            val request = asked.newBuilder().tag(LeXiaWithheld.Film::class.java, film ?: LeXiaWithheld.Film(asked.url).also { film = it }).build()
            val away = home != null && !keepsCredentials(home, request.url) || page(request.url) in led || site(request.url) in led
            if (away) return chain.proceed(request.newBuilder().tag(Away::class.java, Away).build())
            val response = chain.proceed(request)
            val end = response.request.url
            // Never the first address itself: it is the provider's own.
            if (end != request.url && response.leftHome(request.url)) {
                led += if (keepsCredentials(request.url, end)) page(end) else site(end)
            }
            return response
        }
    }

    private fun okhttp3.Response.leftHome(original: HttpUrl): Boolean {
        val way = generateSequence(this) { it.priorResponse }.map { it.request.url }.toList().asReversed()
        return way.any { !keepsCredentials(original, it) } || way.zipWithNext().any { (a, b) -> leaves(original, a, b) }
    }

    /** For the readers that keep a film's end address from one opening to the next; the oldest go first. */
    private val ledFrom: MutableSet<String> = java.util.Collections.synchronizedSet(
        java.util.Collections.newSetFromMap(object : LinkedHashMap<String, Boolean>() {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Boolean>?) = size > 256
        })
    )

    /** First on [builder], a client made for one film. */
    fun guardFilm(builder: OkHttpClient.Builder) {
        builder.interceptors().add(0, FilmGuard(null))
    }

    /** [client] for the film at [url] alone: its headers go to that address's site and nowhere else. */
    fun homeOnly(client: OkHttpClient, url: String): OkHttpClient {
        val home = url.toHttpUrlOrNull() ?: return client
        // Outermost, so it counts a piece until the player has read it ([LeXiaLineLimit]).
        return client.newBuilder().apply {
            interceptors().add(0, FilmGuard(home))
            interceptors().add(0, LeXiaLineLimit())
        }.build()
    }

    /** Where a film really opens, and the headers that may go there. */
    data class Opened(val url: String, val headers: Map<String, String>)

    private val opened = java.util.Collections.synchronizedMap(object : LinkedHashMap<Opened, Opened>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Opened, Opened>?) = size > 8
    })

    /**
     * For a reader that follows redirects by itself and takes every header along (the other engine, the
     * system's own reader): the way is walked here first, with the player's client. A film that stays on
     * its site, or has only harmless headers, is given as it is; one that leaves is given as its end
     * address without the rest. When the way cannot be walked, the headers stay here. Not for the main thread.
     */
    fun walk(url: String, headers: Map<String, String>): Opened {
        val asked = Opened(url, headers)
        val address = url.toHttpUrlOrNull()
        if (address == null || headers.all { (name, value) -> isHarmless(name, value) }) return asked
        val harmless = headers.filter { (name, value) -> isHarmless(name, value) }
        val result = try {
            val client = httpClient(headers).newBuilder().callTimeout(10, java.util.concurrent.TimeUnit.SECONDS).build()
            val request = okhttp3.Request.Builder().url(address).header("Range", "bytes=0-0")
                .apply { if (headers.keys.none { it.equals("User-Agent", true) }) header("User-Agent", com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory.DEFAULT_USER_AGENT) }
                .build()
            client.newCall(request).execute().use {
                if (it.leftHome(address)) Opened(it.request.url.toString(), harmless) else asked
            }
        } catch (_: Exception) {
            Opened(url, harmless)
        }
        opened[asked] = result
        return result
    }

    /** What [walk] found for this film; never walked: without the headers that may be a key. */
    fun walked(url: String, headers: Map<String, String>): Opened =
        opened[Opened(url, headers)] ?: Opened(url, if (url.toHttpUrlOrNull() == null) headers else headers.filter { (n, v) -> isHarmless(n, v) })

    /** The same for the system's reader, which is also told (Android's own switch) not to follow a redirect to another site. */
    fun forSystemReader(url: String, headers: Map<String, String>): Opened {
        val film = walk(url, headers)
        if (film.headers.all { (name, value) -> isHarmless(name, value) }) return film
        return film.copy(headers = film.headers + ("android-allow-cross-domain-redirect" to "false"))
    }

    /** The player's own client with [headers] (tests and LeXia's test reads use it). */
    fun httpClient(headers: Map<String, String> = emptyMap()): OkHttpClient =
        PlayerPlaybackNetworking.createHttpClient(headers)

    /** The player's own HTTP reader with [headers], as the video and HLS use it (tests use it). */
    @UnstableApi
    fun httpDataSourceFactory(headers: Map<String, String> = emptyMap()): DataSource.Factory =
        PlayerPlaybackNetworking.createHttpDataSourceFactory(headers)
}
