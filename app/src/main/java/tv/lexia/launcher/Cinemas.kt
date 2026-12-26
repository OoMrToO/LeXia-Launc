package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * What is only in cinemas, or not out at all yet: "İzle" is not written on it (kullanıcı, 26 Aralık: "şu an sinemada
 * diye yazan filmlerde izle butonu görünüyor"). Every page's button asks here ([HomeLook.forFilm]); the film page alone knew.
 */
object Cinemas {
    /** pick.json's "Sinemada" list, but for what can be watched at home too. */
    @Volatile private var showing: Set<String> = emptySet()

    /** The day's list was read or written ([PickFile]). */
    fun learn(list: JSONObject) {
        showing = Pick.all(list.optJSONArray("cinema")).filterNot(::atHome).map { it.key }.toSet()
    }

    private fun atHome(p: Pick) = Arrivals.where(p).now.isNotEmpty() || (Episodes.daysUntil(p.digital) ?: 1) <= 0

    /** "now": only in Turkish cinemas; "soon": not out yet; "": to be watched at home, as far as is known. */
    fun state(p: Pick): String = when {
        (Episodes.daysUntil(p.release) ?: 0) > 0 -> if (atHome(p)) "" else "soon"
        p.key in showing -> "now"
        else -> ""
    }

    /** Nothing to press "İzle" for: [state], no source found for it, never played here. */
    fun only(ctx: Context, p: Pick): Boolean {
        val state = state(p)
        if (state.isEmpty()) return false
        val store = MediaPlaybackStore(ctx)
        return store.last(p.key).isBlank() && (state == "soon" || !store.isAvailable(p.key))
    }

    /** What the button says instead: "Vizyonda  ·  13 Kasım'dan beri", "Yakında  ·  5 Şubat". */
    fun words(p: Pick, state: String = state(p)): String {
        val day = try {
            SimpleDateFormat("d MMMM", Locale("tr", "TR")).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(p.release) as Date)
        } catch (_: Exception) {
            ""
        }
        if (state == "now") return if (day.isEmpty()) "Şu an sinemalarda" else "Vizyonda  ·  $day${since(day)} beri"
        // A series, and what comes to a platform: no cinema is told of.
        val soon = if (p.isSeries || p.provider.isNotEmpty() || p.digital.isNotEmpty() && p.digital <= p.release) "Yakında" else "Yakında vizyonda"
        return if (day.isEmpty()) soon else "$soon  ·  $day"
    }

    /** "14 Kasım'dan beri": the suffix follows the month's last vowel and consonant. */
    private fun since(day: String) = when (day.substringAfterLast(' ')) {
        "Ocak", "Şubat", "Mart", "Mayıs", "Ağustos", "Aralık" -> "'tan"
        "Eylül", "Ekim" -> "'den"
        else -> "'dan"
    }

    /** The button pressed: the sources; for what is not to be watched at home yet, the film's page (it looks for them, and reminds). */
    fun play(a: Activity, p: Pick) {
        if (only(a, p)) Passage.open(a, p, full = true) else MediaSourcePickerActivity.open(a, p)
    }
}
