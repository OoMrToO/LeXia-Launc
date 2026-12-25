package tv.lexia.launcher

import android.app.Activity

/**
 * Kendi listeler: lists the user makes and names ("Cuma geceleri", "Annemle"), apart from Listem.
 * Kept in [Prefs.myLists]; a film page adds to them (hold "Listeme ekle"), Keşfet's "Listelerim"
 * opens, renames and deletes them. A list's titles show on Keşfet like a ready-made search.
 */
object MyLists {
    /** The longest name; longer is cut. */
    private const val NAME_MAX = 32

    /** [lists] with [p] added to or taken out of [name]; a new name makes a new list. */
    internal fun toggled(lists: List<Pair<String, List<Pick>>>, name: String, p: Pick): List<Pair<String, List<Pick>>> {
        if (lists.none { it.first == name }) return lists + (name to listOf(p))
        return lists.map { (n, items) ->
            if (n != name) n to items
            else n to (if (items.any { it.key == p.key }) items.filter { it.key != p.key } else listOf(p) + items)
        }
    }

    /** A name as kept: trimmed, one line, at most [NAME_MAX] letters; empty when nothing usable. */
    internal fun clean(name: String): String = name.replace(Regex("\\s+"), " ").trim().take(NAME_MAX).trim()

    private fun count(items: List<Pick>): String = when {
        items.isEmpty() -> "Boş"
        items.all { it.isSeries } -> "${items.size} dizi"
        items.none { it.isSeries } -> "${items.size} film"
        else -> "${items.size} yapım"
    }

    /** "Listelere ekle" for a film page: each list with a check where [p] is in it, and "Yeni liste…". */
    fun addTo(a: Activity, p: Pick) {
        val prefs = Prefs(a)
        val lists = prefs.myLists
        val rows = lists.map { (n, items) -> (if (items.any { it.key == p.key }) "✓  $n" else n) to count(items) } +
            ("Yeni liste…" to "")
        Dialogs.list(a, "Kendi listelerin", rows, subtitle = p.title, icon = R.drawable.ic_plus) { i ->
            if (i < lists.size) {
                val name = lists[i].first
                val had = lists[i].second.any { it.key == p.key }
                prefs.myLists = toggled(lists, name, p)
                if (!had) Sound.event(Sound.ADD)
                Glass.toast(a, if (had) "“$name” listesinden çıkarıldı" else "“$name” listesine eklendi")
            } else {
                Dialogs.input(a, "Yeni liste", "", hint = "Listenin adı") { typed ->
                    val name = clean(typed)
                    when {
                        name.isEmpty() -> Unit
                        lists.any { it.first.equals(name, ignoreCase = true) } -> Glass.toast(a, "Bu adda bir liste var")
                        else -> {
                            prefs.myLists = toggled(lists, name, p)
                            Sound.event(Sound.ADD)
                            Glass.toast(a, "“$name” listesi yapıldı, ${p.title} eklendi")
                        }
                    }
                }
            }
        }
    }

    /**
     * "Listelerim": every list; one opens ([open] gets its name and titles), or is renamed or
     * deleted (asked first). Nothing to show: says how lists are made.
     */
    fun browse(a: Activity, open: (String, List<Pick>) -> Unit) {
        val prefs = Prefs(a)
        val lists = prefs.myLists
        if (lists.isEmpty()) {
            Glass.toast(a, "Henüz listen yok. Film sayfasında “Listeme ekle”ye basılı tutunca yapılır.")
            return
        }
        Dialogs.list(a, "Listelerim", lists.map { it.first to count(it.second) }, icon = R.drawable.ic_check) { i ->
            val (name, items) = lists[i]
            Dialogs.list(a, name, listOf("Aç" to count(items), "Adını değiştir" to "", "Listeyi sil" to "")) { c ->
                when (c) {
                    0 -> if (items.isEmpty()) Glass.toast(a, "Bu liste boş") else open(name, items)
                    1 -> Dialogs.input(a, "Listenin adı", name) { typed ->
                        val now = clean(typed)
                        val all = prefs.myLists
                        if (now.isNotEmpty() && now != name && all.none { it.first.equals(now, ignoreCase = true) }) {
                            prefs.myLists = all.map { if (it.first == name) now to it.second else it }
                            Glass.toast(a, "Adı “$now” oldu")
                        } else if (now != name && now.isNotEmpty()) Glass.toast(a, "Bu adda bir liste var")
                    }
                    else -> Dialogs.confirm(a, "“$name” silinsin mi?", "Yalnızca bu liste silinir; Listem ve izleme geçmişin olduğu gibi kalır.") {
                        prefs.myLists = prefs.myLists.filter { it.first != name }
                        Glass.toast(a, "Liste silindi")
                    }
                }
            }
        }
    }
}
