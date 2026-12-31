package tv.lexia.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.SystemClock
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

object Net {
    /** Where the film list, the settings and updates come from; the build fills it in. */
    val SITE: String = BuildConfig.SITE

    /** The first LeXia's site: Listem's backups are still kept there, so a code from the old app works. */
    const val OLD_SITE = "https://lexialauncher.pages.dev"

    /**
     * A copy of the same files on GitHub (a separate account, own branch), for TVs that cannot open
     * pages.dev: some TVs do not trust its certificate, some networks block it.
     */
    const val MIRROR = "https://raw.githubusercontent.com/exxsss/Lxialnch/qe46fjffumnk"

    /** When the site last failed to answer. For half an hour after, the copy is asked first, so a TV
     *  that cannot open the site does not wait for it on every check. */
    @Volatile private var siteFailedAt = 0L
    private const val SITE_RETRY_MS = 30 * 60 * 1000L

    /** Tests: these hosts instead of the real ones. */
    @Volatile internal var onlyHosts: List<String>? = null

    /** The site and the copy, the one more likely to answer first. */
    fun hosts(): List<String> = onlyHosts ?:
        if (siteFailedAt != 0L && System.currentTimeMillis() - siteFailedAt in 0 until SITE_RETRY_MS) listOf(MIRROR, SITE)
        else listOf(SITE, MIRROR)

    /** Remembers whether a host answered (only the site's failures change the order). */
    fun answered(host: String, ok: Boolean) {
        if (host == SITE) siteFailedAt = if (ok) 0L else System.currentTimeMillis()
    }

    /** An answer of [fresh]: the file's new [body], or none when the kept copy is still the newest. */
    internal class Fresh(val body: String?, val host: String, val tag: String?) {
        val same: Boolean get() = body == null
    }

    /**
     * [path] from the first host that answers, unless [kept] is already that file: the server is told
     * its tag and says "not changed" without sending it (the film list is over 1 MB, and every start
     * downloaded it whole). [whole]: the kept copy could be read; otherwise the file is asked for as
     * if there were none. Null: no host answered.
     */
    internal fun fresh(path: String, kept: File, whole: Boolean, from: List<String> = hosts()): Fresh? {
        for (h in from) {
            val r = ask(h + path, if (whole) tagOf(kept, h) else null)
            answered(h, r != null)
            if (r != null) return Fresh(r.data?.toString(Charsets.UTF_8), h, r.tag)
        }
        return null
    }

    private fun tagFile(kept: File) = File(kept.path + ".tag")

    /** Remembers which version [kept] is, once [f]'s body is written there (or found to be the same). */
    internal fun keepTag(kept: File, f: Fresh) {
        if (f.same) return
        try {
            if (f.tag.isNullOrBlank()) tagFile(kept).delete()
            else tagFile(kept).writeText(listOf(f.host, f.tag, stampOf(kept)).joinToString("\n"))
        } catch (e: Exception) {
        }
    }

    /** The kept tag, only for the same host and the very file it was kept for. */
    private fun tagOf(kept: File, host: String): String? {
        val t = try { tagFile(kept).takeIf { it.exists() }?.readText()?.split("\n") } catch (e: Exception) { null } ?: return null
        return if (t.size == 3 && t[0] == host && kept.exists() && t[2] == stampOf(kept)) t[1] else null
    }

    private fun stampOf(f: File) = "${f.length()}|${f.lastModified()}"

    /** Folder for pictures kept on disk, so the screen fills even before the internet is up. */
    @Volatile var diskCache: File? = null
    private const val DISK_LIMIT = 80L * 1024 * 1024
    private const val DISK_ROOMY = 200L * 1024 * 1024

    /** The picture folder's limit on a disk with [free] bytes left: more where there is plenty, so posters seen before are not downloaded again. */
    internal fun diskLimit(free: Long): Long = if (free > 1536L * 1024 * 1024) DISK_ROOMY else DISK_LIMIT

    /**
     * The body of [address], or null. A server that is busy for a moment (429, 502, 503, 504: TMDB's
     * rate limit, a proxy's hiccup) is asked once more after a short wait; no answer at all (offline)
     * is not, so an offline TV does not wait twice. An answer bigger than [MAX_BYTES] is refused before
     * it is read: a wrong address that serves a video must not fill the memory of a weak TV.
     */
    fun bytes(address: String): ByteArray? = ask(address, null)?.data

    /** A server's good answer; no [data] when it said the file with the given tag has not changed. */
    private class Reply(val data: ByteArray?, val tag: String?)

    /**
     * TMDB's pictures and lists: many small answers from one server. They come side by side over one connection that
     * stays open (HTTP/2); with a connection for each, a page of posters took twice as long (24 Aralık).
     */
    internal class Together(
        private val hosts: List<String> = listOf("https://image.tmdb.org/", "https://api.themoviedb.org/"),
        build: okhttp3.OkHttpClient.Builder.() -> Unit = {}
    ) {
        private val http by lazy {
            okhttp3.OkHttpClient.Builder()
                .dns(com.nuvio.tv.LeXiaDns)
                .connectTimeout(10, TimeUnit.SECONDS)
                .readTimeout(15, TimeUnit.SECONDS)
                .connectionPool(okhttp3.ConnectionPool(2, REST_MS, TimeUnit.MILLISECONDS))
                .apply(build).build()
        }
        private val usedAt = AtomicLong()

        /** A server that does not answer: how often in a row, and until when it is left alone. */
        private class Silent { val times = java.util.concurrent.atomic.AtomicInteger(); @Volatile var until = 0L }
        private val silent = ConcurrentHashMap<String, Silent>()
        private fun silentOf(address: String) = silent.getOrPut(address.substringAfter("://").substringBefore('/')) { Silent() }

        /** The internet is back: every server may be asked at once. */
        fun wake() = silent.clear()

        fun takes(address: String) = hosts.any { address.startsWith(it) }

        fun call(address: String): okhttp3.Response {
            // The pool's own clock stands still while the TV sleeps; the connection may be dead by then, and every
            // picture asked on it would wait for its time limit.
            val now = SystemClock.elapsedRealtime()
            if (now - usedAt.getAndSet(now) > REST_MS) http.connectionPool.evictAll()
            // A page of posters waited its ten seconds for each of them, one after another, and the screen stood
            // empty for minutes: after a few in a row the rest are told at once, and it is tried again soon.
            val host = silentOf(address)
            if (now < host.until) throw java.io.IOException("not answering")
            try {
                return http.newCall(okhttp3.Request.Builder().url(address).header("User-Agent", "LeXia").build()).execute()
                    .also { host.times.set(0); host.until = 0L }
            } catch (e: java.io.IOException) {
                // A page left in the middle stops its thread: that says nothing about the server.
                val stopped = e is java.io.InterruptedIOException && e !is java.net.SocketTimeoutException
                if (!stopped && host.times.incrementAndGet() >= SILENT_AFTER) host.until = SystemClock.elapsedRealtime() + SILENT_MS
                throw e
            }
        }

        companion object {
            private const val REST_MS = 4 * 60_000L
            internal const val SILENT_AFTER = 4
            internal const val SILENT_MS = 8_000L
        }
    }

    /** Tests put a server of their own in TMDB's place. */
    @Volatile internal var together = Together()

    /** [ask] for what [together] takes; the same rules. */
    private fun askTogether(address: String): Reply? {
        for (attempt in 0..1) {
            try {
                together.call(address).use { r ->
                    if (r.code == HttpURLConnection.HTTP_OK) {
                        val body = r.body ?: return null
                        if (body.contentLength() > MAX_BYTES) return null
                        return readCapped(body.byteStream())?.let { Reply(it, r.header("ETag")) }
                    }
                    if (attempt > 0 || r.code !in BUSY) return null
                }
                Thread.sleep(retryWaitMs)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                return null
            } catch (e: Exception) {
                return null
            }
        }
        return null
    }

    /** [bytes], telling the server the [tag] of the copy we have, if any. */
    private fun ask(address: String, tag: String?): Reply? {
        if (tag == null && together.takes(address)) return askTogether(address)
        for (attempt in 0..1) {
            val c = try { URL(address).openConnection() as HttpURLConnection } catch (e: Exception) { return null }
            try {
                c.connectTimeout = 10000
                c.readTimeout = 15000
                c.setRequestProperty("User-Agent", "LeXia")
                if (tag != null) c.setRequestProperty("If-None-Match", tag)
                val code = c.responseCode
                if (tag != null && code == HttpURLConnection.HTTP_NOT_MODIFIED) return Reply(null, tag)
                if (code == HttpURLConnection.HTTP_OK) {
                    if (c.contentLengthLong > MAX_BYTES) {
                        c.disconnect()
                        return null
                    }
                    // Read whole and closed: the connection goes back to the pool for the next ask.
                    val data = c.inputStream.use { readCapped(it) }
                    if (data == null) {
                        c.disconnect()
                        return null
                    }
                    return Reply(data, c.getHeaderField("ETag"))
                }
                // An error answer: its socket is let go now, not left open until collected.
                try { c.errorStream?.close() } catch (e: Exception) { }
                c.disconnect()
                if (attempt == 0 && code in BUSY) {
                    Thread.sleep(retryWaitMs)
                    continue
                }
                return null
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                c.disconnect()
                return null
            } catch (e: Exception) {
                c.disconnect()
                return null
            }
        }
        return null
    }

    /** Answers that mean "busy, ask again in a moment". */
    private val BUSY = setOf(429, 502, 503, 504)
    /** The wait before asking a busy server again; tests make it short. */
    @Volatile internal var retryWaitMs = 800L
    /** The largest answer read (an original TMDB picture is a few MB). */
    internal const val MAX_BYTES = 24L * 1024 * 1024

    /** Reads [input] whole; past [max] bytes it stops with an error (a server's endless answer cannot fill the memory). */
    fun readCapped(input: java.io.InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > max) throw java.io.IOException("answer too large")
        }
    }

    /** Reads [input] whole, or null once it passes [MAX_BYTES] (a server that did not say its length). */
    private fun readCapped(input: java.io.InputStream): ByteArray? {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(16 * 1024)
        while (true) {
            val n = input.read(buf)
            if (n < 0) return out.toByteArray()
            out.write(buf, 0, n)
            if (out.size() > MAX_BYTES) return null
        }
    }

    fun get(address: String): String? = bytes(address)?.toString(Charsets.UTF_8)

    /** A server's answer as it is: [code] 0 when none came (no internet yet), [text] only with a good one. */
    class Answer(val code: Int, val text: String?)

    /** [get], for who must tell "there is no such thing" (404) from "nobody answered". */
    fun answer(address: String): Answer {
        val c = try { URL(address).openConnection() as HttpURLConnection } catch (e: Exception) { return Answer(0, null) }
        return try {
            c.connectTimeout = 10000
            c.readTimeout = 15000
            c.setRequestProperty("User-Agent", "LeXia")
            val code = c.responseCode
            Answer(code, if (code == HttpURLConnection.HTTP_OK) c.inputStream.use { readCapped(it) }?.toString(Charsets.UTF_8) else null)
        } catch (e: Exception) {
            Answer(0, null)
        } finally {
            c.disconnect()
        }
    }

    /** A short plain-text POST; true when the server took it. */
    fun postText(address: String, body: String): Boolean = send(address, body.toByteArray(Charsets.UTF_8), "text/plain; charset=utf-8")

    /** An empty POST; true when the server took it. */
    fun post(address: String): Boolean = send(address, ByteArray(0), null)

    private fun send(address: String, data: ByteArray, type: String?): Boolean {
        val c = try { URL(address).openConnection() as HttpURLConnection } catch (e: Exception) { return false }
        return try {
            c.connectTimeout = 10000
            c.readTimeout = 10000
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("User-Agent", "LeXia")
            if (type != null) c.setRequestProperty("Content-Type", type)
            c.setFixedLengthStreamingMode(data.size)
            c.outputStream.use { it.write(data) }
            c.responseCode in 200..299
        } catch (e: Exception) {
            false
        } finally {
            // Its answer is not read: the line is let go of here, not whenever memory is cleared.
            c.disconnect()
        }
    }

    private fun diskFile(dir: File, address: String) = File(dir, address.hashCode().toUInt().toString(16) + "_" + address.length)

    /** Puts a picture in the disk folder now (nothing is decoded); true when it is there. */
    fun keep(address: String): Boolean = onDisk(address) || cachedBytes(raster(address)) != null

    /** The picture is already in the disk folder (it will show without the internet). */
    fun onDisk(address: String): Boolean = diskCache?.let { diskFile(it, raster(address)).exists() } == true

    /** TMDB pictures never change for a path, so they are read from disk when we have them. */
    private fun cachedBytes(address: String): ByteArray? {
        val dir = diskCache ?: return bytes(address)
        val f = diskFile(dir, address)
        if (f.exists()) {
            f.setLastModified(System.currentTimeMillis())
            // Dropped by [trim] this very moment, or unreadable: downloaded, not left blank.
            try { return f.readBytes() } catch (e: Exception) { }
        }
        // The same picture asked twice at once (the home screen's peek, then Preload, then the film
        // page opened meanwhile: a multi-megabyte "original" each) is downloaded once; the others
        // wait for it. Before, each downloaded its own copy and both wrote the same ".part" file.
        val mine = FutureTask<ByteArray?> { fetchAndKeep(dir, f, address) }
        val task = inFlight.putIfAbsent(address, mine) ?: mine
        if (task === mine) try { mine.run() } finally { inFlight.remove(address, mine) }
        return try { task.get() } catch (e: Exception) { null }
    }

    /** Downloads in progress, by address (cachedBytes). */
    private val inFlight = ConcurrentHashMap<String, FutureTask<ByteArray?>>()

    /** Downloads [address] and keeps it on disk as [f]. */
    private fun fetchAndKeep(dir: File, f: File, address: String): ByteArray? {
        val data = bytes(address) ?: return null
        try {
            dir.mkdirs()
            // Written whole, then named: a TV switched off mid-write leaves no half picture that
            // would count as kept and stay broken.
            val part = File(dir, f.name + ".part")
            part.writeBytes(data)
            if (!part.renameTo(f)) part.delete()
            trim(dir, data.size.toLong())
        } catch (e: Exception) {
        }
        return data
    }

    /**
     * The folder's size as last counted plus what was written since; -1 until first counted. Before,
     * every new picture listed the whole folder and sorted it by date (thousands of file reads, the
     * date read again at each comparison) on the picture threads; now the folder is listed only
     * when it really is over its limit.
     */
    private var diskSize = -1L
    private val trimLock = Any()

    /** Keeps the picture folder under its size limit, dropping the least recently used first. */
    private fun trim(dir: File, added: Long) = synchronized(trimLock) {
        if (diskSize < 0) diskSize = dir.listFiles()?.sumOf { it.length() } ?: 0L else diskSize += added
        if (diskSize <= DISK_LIMIT) return@synchronized
        val limit = diskLimit(dir.usableSpace)
        if (diskSize > limit) diskSize = trimDir(dir, limit * 9 / 10)
    }

    /**
     * Drops the oldest files of [dir] until it holds at most [target] bytes; returns its size after.
     * A little under the limit, so the next pictures do not trim again at once.
     */
    internal fun trimDir(dir: File, target: Long): Long {
        val files = dir.listFiles() ?: return 0L
        // Each file's date and size read once, not at every comparison.
        val byAge = files.map { Triple(it, it.lastModified(), it.length()) }.sortedBy { it.second }
        var total = byAge.sumOf { it.third }
        for ((f, _, len) in byAge) {
            if (total <= target) break
            if (f.delete()) total -= len
        }
        return total
    }

    /** A kept file that is not a picture (cut off, or an error page): fetched again next time. */
    private fun forget(address: String) {
        try { diskCache?.let { diskFile(it, address).delete() } } catch (e: Exception) { }
    }

    /**
     * TMDB keeps some title logos as SVG, which Android cannot draw: TMDB gives the same logo as PNG
     * under the same name ending in .png. Without this the film's logo never came and its name was
     * written instead (cila, 10 Aralık).
     */
    fun raster(address: String): String =
        if ((address.startsWith("https://image.tmdb.org/") || address.startsWith("/")) && address.endsWith(".svg", ignoreCase = true))
            address.dropLast(4) + ".png" else address

    /**
     * Decoding is the processor's work and downloading is not: many come down at once, but only half the cores
     * decode, so the screen and the remote keep the others while a page fills.
     */
    private val decoding = java.util.concurrent.Semaphore((Runtime.getRuntime().availableProcessors() / 2).coerceIn(1, 3))

    /**
     * At the end of a picture's address: only its middle is wanted. A frame of a channel's trailer has the channel's sign in
     * its corner, the day and the hour along its foot, and often black bars: none of them in the middle (31 Aralık).
     */
    const val MIDDLE = "#orta"
    private const val MIDDLE_SIZE = 0.57f
    private const val MIDDLE_TOP = 0.13f

    private fun middle(b: Bitmap): Bitmap {
        val w = (b.width * MIDDLE_SIZE).toInt()
        val h = (b.height * MIDDLE_SIZE).toInt()
        return if (w < 1 || h < 1) b else Bitmap.createBitmap(b, (b.width - w) / 2, (b.height * MIDDLE_TOP).toInt(), w, h)
    }

    /** Decode an image, shrunk to roughly the given width. */
    fun bitmap(address: String, maxWidth: Int, opaque: Boolean, fullColour: Boolean = false, wanted: () -> Boolean = { true }): Bitmap? {
        if (address.endsWith(MIDDLE)) return bitmap(address.removeSuffix(MIDDLE), (maxWidth / MIDDLE_SIZE).toInt(), opaque, fullColour, wanted)?.let(::middle)
        val data = cachedBytes(raster(address)) ?: return null
        // No longer wanted (the remote moved on while it downloaded): kept on disk, not decoded. A
        // full-screen picture decodes to about 8 MB, which a weak TV feels when several pile up.
        if (!wanted()) return null
        decoding.acquireUninterruptibly()
        return try {
            val o = BitmapFactory.Options()
            o.inJustDecodeBounds = true
            BitmapFactory.decodeByteArray(data, 0, data.size, o)
            var s = 1
            while (o.outWidth / (s * 2) >= maxWidth) s *= 2
            val d = BitmapFactory.Options()
            d.inSampleSize = s
            // Then down to the width shown, not up to twice it (a w500 poster shown 200 wide stayed
            // 500 wide): smaller pictures, so the memory cache keeps two to four times more of them.
            // A little room is kept for a focused card growing (up to 1.12×), so it stays sharp.
            val after = o.outWidth / s
            val target = (maxWidth * 1.15f).toInt()
            if (maxWidth > 0 && after > target) {
                d.inScaled = true
                d.inDensity = after
                d.inTargetDensity = target
            }
            // Full colour (no banding in skies and dark scenes); 16-bit colour only in light mode,
            // where memory is short.
            if (opaque && Fx.lite && !fullColour) d.inPreferredConfig = Bitmap.Config.RGB_565
            d.inMutable = opaque && maxWidth >= 1000
            BitmapFactory.decodeByteArray(data, 0, data.size, d).also {
                if (it == null && o.outWidth <= 0) forget(raster(address))
                if (it != null && d.inMutable) Fx.grain(it)
                // Shrunk above through the density fields, which stay on the picture: a view that takes
                // its size from it (a title logo) then drew it 320 wide whatever its real width (22 Aralık).
                it?.density = Bitmap.DENSITY_NONE
                if (it != null && opaque) Img.made(address, it, maxWidth)
                // Handed to the graphics chip now, in the background: on the frame that first showed it, it held that frame up.
                it?.prepareToDraw()
            }
        } catch (e: Throwable) {
            null
        } finally {
            decoding.release()
        }
    }
}
