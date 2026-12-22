// LeXia: not Nuvio code. Asks a source for its first byte before the player is opened.
package com.nuvio.tv

import com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import androidx.media3.common.MimeTypes
import okhttp3.Call
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLException

/**
 * Whether [url] gives video (not a web page), asked over the player's own connections, so a source
 * the player can open is not taken for a dead one: http ↔ https redirects are followed as it does.
 *
 * Every redirect step is walked here, one request each, because the headers are decided anew on
 * each: the provider's headers go to the provider's own site only ([LeXiaPlaybackSecurity.sameSite],
 * never from https down to http). Once the chain left that site, every later step gets only
 * the harmless ones ([LeXiaPlaybackSecurity.isHarmless]), even back on the first site: the step back was another site's choice.
 *
 * [stepMs] bounds each connection and wait, [totalMs] the whole chain. One use: [answers] once,
 * off the main thread; [cancel] ends it from any thread. [dns] is for tests.
 */
class LeXiaSourceProbe(
    url: String,
    headers: Map<String, String>,
    private val stepMs: Long,
    private val totalMs: Long,
    private val dns: Dns? = null
) {
    /**
     * The address and headers as the player itself cleans them before it opens a source: a name and
     * password in the address become its sign-in header, what no header can carry is mended or left out.
     */
    private val source by lazy { PlayerMediaSourceFactory.normalizePlaybackRequest(url, headers) }

    /** A list (HLS, DASH), by its address: the player reads it another way than a film. */
    private val list by lazy {
        val kind = PlayerMediaSourceFactory.inferMimeType(source.url, null, null)
        kind == MimeTypes.APPLICATION_M3U8 || kind == MimeTypes.APPLICATION_MPD
    }

    /** The chain was on https: from then on no cookie goes over http. */
    @Volatile private var wasSecure = false

    /**
     * Cookies as the player keeps them for a film (for a list it keeps none): back to the very server
     * that gave them, those it already has included. New ones stay here, asking leaves nothing behind.
     */
    private val cookies = object : CookieJar {
        private val own = LinkedHashMap<Pair<String, String>, Cookie>()

        override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) = synchronized(own) {
            cookies.forEach { own[url.host to it.name] = it }
        }

        override fun loadForRequest(url: HttpUrl): List<Cookie> {
            if (list || wasSecure && !url.isHttps) return emptyList()
            val mine = synchronized(own) { own.filterKeys { it.first == url.host }.values.toList() }
            val kept = NuvioApplication.extensionCookieJar.loadForRequest(url).filter { k -> mine.none { it.name == k.name } }
            return (kept + mine).filter { (url.isHttps || !it.secure) && it.expiresAt > System.currentTimeMillis() }
        }
    }

    private val lock = Any()
    private var cancelled = false
    private var current: Call? = null

    /** The wait is over: the request under way is dropped and [answers] gives false. */
    fun cancel() {
        val call = synchronized(lock) {
            cancelled = true
            current
        }
        call?.cancel()
    }

    /** False too when it does not answer in time, the line fails, or it was cancelled. */
    fun answers(): Boolean = try {
        walk()
    } catch (_: Throwable) {
        false
    }

    private fun walk(): Boolean {
        val end = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(totalMs)
        val first = source.url.toHttpUrlOrNull() ?: return false
        var at: HttpUrl = first
        var before = first
        var home = true
        repeat(MAX_STEPS) {
            home = home && !LeXiaPlaybackSecurity.leaves(first, before, at)
            before = at
            wasSecure = wasSecure || at.isHttps
            var next: HttpUrl? = null
            open(at, headersFor(home), end, first.isHttps).use { response ->
                if (response.code !in REDIRECTS) {
                    return response.isSuccessful && (
                        !response.header("Content-Type").orEmpty().trim().startsWith("text/html", ignoreCase = true) ||
                            startsAsVideo(response))
                }
                // Null for an address that is not http(s): the player could not follow it either.
                next = response.header("Location")?.let { at.resolve(it) }
            }
            at = next ?: return false
        }
        return false
    }

    /**
     * Some sites call a film or a list a web page; the player looks at what is in it. So does this, by
     * the one byte that was asked for: a list ("#EXTM3U"), MP4 (its first box's length), MKV or TS.
     */
    private fun startsAsVideo(response: Response): Boolean =
        response.body?.byteStream()?.read() in setOf('#'.code, 0x00, 0x1A, 0x47)

    /** As in the player: all of them (a given Host too) on the provider's own site, elsewhere the harmless ones. */
    private fun headersFor(home: Boolean): Map<String, String> =
        if (home) source.headers else source.headers.filter { (key, value) -> LeXiaPlaybackSecurity.isHarmless(key, value) }

    private fun open(at: HttpUrl, headers: Map<String, String>, end: Long, secureStart: Boolean): Response {
        val request = Request.Builder().url(at).header("Range", "bytes=0-0").apply {
            headers.forEach { (k, v) -> header(k, v) }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
        }.build()
        return try {
            val answer = send(PlayerPlaybackNetworking.playbackHttpClient, request, end)
            if (secureStart && at.isHttps && wantsHttp2(answer.code)) http2(request, end)?.also { answer.close() } ?: answer else answer
        } catch (e: SSLException) {
            // A home server's self-made certificate, as in the player; never one on the internet.
            if (!LeXiaPlaybackSecurity.insecureTlsAllowed(at)) throw e
            send(PlayerPlaybackNetworking.trustAllPlaybackHttpClient, request, end)
        }
    }

    /** The refusals after which the player asks once more over HTTP/2 (PlayerPlaybackNetworking). */
    private fun wantsHttp2(code: Int) = code == 426 || code == 403 && list && source.headers.isNotEmpty()

    /** The same question over HTTP/2, within the same time; null when that is refused too. */
    private fun http2(request: Request, end: Long): Response? = try {
        send(PlayerPlaybackNetworking.playbackHttpClient, request, end, http2 = true)
            .let { if (it.isSuccessful || it.code in REDIRECTS) it else { it.close(); null } }
    } catch (_: java.io.IOException) {
        null
    }

    private fun send(player: OkHttpClient, request: Request, end: Long, http2: Boolean = false): Response {
        val left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
        if (left <= 0) throw java.io.InterruptedIOException("probe timeout")
        val client = player.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .cookieJar(cookies)
            .connectTimeout(minOf(stepMs, left), TimeUnit.MILLISECONDS)
            .readTimeout(minOf(stepMs, left), TimeUnit.MILLISECONDS)
            .callTimeout(left, TimeUnit.MILLISECONDS)
            .apply {
                // The player's retries that open a call of their own follow redirects by themselves
                // and are not reached by the time limit or [cancel]; the User-Agent one is a plain step.
                interceptors().removeAll { http2 || it !is PlayerPlaybackNetworking.UserAgentFallbackInterceptor }
                if (http2) protocols(listOf(Protocol.HTTP_2, Protocol.HTTP_1_1))
                dns?.let { dns(it) }
            }
            .build()
        val call = client.newCall(request)
        synchronized(lock) {
            if (cancelled) throw java.io.InterruptedIOException("probe cancelled")
            current = call
        }
        return call.execute()
    }

    companion object {
        private val REDIRECTS = setOf(300, 301, 302, 303, 307, 308)

        /** As many as OkHttp follows for the player. */
        private const val MAX_STEPS = 21
    }
}
