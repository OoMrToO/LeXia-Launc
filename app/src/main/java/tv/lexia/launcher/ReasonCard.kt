package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which of LeXia's reasons the owner really goes by (27 Aralık, kullanıcı "tüm öneriler"): every title
 * "Senin için" shows is counted once under its reason (the director, "gibi", the topic…), and again
 * when it is played. A reason that gets played stands further in front the next time.
 */
internal object ReasonCard {
    private const val FILE = "taste"
    private const val KEEP = 300
    /** This many shown count as already known: a reason is not judged by a handful. */
    private const val PRIOR = 12.0
    private val LOCK = Any()
    @Volatile private var kept: Card? = null

    /** [open]: titles shown and not played yet, to their reason; [count]: reason to (shown, played). */
    class Card(val open: Map<String, String>, val count: Map<String, Pair<Int, Int>>) {
        fun shown(offers: Map<String, String>): Card {
            val new = offers.filterKeys { it !in open }
            if (new.isEmpty()) return this
            val c = HashMap(count)
            for (kind in new.values) c[kind] = (c[kind] ?: (0 to 0)).let { it.first + 1 to it.second }
            return Card((open + new).entries.toList().takeLast(KEEP).associate { it.key to it.value }, c)
        }

        fun played(key: String): Card {
            val kind = open[key] ?: return this
            return Card(open - key, count + (kind to (count[kind] ?: (1 to 0)).let { it.first to it.second + 1 }))
        }

        /** How much more a title offered for [kind] weighs: 0.8 to 1.3, and 1 until three were played. */
        fun weight(kind: String): Double {
            val shown = count.values.sumOf { it.first }
            val played = count.values.sumOf { it.second }
            if (played < 3 || shown <= 0) return 1.0
            val usual = played.toDouble() / shown
            val (s, p) = count[kind] ?: return 1.0
            return ((p + PRIOR * usual) / (s + PRIOR) / usual).coerceIn(0.8, 1.3)
        }
    }

    fun read(text: String): Card {
        val o = try { JSONObject(text) } catch (e: Exception) { JSONObject() }
        val open = LinkedHashMap<String, String>()
        o.optJSONArray("open")?.let { a -> for (i in 0 until a.length()) a.optJSONArray(i)?.let { open[it.optString(0)] = it.optString(1) } }
        val n = o.optJSONObject("count") ?: JSONObject()
        return Card(open, n.keys().asSequence().associateWith { k -> n.optJSONArray(k).let { (it?.optInt(0) ?: 0) to (it?.optInt(1) ?: 0) } })
    }

    fun write(c: Card): String = JSONObject()
        .put("open", JSONArray(c.open.map { JSONArray(listOf(it.key, it.value)) }))
        .put("count", JSONObject().also { o -> c.count.forEach { (k, v) -> o.put(k, JSONArray(listOf(v.first, v.second))) } })
        .toString()

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun of(ctx: Context): Card = kept ?: synchronized(LOCK) { kept ?: read(prefs(ctx).getString("tasteReasons", "{}") ?: "{}").also { kept = it } }

    private fun change(ctx: Context, f: (Card) -> Card) = synchronized(LOCK) {
        val old = of(ctx)
        val new = f(old)
        if (new === old) return@synchronized
        kept = new
        prefs(ctx).edit().putString("tasteReasons", write(new)).apply()
    }

    fun shown(ctx: Context, offers: Map<String, String>) = change(ctx) { it.shown(offers) }

    fun played(ctx: Context, key: String) = change(ctx) { it.played(key) }

    /** Ayarlar › Zevkimi sıfırla. */
    fun forget() { synchronized(LOCK) { kept = Card(emptyMap(), emptyMap()) } }
}
