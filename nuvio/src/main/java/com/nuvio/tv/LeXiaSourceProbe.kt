// LeXia: not Nuvio code. Asks a source for its first byte before the player is opened.
package com.nuvio.tv

import com.nuvio.tv.ui.screens.player.PlayerMediaSourceFactory
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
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
 * [EVERYWHERE], even back on the first site: the step back was another site's choice.
 *
 * [stepMs] bounds each connection and wait, [totalMs] the whole chain. One use: [answers] once,
 * off the main thread; [cancel] ends it from any thread. [dns] is for tests.
 */
class LeXiaSourceProbe(
    private val url: String,
    headers: Map<String, String>,
    private val stepMs: Long,
    private val totalMs: Long,
    private val dns: Dns? = null
) {
    private val headers = headers.mapNotNull { (k, v) ->
        (k.trim() to v.trim()).takeIf { (key, value) ->
            key.isNotEmpty() && value.isNotEmpty() && !key.equals("Range", ignoreCase = true)
        }
    }.toMap()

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
        val first = url.toHttpUrlOrNull() ?: return false
        var at: HttpUrl = first
        var home = true
        repeat(MAX_STEPS) {
            home = home && LeXiaPlaybackSecurity.keepsCredentials(first, at)
            var next: HttpUrl? = null
            open(at, headersFor(first, at, home), end).use { response ->
                if (response.code !in REDIRECTS) {
                    return response.isSuccessful &&
                        !response.header("Content-Type").orEmpty().trim().startsWith("text/html", ignoreCase = true)
                }
                // Null for an address that is not http(s): the player could not follow it either.
                next = response.header("Location")?.let { at.resolve(it) }
            }
            at = next ?: return false
        }
        return false
    }

    private fun headersFor(first: HttpUrl, at: HttpUrl, home: Boolean): Map<String, String> = headers.filter { (key, value) ->
        when {
            // Names one server: wrong on any other, even of the same site.
            key.equals("Host", ignoreCase = true) -> home && at.host == first.host
            home -> true
            key.lowercase() !in EVERYWHERE -> false
            // An address with a user name and password in it stays home as well.
            else -> value.toHttpUrlOrNull()?.let { it.username.isEmpty() && it.password.isEmpty() } ?: true
        }
    }

    private fun open(at: HttpUrl, headers: Map<String, String>, end: Long): Response {
        val request = Request.Builder().url(at).header("Range", "bytes=0-0").apply {
            headers.forEach { (k, v) -> header(k, v) }
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                header("User-Agent", PlayerMediaSourceFactory.DEFAULT_USER_AGENT)
            }
        }.build()
        return try {
            send(PlayerPlaybackNetworking.playbackHttpClient, request, end)
        } catch (e: SSLException) {
            // A home server's self-made certificate, as in the player; never one on the internet.
            if (!LeXiaPlaybackSecurity.insecureTlsAllowed(at)) throw e
            send(PlayerPlaybackNetworking.trustAllPlaybackHttpClient, request, end)
        }
    }

    private fun send(player: OkHttpClient, request: Request, end: Long): Response {
        val left = TimeUnit.NANOSECONDS.toMillis(end - System.nanoTime())
        if (left <= 0) throw java.io.InterruptedIOException("probe timeout")
        val client = player.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .connectTimeout(minOf(stepMs, left), TimeUnit.MILLISECONDS)
            .readTimeout(minOf(stepMs, left), TimeUnit.MILLISECONDS)
            .callTimeout(left, TimeUnit.MILLISECONDS)
            .apply {
                // The player's retries that open a call of their own follow redirects by themselves
                // and are not reached by the time limit or [cancel]; the User-Agent one is a plain step.
                interceptors().removeAll { it !is PlayerPlaybackNetworking.UserAgentFallbackInterceptor }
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
        /** What any site may see (lower case): how the video is asked for, not who asks. */
        val EVERYWHERE = setOf("user-agent", "referer", "origin", "accept", "accept-language", "accept-encoding")

        private val REDIRECTS = setOf(300, 301, 302, 303, 307, 308)

        /** As many as OkHttp follows for the player. */
        private const val MAX_STEPS = 21
    }
}
