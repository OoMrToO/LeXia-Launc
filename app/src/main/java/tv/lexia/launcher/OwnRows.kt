package tv.lexia.launcher

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.Calendar
import java.util.Locale

/**
 * "Kendi satırın": a choice made under Keşfet › Süz kept as a row of the home screen, asked of TMDB
 * again every day. Three at most ([SLOTS]); each has a fixed place among [Prefs.ROWS].
 */
internal object OwnRows {
    val SLOTS = listOf("own1", "own2", "own3")
    private const val FRESH_MS = 20 * 60 * 60_000L
    private val tr = Locale("tr", "TR")

    /** [genre] "Dram,Gerilim"; [years] as Süz has it ("now", "last", "3y", "2020", "old"); [length] "short", "mid", "long". */
    data class Row(
        val kind: String, val genre: String = "", val years: String = "", val minScore: Int = 0, val length: String = "",
        val where: String = "", val country: String = "", val countryName: String = "",
        val language: String = "", val languageName: String = "", val newest: Boolean = false
    ) {
        fun toJson(): JSONObject = JSONObject().put("kind", kind).put("genre", genre).put("years", years).put("min", minScore)
            .put("length", length).put("where", where).put("country", country).put("countryName", countryName)
            .put("language", language).put("languageName", languageName).put("newest", newest)

        /** "GÜNEY KORE · GERİLİM · 7+ PUAN · DİZİLER" */
        val title: String get() {
            // A platform's name is not Turkish: "NETFLIX", not "NETFLİX" (tabii is).
            val place = if (where.lowercase(Locale.ROOT) == "tabii") where.uppercase(tr) else where.uppercase(Locale.ROOT)
            val words = listOf(
                countryName, languageName, genre.split(",").joinToString(" + ", transform = ::genreWord),
                when (years) { "" -> ""; "now" -> "Bu yıl"; "last" -> "Geçen yıl"; "3y" -> "Son 3 yıl"; "old" -> "2000'den önce"
                    "2000" -> "2000'ler"; else -> "$years'${if (years == "2010" || years == "1990") "lar" else "ler"}" },
                if (minScore > 0) "$minScore+ puan" else "",
                when (length) { "short" -> "90 dakikadan kısa"; "mid" -> "90–150 dakika"; "long" -> "Uzun"; else -> "" },
                if (newest) "En yeni" else ""
            ).map { it.uppercase(tr) }
            return (listOf(place) + words + (if (kind == "tv") "DİZİLER" else "FİLMLER")).filter { it.isNotEmpty() }.joinToString("  ·  ")
        }

        /** Its years, first to last; 0 for any. */
        fun range(now: Int): Pair<Int, Int> = when (years) {
            "" -> 0 to 0
            "now" -> now to now
            "last" -> now - 1 to now - 1
            "3y" -> now - 2 to now
            "old" -> 1 to 1999
            else -> years.toIntOrNull()?.let { it to it + 9 } ?: (0 to 0)
        }
    }

    fun read(o: JSONObject?): Row? {
        val kind = o?.optString("kind")?.takeIf { it == "tv" || it == "movie" } ?: return null
        return Row(kind, o.optString("genre"), o.optString("years"), o.optInt("min"), o.optString("length"), o.optString("where"),
            o.optString("country"), o.optString("countryName"), o.optString("language"), o.optString("languageName"), o.optBoolean("newest"))
    }

    /**
     * [row]'s films: the kept list at once ([show]), a new one from TMDB when it is a day old (kept when
     * TMDB does not answer). Background thread.
     */
    fun films(ctx: Context, slot: String, row: Row, show: (List<Pick>) -> Unit) {
        val file = File(ctx.filesDir, "ownrow_$slot.json")
        val sig = row.toJson().toString()
        val kept = try { JSONObject(file.readText()).takeIf { it.optString("sig") == sig } } catch (_: Exception) { null }
        val old = Pick.all(kept?.optJSONArray("items"))
        if (old.isNotEmpty()) show(old)
        if (kept != null && System.currentTimeMillis() - kept.optLong("at") in 0 until FRESH_MS) return
        val got = ask(row).distinctBy { "${it.kind}:${it.id}" }
        if (got.isEmpty()) return
        try {
            val tmp = File(ctx.filesDir, "ownrow_$slot.tmp")
            tmp.writeText(JSONObject().put("sig", sig).put("at", System.currentTimeMillis()).put("items", JSONArray(got.map { it.toJson() })).toString())
            tmp.renameTo(file)
        } catch (_: Exception) {
        }
        show(got)
    }

    private fun ask(row: Row): List<Pick> {
        val (from, to) = row.range(Calendar.getInstance().get(Calendar.YEAR))
        val (lo, hi) = when (row.length) { "short" -> 0 to 90; "mid" -> 91 to 150; "long" -> 151 to 0; else -> 0 to 0 }
        return (1..3).flatMap { page ->
            try {
                TmdbDiscover.filtered(row.kind, page, from, to, row.genre, row.where, row.minScore.toDouble(), lo, hi, row.newest, row.country, row.language)
            } catch (_: Exception) { emptyList() }
        }
    }
}
