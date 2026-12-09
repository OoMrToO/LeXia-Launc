package tv.lexia.launcher

import android.content.Context

/**
 * Logos for channels that come without one: a public collection of Turkish channel logos
 * (tv-logo/tv-logos on GitHub, free to use). Its file names ship with the app
 * (assets/tr_logos.txt); a channel is matched by its name ("Kanal D HD" = kanal-d-tr.png).
 */
object LiveLogos {
    private const val BASE = "https://raw.githubusercontent.com/tv-logo/tv-logos/main/countries/turkey/"
    @Volatile private var byKey: Map<String, String> = emptyMap()
    @Volatile private var read = false

    // Built before it is marked read: a second caller waits instead of seeing no logos.
    @Synchronized fun load(ctx: Context) {
        if (read) return
        byKey = try {
            build(ctx.assets.open("tr_logos.txt").bufferedReader().readLines())
        } catch (e: Throwable) {
            emptyMap()
        }
        read = true
    }

    internal fun build(files: List<String>): Map<String, String> {
        val map = HashMap<String, String>()
        // The wide ("-hz") logo where there is one: the cards are wide.
        for (f in files.map { it.trim() }.filter { it.endsWith(".png") }.sortedBy { if ("-hz-" in it) 0 else 1 }) {
            val name = f.removeSuffix(".png").removeSuffix("-tr").replace("-hz", "").replace('-', ' ')
            val k = LiveTv.normBase(name)
            if (k.isEmpty()) continue
            map.putIfAbsent(k, BASE + f)
            map.putIfAbsent(k.removeSuffix("tv"), BASE + f)
        }
        return map
    }

    /** A logo for a channel named [name], or empty. */
    fun of(name: String): String {
        val k = LiveTv.normBase(name)
        if (k.isEmpty()) return ""
        return byKey[k] ?: byKey[k.removeSuffix("tv")] ?: ""
    }

    /** For tests. */
    internal fun use(map: Map<String, String>) {
        byKey = map
        read = true
    }
}
