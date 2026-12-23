package tv.lexia.launcher

import android.content.Context
import java.util.Locale

/**
 * "Nereden tanıyorum?": which watched title each actor (or director) is known from, out of what is
 * kept already (İzlediklerim and its casts). Nothing is asked of the internet; background thread.
 */
internal object Familiar {
    private val tr = Locale("tr", "TR")

    /** A name as it is compared. */
    fun name(n: String): String = n.trim().lowercase(tr)

    /** Of [film]'s people, each one's last watched other title ("Dexter"), by [name]. */
    fun of(ctx: Context, film: Pick): Map<String, String> {
        val marked = Prefs(ctx).watched
        return known(film, WatchHistory(ctx).entries().filter { it.finishedAt > 0 || it.pick.key in marked }.map { it.pick })
    }

    /** [watched]: last watched first. */
    internal fun known(film: Pick, watched: List<Pick>): Map<String, String> {
        val people = (film.cast.map { it.name } + film.director.split(",")).map(::name).filter { it.isNotEmpty() }.toSet()
        if (people.isEmpty()) return emptyMap()
        val out = HashMap<String, String>()
        for (p in watched) {
            if (p.key == film.key || p.title.isBlank() || p.title == film.title) continue
            for (n in p.cast.map { it.name } + p.director.split(",")) {
                val k = name(n)
                if (k in people && k !in out) out[k] = p.title
            }
        }
        return out
    }
}
