package com.nuvio.tv

import com.dokar.quickjs.QuickJs
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Interceptor
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.asResponseBody
import okio.Buffer
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import java.net.InetAddress
import java.util.Collections

/**
 * LeXia: not Nuvio code. What a provider's own code may take of the TV (29 Aralık). It is JavaScript of other
 * people, downloaded and renewed every day; used by Nuvio's PluginRuntime and PluginManager through their "LeXia:" lines:
 *
 * - **Time and memory.** withTimeout alone cannot stop a script that never lets go (`while (true) {}`): its thread
 *   stayed busy for ever, one of the ten places for providers with it. The engine now stops itself ([limit]).
 * - **The home network.** A provider asks sites on the internet. The router, a disk or another device at home does not
 *   answer it ([awayFromHome]), unless the viewer wrote that device's address into the provider's settings.
 * - **Size.** A repository's list or code past [MAX_BYTES] is not taken into memory, whatever length it said ([sized]).
 */
object LeXiaPluginGuard {
    /** As the runtime's own time for one provider (PLUGIN_TIMEOUT_MS); tests make it short. */
    @Volatile internal var longestMs = LONGEST_MS
    private const val LONGEST_MS = 60_000L
    /** Far over what a provider needs (it is given at most 1 MB of each page it asks for). */
    private const val MEMORY = 128L * 1024 * 1024
    /** As the manager's own limit for a provider's code (MAX_RESPONSE_SIZE), which it asked of the server alone. */
    private const val MAX_BYTES = 5L * 1024 * 1024

    /** Servers at home the viewer gave to a provider in its settings, by name. */
    private val given: MutableSet<String> = Collections.newSetFromMap(java.util.concurrent.ConcurrentHashMap())

    /** Before a provider's code runs in [engine]; [settings]: what the viewer wrote for it. */
    fun limit(engine: QuickJs, settings: Map<String, Any>) {
        engine.evaluationTimeoutMillis = longestMs
        engine.memoryLimit = MEMORY
        homeFrom(settings)
    }

    internal fun homeFrom(settings: Map<String, Any>) {
        for (v in settings.values) {
            val text = (v as? String)?.trim().orEmpty()
            if (text.isEmpty()) continue
            // "http://192.168.1.5:8080/x" as well as "192.168.1.5:8080".
            (text.toHttpUrlOrNull() ?: "http://$text".toHttpUrlOrNull())?.let { given.add(it.host) }
        }
    }

    internal fun forget() {
        given.clear()
        longestMs = LONGEST_MS
    }

    /** This TV or a device on its own network. */
    internal fun isHome(address: InetAddress): Boolean =
        address.isAnyLocalAddress || address.isLoopbackAddress || address.isSiteLocalAddress || address.isLinkLocalAddress ||
            LeXiaPlaybackSecurity.isLocalHost(address.hostAddress)

    /**
     * A network interceptor: every request, one it was redirected to as well, by the address really connected to
     * (a name on the internet may point into the home). Nothing has been sent by then.
     */
    val awayFromHome = Interceptor { chain ->
        val there = chain.connection()?.route()?.socketAddress?.address
        if (there != null && isHome(there) && chain.request().url.host !in given) throw IOException("home network")
        chain.proceed(chain.request())
    }

    /** An application interceptor: the answer as it is read, unpacked, up to [MAX_BYTES]. */
    val sized = sized(MAX_BYTES)

    /** For add-ons and subtitles, far over their longest (every episode of a long series is a few megabytes). */
    val sizedLong = sized(16L * 1024 * 1024)

    fun sized(max: Long) = Interceptor { chain ->
        val response = chain.proceed(chain.request())
        val body = response.body
        // (HEAD only says a length, and is asked for it.)
        if (body == null || chain.request().method == "HEAD") response
        else response.newBuilder().body(capped(body, max)).build()
    }

    /** [input] whole, up to [MAX_BYTES], for what is read without OkHttp. */
    fun text(input: java.io.InputStream): String {
        val out = java.io.ByteArrayOutputStream()
        val part = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(part)
            if (n < 0) return out.toString("UTF-8")
            out.write(part, 0, n)
            if (out.size() > MAX_BYTES) throw IOException("answer too large")
        }
    }

    private fun capped(body: ResponseBody, max: Long): ResponseBody =
        object : ForwardingSource(body.source()) {
            private var got = 0L
            override fun read(sink: Buffer, byteCount: Long): Long {
                val n = super.read(sink, byteCount)
                if (n > 0) got += n
                if (got > max) throw IOException("answer too large")
                return n
            }
        }.buffer().asResponseBody(body.contentType(), body.contentLength())
}
