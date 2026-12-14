package tv.lexia.launcher

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.FutureTask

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

    /** The site and the copy, the one more likely to answer first. */
    fun hosts(): List<String> =
        if (siteFailedAt != 0L && System.currentTimeMillis() - siteFailedAt in 0 until SITE_RETRY_MS) listOf(MIRROR, SITE)
        else listOf(SITE, MIRROR)

    /** Remembers whether a host answered (only the site's failures change the order). */
    fun answered(host: String, ok: Boolean) {
        if (host == SITE) siteFailedAt = if (ok) 0L else System.currentTimeMillis()
    }

    /** A small file ("/pick.json?t=1") from the site, or from the copy when the site does not answer. */
    fun fromHosts(path: String): String? {
        for (h in hosts()) {
            val body = get(h + path)
            answered(h, body != null)
            if (body != null) return body
        }
        return null
    }

    /** Folder for pictures kept on disk, so the screen fills even before the internet is up. */
    @Volatile var diskCache: File? = null
    private const val DISK_LIMIT = 80L * 1024 * 1024

    fun bytes(address: String): ByteArray? = try {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 15000
        c.setRequestProperty("User-Agent", "LeXia")
        if (c.responseCode != HttpURLConnection.HTTP_OK) null else c.inputStream.use { it.readBytes() }
    } catch (e: Exception) {
        null
    }

    fun get(address: String): String? = bytes(address)?.toString(Charsets.UTF_8)

    /** A short plain-text POST; true when the server took it. */
    fun postText(address: String, body: String): Boolean = try {
        val data = body.toByteArray(Charsets.UTF_8)
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("User-Agent", "LeXia")
        c.setRequestProperty("Content-Type", "text/plain; charset=utf-8")
        c.setFixedLengthStreamingMode(data.size)
        c.outputStream.use { it.write(data) }
        c.responseCode in 200..299
    } catch (e: Exception) {
        false
    }

    /** An empty POST; true when the server took it. */
    fun post(address: String): Boolean = try {
        val c = URL(address).openConnection() as HttpURLConnection
        c.connectTimeout = 10000
        c.readTimeout = 10000
        c.requestMethod = "POST"
        c.doOutput = true
        c.setRequestProperty("User-Agent", "LeXia")
        c.setFixedLengthStreamingMode(0)
        c.outputStream.close()
        c.responseCode in 200..299
    } catch (e: Exception) {
        false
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
            return try { f.readBytes() } catch (e: Exception) { null }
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
        if (diskSize > DISK_LIMIT) diskSize = trimDir(dir, DISK_LIMIT * 9 / 10)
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

    /** Widest picture decoded in 16-bit colour: posters in the rows (180 units: 180 px on a 1080p screen). */
    private const val POSTER_MAX = 320

    /** Decode an image, shrunk to roughly the given width. */
    fun bitmap(address: String, maxWidth: Int, opaque: Boolean, wanted: () -> Boolean = { true }): Bitmap? {
        val data = cachedBytes(raster(address)) ?: return null
        // No longer wanted (the remote moved on while it downloaded): kept on disk, not decoded. A
        // full-screen picture decodes to about 8 MB, which a weak TV feels when several pile up.
        if (!wanted()) return null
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
            // Full colour (no banding in skies and dark scenes) for pictures shown large; 16-bit colour
            // (half the memory, quicker to draw) in light mode and for small posters, where banding
            // does not show at that size: the memory cache keeps twice as many, rows fill sooner.
            if (opaque && (Fx.lite || maxWidth in 1..POSTER_MAX)) d.inPreferredConfig = Bitmap.Config.RGB_565
            BitmapFactory.decodeByteArray(data, 0, data.size, d).also { if (it == null && o.outWidth <= 0) forget(address) }
        } catch (e: Throwable) {
            null
        }
    }
}
