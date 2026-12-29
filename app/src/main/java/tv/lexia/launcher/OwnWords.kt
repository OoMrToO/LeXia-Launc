package tv.lexia.launcher

import android.net.Uri
import org.json.JSONObject
import java.io.File

/**
 * What is said in the trailers that play in their own language, written down beforehand (trailer_words.json,
 * scripts/trailer_words.py; kullanıcı, 29 Aralık: "orijinal dil olanlar için kendi altyazı sistemimi"). [TrailerWords]
 * makes Turkish lines of it as of any other text. The file is read only when such a trailer plays.
 */
internal object OwnWords {
    private const val FILE = "/trailer_words.json"
    val ADDRESS = Net.SITE + FILE + "#"
    private const val DAY_MS = 24 * 60 * 60_000L

    /** The file from the network; another one in tests. */
    @Volatile internal var fetch: (File, Boolean) -> Net.Fresh? = { kept, whole -> Net.fresh(FILE, kept, whole) }

    /** The text of the video Apple has at [video], in [language]. */
    fun text(video: String, language: String): List<TrailerText> {
        val number = if (language.isEmpty()) null else Uri.parse(video).getQueryParameter("a")
        return if (number.isNullOrEmpty()) emptyList() else listOf(TrailerText(language, language != "tr", ADDRESS + number))
    }

    /** The text at [address], or null when it could not be had now; not on the main thread. */
    @Synchronized fun of(address: String): String? {
        val number = address.substringAfter('#')
        val kept = Net.diskCache?.resolveSibling("trailer_words.json") ?: return null
        val all = try { JSONObject(kept.readText()) } catch (_: Exception) { null }
        val here = said(all, number)
        if (here != null && System.currentTimeMillis() - kept.lastModified() < DAY_MS) return here
        val answer = try { fetch(kept, all != null) } catch (_: Exception) { null } ?: return here
        val body = answer.body ?: return here.also { kept.setLastModified(System.currentTimeMillis()) }
        val new = try { JSONObject(body) } catch (_: Exception) { return here }
        try {
            val tmp = File(kept.path + ".tmp")
            tmp.writeText(body)
            if (tmp.renameTo(kept)) Net.keepTag(kept, answer)
        } catch (_: Exception) {
        }
        return said(new, number)
    }

    private fun said(all: JSONObject?, number: String): String? = all?.optJSONObject(number)?.optString("s")?.takeIf { it.isNotEmpty() }
}
