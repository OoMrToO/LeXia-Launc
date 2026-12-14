package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * How long the moments the viewer waits for really take on this TV (14 Aralık, kullanıcı istedi):
 * the film page opening, the first source found, the player's first picture, the trailer's first
 * picture, and the slowest provider of a search. The last ten of each are kept (in a file of their
 * own, a few hundred bytes) and shown in Ayarlar › Hız ve bakım › Açılış süreleri, so a photo of
 * that page says what is slow instead of a guess. Writing is a few bytes, off the main thread.
 */
internal object Timings {
    const val DETAIL = "detail"
    const val SOURCES = "sources"
    const val PLAYER = "player"
    const val TRAILER = "trailer"
    const val SLOWEST = "slowest"
    private const val FILE = "lexia_timings"
    private const val KEEP = 10

    /** What each measure is called on the settings page, in the order shown. */
    val names = linkedMapOf(
        DETAIL to "Film sayfasının açılması",
        SOURCES to "İlk kaynağın bulunması",
        PLAYER to "Oynatıcıda görüntünün gelmesi",
        TRAILER to "Fragmanda görüntünün gelmesi",
        SLOWEST to "En yavaş sağlayıcının cevabı"
    )

    private val lock = Any()

    /** One more [ms] for [kind]; [what] is the provider's name for [SLOWEST]. */
    fun add(ctx: Context, kind: String, ms: Long, what: String = "") {
        if (ms <= 0 || ms > 10 * 60_000L) return
        val app = ctx.applicationContext
        Perf.later("timings-$kind-${System.nanoTime()}") {
            synchronized(lock) {
                val p = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                val a = try { JSONArray(p.getString(kind, "[]")) } catch (_: Exception) { JSONArray() }
                a.put(JSONObject().put("ms", ms).put("w", what).put("at", System.currentTimeMillis()))
                while (a.length() > KEEP) a.remove(0)
                p.edit().putString(kind, a.toString()).apply()
            }
        }
    }

    /** The kept measures of [kind], oldest first: milliseconds and, for [SLOWEST], the provider. */
    fun of(ctx: Context, kind: String): List<Pair<Long, String>> = synchronized(lock) {
        val p = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        val a = try { JSONArray(p.getString(kind, "[]")) } catch (_: Exception) { JSONArray() }
        (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { it.optLong("ms") to it.optString("w") }
    }

    /** "1,8 sn" / "350 ms". */
    fun say(ms: Long): String =
        if (ms < 1000) "$ms ms" else String.format(java.util.Locale("tr", "TR"), "%.1f sn", ms / 1000.0)

    /** "Ortalama 1,8 sn · son 2,1 sn · 7 ölçüm" (with the provider most often slowest); "" when none. */
    fun line(ctx: Context, kind: String): String {
        val l = of(ctx, kind)
        if (l.isEmpty()) return ""
        val avg = l.sumOf { it.first } / l.size
        val who = if (kind == SLOWEST) l.map { it.second }.filter { it.isNotBlank() }.groupingBy { it }.eachCount()
            .maxByOrNull { it.value }?.key.orEmpty() else ""
        return "Ortalama ${say(avg)}  ·  son ${say(l.last().first)}  ·  ${l.size} ölçüm" + if (who.isNotEmpty()) "  ·  çoğunlukla $who" else ""
    }

    fun clear(ctx: Context) = synchronized(lock) {
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().clear().apply()
    }
}
