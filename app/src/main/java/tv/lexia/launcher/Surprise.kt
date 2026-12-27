package tv.lexia.launcher

import android.app.Activity
import android.widget.Toast
import java.util.Locale
import kotlin.random.Random

/**
 * "Bu akşam ne izlesem?": asks for a genre, then a length, and opens one film that fits.
 * Films come from today's picks and this week's Top 10. Higher IMDb scores come up more often.
 */
object Surprise {
    private class Length(val name: String, val fits: (Pick) -> Boolean)

    private val lengths = listOf(
        Length("Süre fark etmez") { true },
        Length("1,5 saatten kısa") { it.runtime in 1..90 },
        Length("2 saatten kısa") { it.runtime in 1..120 },
        Length("Uzun bir film (2 saat ve üstü)") { it.runtime >= 120 }
    )

    private var pool: List<Pick> = emptyList()
    private val seen = HashSet<String>()
    /** Why the current films were chosen, shown on the detail page. */
    private var why = ""

    /**
     * Can be watched at home tonight: out already (year and Turkish release date), and not a film that
     * is only in cinemas (out in the last 60 days with no platform and no digital release yet).
     */
    fun watchable(p: Pick): Boolean {
        val thisYear = java.util.Calendar.getInstance().get(java.util.Calendar.YEAR)
        if ((p.year.take(4).toIntOrNull() ?: 0) > thisYear) return false
        val days = Episodes.daysUntil(p.release)
        if ((days ?: 0) > 0) return false
        if (p.isSeries) return true
        val atHome = p.where.isNotEmpty() || p.provider.isNotEmpty() || Episodes.daysUntil(p.digital)?.let { it <= 0 } == true
        return atHome || days == null || days < -60
    }

    /** "Başka öner" from a list chosen elsewhere (Keşfet's dice). */
    fun start(a: Activity, films: List<Pick>, reason: String) {
        val down = Taste.cached(a).disliked
        pool = films.filter(::watchable).distinctBy { it.key }.filter { p -> p.genres.none { it in down } }.ifEmpty { films.filter(::watchable).distinctBy { it.key } }
        seen.clear()
        // Offered in the last days, also before LeXia was closed: others come first.
        seen.addAll(lately(a).keys)
        why = reason
        if (pool.isEmpty()) {
            Glass.toast(a, "Bu seçimde şu an izlenebilir film yok")
            return
        }
        next(a)
    }

    /** What was offered lately, and until when it stays away. */
    private fun lately(ctx: android.content.Context): Map<String, Long> {
        val now = System.currentTimeMillis()
        return try {
            val o = org.json.JSONObject(Prefs(ctx).diceSeen.ifBlank { "{}" })
            o.keys().asSequence().associateWith { o.optLong(it) }.filterValues { it > now }
        } catch (_: Exception) {
            emptyMap()
        }
    }

    @Synchronized
    private fun keepAway(ctx: android.content.Context, key: String, forget: List<String>) {
        val all = (lately(ctx) - forget.toSet()) + (key to System.currentTimeMillis() + AWAY_MS)
        val kept = all.entries.sortedByDescending { it.value }.take(200)
        Prefs(ctx).diceSeen = org.json.JSONObject().apply { kept.forEach { put(it.key, it.value) } }.toString()
    }

    private const val AWAY_MS = 7L * 24 * 60 * 60 * 1000

    fun ask(a: Activity, films: List<Pick>, liked: Set<String>) {
        val all = films.distinctBy { it.key }.filter(::watchable)
        if (all.isEmpty()) {
            Glass.toast(a, "Film listesi henüz yüklenmedi")
            return
        }
        // Genre options, with how many films each has; empty ones are left out.
        val counts = HashMap<String, Int>()
        for (p in all) for (g in p.genres) counts[g] = (counts[g] ?: 0) + 1
        val rows = ArrayList<Pair<String, String>>()
        val subsets = ArrayList<Pair<String, List<Pick>>>()
        rows.add("Fark etmez" to "${all.size} film")
        subsets.add("" to all)
        val fav = all.filter { p -> p.genres.any { it in liked } }
        if (liked.isNotEmpty() && fav.isNotEmpty()) {
            rows.add("Sevdiğim türler" to "${fav.size} film")
            subsets.add("Sevdiğin türler" to fav)
        }
        for ((g, n) in counts.entries.sortedWith(compareBy({ -it.value }, { it.key }))) {
            rows.add(genreWord(g) to "$n film")
            subsets.add(g to all.filter { g in it.genres })
        }
        // First line: the duel, two films at a time until one is left.
        rows.add(0, "Film düellosu" to "İki film, sen seç")
        subsets.add(0, "" to all)
        Dialogs.list(a, "Ne tür bir film?", rows, "Sonra süreyi seç; IMDb puanı yüksek olan daha sık gelir.", R.drawable.ic_dice) { i ->
            if (i == 0) {
                DuelActivity.open(a, all)
                return@list
            }
            val (genre, films2) = subsets[i]
            askLength(a, genre, films2)
        }
    }

    private fun askLength(a: Activity, genre: String, films: List<Pick>) {
        val options = lengths.map { l -> l to films.filter(l.fits) }.filter { it.second.isNotEmpty() }
        val from = when (genre) {
            "" -> "Bütün türlerden seçilecek."
            "Sevdiğin türler" -> "Sevdiğin türlerden seçilecek."
            else -> "${genreWord(genre)} filmleri arasından seçilecek."
        }
        Dialogs.list(a, "Ne kadar sürsün?", options.map { it.first.name to "${it.second.size} film" }, from, R.drawable.ic_dice) { i ->
            val (length, chosen) = options[i]
            pool = chosen
            seen.clear()
            why = listOf(genre, if (length === lengths[0]) "" else length.name).filter { it.isNotEmpty() }.joinToString("  ·  ")
            next(a)
        }
    }

    /** Opens another film from the same choice, without repeats until all were shown. */
    fun next(a: Activity) {
        val taste = Taste.cached(a)
        val tired = Taste.fatigue(a)
        val store = MediaPlaybackStore(a)
        val watched = Prefs(a).watched
        var allWatched = false
        var forget = false
        var p: Pick
        while (true) {
            if (pool.isEmpty()) {
                Glass.toast(a, if (allWatched) "Bu seçimdekilerin hepsini izledin" else "Film listesi henüz yüklenmedi")
                return
            }
            var left = pool.filter { it.key !in seen }
            if (left.isEmpty()) {
                // All of them were shown: the round begins anew, for what is kept too.
                forget = true
                seen.clear()
                left = pool
            }
            p = weighted(left) { taste.fit(it) * tired(it.key) }
            if (!WatchMarks.seen(store, watched, p)) break
            // Watched to its end: another one (asked only of the one chosen, this is a key press; 23 Aralık).
            val key = p.key
            pool = pool.filter { it.key != key }
            allWatched = true
        }
        seen.add(p.key)
        // Written off the main thread: this is a key press.
        val app = a.applicationContext
        val round = if (forget) pool.map { it.key } else emptyList()
        Perf.later("offered-${p.key}") {
            Taste.offered(app, p.key)
            keepAway(app, p.key, round)
        }
        val parts = ArrayList<String>()
        if (why.isNotEmpty()) parts.add(why)
        if (p.imdb > 0) parts.add(String.format(Locale("tr", "TR"), "IMDb %.1f", p.imdb))
        DetailActivity.open(a, p, surprise = true, why = parts.joinToString("  ·  "))
    }

    /**
     * Random, but an 8.5 film comes up three times as often as a 6.5 one; [fit] (what LeXia learned,
     * less for a film offered lately and not played) multiplies that.
     */
    private fun weighted(list: List<Pick>, fit: (Pick) -> Double = { 1.0 }): Pick {
        val w = list.map { (((if (it.imdb > 0) it.imdb else 6.5) - 5.5).coerceAtLeast(0.5)) * fit(it) }
        var r = Random.nextDouble() * w.sum()
        for (i in list.indices) {
            r -= w[i]
            if (r <= 0) return list[i]
        }
        return list.last()
    }
}
