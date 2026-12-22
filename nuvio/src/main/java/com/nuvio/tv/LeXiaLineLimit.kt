package com.nuvio.tv

import okhttp3.Interceptor
import okhttp3.MediaType
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import java.io.IOException
import java.net.SocketException

/**
 * LeXia: not Nuvio code. A 4K film is fetched in more pieces at once ([LeXiaFourK.fitLines]); a few
 * sites refuse that many (403, 509, a dropped connection). A site that refuses one while more than
 * [CALM] are open gets at most [CALM] from then on, as every film had before: the player asks the
 * refused piece again by itself, and that request waits here until another one ends. 429 and 503 are
 * not looked at: the player slows down for them by itself.
 *
 * One for each film (its count starts at nothing); the sites that refused are kept until LeXia closes.
 */
class LeXiaLineLimit : Interceptor {
    private val lock = Object()
    private val open = HashMap<String, Int>()

    override fun intercept(chain: Interceptor.Chain): Response {
        val site = chain.request().url.let { "${it.host}:${it.port}" }
        val others = enter(site, chain)
        var handed = false
        try {
            val response = chain.proceed(chain.request())
            if (response.code in REFUSED && others >= CALM) limited += site
            val body = response.body ?: return response
            return response.newBuilder().body(Counted(body) { leave(site) }).build().also { handed = true }
        } catch (e: SocketException) {
            if (others >= CALM && !chain.call().isCanceled()) limited += site
            throw e
        } finally {
            if (!handed) leave(site)
        }
    }

    /** Waits for a place on a site that refused more; never longer than [WAIT_MS]. How many others are open. */
    private fun enter(site: String, chain: Interceptor.Chain): Int = synchronized(lock) {
        val until = System.nanoTime() + WAIT_MS * 1_000_000L
        while (site in limited && (open[site] ?: 0) >= CALM && System.nanoTime() < until) {
            if (chain.call().isCanceled()) throw IOException("Canceled")
            try {
                lock.wait(POLL_MS)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                throw java.io.InterruptedIOException("Canceled")
            }
        }
        val others = open[site] ?: 0
        open[site] = others + 1
        others
    }

    private fun leave(site: String) = synchronized(lock) {
        open[site] = ((open[site] ?: 1) - 1).coerceAtLeast(0)
        lock.notifyAll()
    }

    private class Counted(private val body: ResponseBody, private val closed: () -> Unit) : ResponseBody() {
        private val once = java.util.concurrent.atomic.AtomicBoolean(false)
        private val counted: BufferedSource = object : ForwardingSource(body.source()) {
            override fun read(sink: Buffer, byteCount: Long): Long = super.read(sink, byteCount)
            override fun close() {
                try {
                    super.close()
                } finally {
                    if (once.compareAndSet(false, true)) closed()
                }
            }
        }.buffer()

        override fun contentType(): MediaType? = body.contentType()
        override fun contentLength(): Long = body.contentLength()
        override fun source(): BufferedSource = counted
    }

    companion object {
        /** The pieces open at once with the player's usual two connections (one more than them). */
        const val CALM = 3
        private const val WAIT_MS = 8_000L
        private const val POLL_MS = 200L
        private val REFUSED = setOf(403, 509)
        private val limited: MutableSet<String> = java.util.concurrent.ConcurrentHashMap.newKeySet()

        /** Has [site] ("host:port") refused more than [CALM] at once? */
        fun isLimited(site: String): Boolean = site in limited
    }
}
