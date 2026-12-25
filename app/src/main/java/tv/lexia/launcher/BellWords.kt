package tv.lexia.launcher

import android.graphics.Typeface
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.StyleSpan
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/** The bell's sentences: each names what it is about (kullanıcı, 25 Aralık). A title takes no ending of its own. */
internal object BellWords {
    private val TR = Locale("tr", "TR")
    /** What two lines of the panel hold. */
    private const val LONGEST = 100
    /** What one line under a box's preview holds. */
    private const val LINE = 54

    /** What matters now, in one line: at most two things, the episodes out before what is coming. */
    fun summary(list: List<Notice>, now: Calendar = Calendar.getInstance()): String {
        fun name(n: Notice) = n.pick?.title.orEmpty()
        val out = list.filter { it.toWatch }
        val today = list.filter { it.series && it.days == 0 && !it.toWatch }
        val tomorrow = list.filter { it.series && it.days == 1 }
        fun kind(n: Notice) = n.id.substringBefore(':')
        val says = ArrayList<List<String>>()
        // Each thing in full, and shorter for when it is too long.
        if (out.isNotEmpty()) {
            val many = "${out.size} dizinin yeni bölümü çıktı"
            says += when {
                out.size == 1 -> out[0].let { n ->
                    val count = n.badge.toIntOrNull() ?: 1
                    listOf("${name(n)} dizisinin " + if (n.tag == "YENİ SEZON") "yeni sezonu çıktı" else if (count > 1) "$count yeni bölümü seni bekliyor" else "yeni bölümü çıktı")
                }
                out.size == 2 -> listOf("${name(out[0])} ve ${name(out[1])} dizilerinin yeni bölümleri çıktı", many)
                else -> listOf(many)
            }
        }
        fun coming(l: List<Notice>, day: String) {
            if (l.isEmpty()) return
            val many = "$day ${l.size} dizinin yeni bölümü var"
            says += when (l.size) { 1 -> listOf("$day ${name(l[0])} var"); 2 -> listOf("$day ${name(l[0])} ve ${name(l[1])} var", many); else -> listOf(many) }
        }
        coming(today, if (today.isNotEmpty() && today.all { it.badge == "BU AKŞAM" }) "bu akşam" else "bugün")
        for (n in list) when (kind(n)) {
            "rel", "soon" -> if (n.days == 0) says += listOf("${name(n)} bugün vizyona giriyor")
            "platrem" -> if (n.days == 0) says += listOf("${name(n)} bugün platforma geliyor")
            "ready" -> if (!n.series) says += listOf("${name(n)} artık izlenebilir")
            "dub" -> says += listOf("${name(n)} artık Türkçe dublajlı")
            "now" -> says += listOf("${name(n)} platforma geldi")
        }
        coming(tomorrow, "yarın")
        for (n in list) when (kind(n)) {
            "plat" -> says += listOf("${n.title} var")
            "trailer", "eptrailer" -> says += listOf("${name(n)} için yeni fragman çıktı")
            "night" -> says += listOf("akşam planın hazır: ${name(n)}")
            "upd" -> says += listOf("LeXia'nın yeni sürümü hazır")
        }
        if (says.isEmpty()) {
            val next = list.filter { it.days != null && it.pick != null }.minByOrNull { it.days!! } ?: return "Şu an yeni bir haber yok"
            return "Yeni bir haber yok. Sıradaki: ${name(next)}, ${day(next.days!!, now)}"
        }
        val first = says[0]
        val both = if (says.size > 1) first.flatMap { a -> says[1].map { b -> "$a, $b" } } else emptyList()
        val line = both.firstOrNull { it.length <= LONGEST && says[0][0] in it } ?: first.firstOrNull { it.length <= LONGEST } ?: first.last()
        return line.replaceFirstChar { it.titlecase(TR) }
    }

    /** "yarın", "salı günü", "7 gün sonra" */
    private fun day(d: Int, now: Calendar) = when {
        d == 0 -> "bugün"
        d == 1 -> "yarın"
        d < 7 -> weekday(d, now) + " günü"
        else -> "$d gün sonra"
    }

    private fun weekday(d: Int, now: Calendar): String =
        SimpleDateFormat("EEEE", TR).format((now.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, d) }.time).lowercase(TR)

    private fun short(d: Int, now: Calendar) = when (d) { 0 -> "bugün"; 1 -> "yarın"; else -> weekday(d, now) }

    /** Under "Takvim": the owner's nearest day, else how much the week brings. */
    fun today(week: List<BellBoxes.Day>, now: Calendar = Calendar.getInstance()): String {
        val i = week.indexOfFirst { d -> d.items.any { it.mine } }
        if (i >= 0) {
            val mine = week[i].items.filter { it.mine }
            val films = mine.count { it.kind != "episode" }
            return short(i, now).replaceFirstChar { it.titlecase(TR) } + " " + when (films) { 0 -> "${mine.size} bölüm"; mine.size -> "$films film"; else -> "${mine.size} yenilik" }
        }
        val all = week.sumOf { it.items.size }
        return if (all == 0) "Bu hafta boş" else "Bu hafta $all yenilik"
    }

    /** Under the seven days: what the first two that bring something bring; the owner's own first. */
    fun week(week: List<BellBoxes.Day>, now: Calendar = Calendar.getInstance()): CharSequence {
        val own = week.any { d -> d.items.any { it.mine } }
        val said = week.mapIndexed { i, d -> i to d.items.filter { it.mine || !own } }.filter { it.second.isNotEmpty() }.take(2)
        if (said.isEmpty()) return "Önümüzdeki yedi günde yeni bir şey yok"
        fun plain(i: Int, items: List<BellBoxes.Coming>) = short(i, now) + " " + items[0].pick.title + if (items.size > 1) " ve ${items.size - 1} yapım daha" else ""
        val s = SpannableStringBuilder()
        // (The second one only when it is whole.)
        for ((i, items) in if (said.sumOf { (i, l) -> plain(i, l).length + 2 } > LINE) said.take(1) else said) {
            if (s.isNotEmpty()) s.append(", ")
            s.append(short(i, now).let { w -> if (s.isEmpty()) w.replaceFirstChar { it.titlecase(TR) } else w }).append(' ')
            strong(s, items[0].pick.title)
            if (items.size > 1) s.append(" ve ${items.size - 1} yapım daha")
        }
        return s
    }

    private fun strong(s: SpannableStringBuilder, words: String) = s.append(words, StyleSpan(Typeface.BOLD), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)

    /** Under "Hafta sonu": how many came to cinemas this week. */
    fun weekend(films: Int) = if (films > 0) "Vizyonda $films film" else "Film önerileri"

    fun best(films: List<Pick>): CharSequence {
        val p = films.filter { it.imdb > 0 }.maxByOrNull { it.imdb } ?: return films.take(2).joinToString(", ") { it.title }
        return SpannableStringBuilder("En beğenilen: ").also { strong(it, p.title) }.append(String.format(TR, " (IMDb %.1f)", p.imdb))
    }

    /** The two that came last, of two platforms when there are two. */
    fun newest(films: List<Pick>): CharSequence {
        val first = films.firstOrNull() ?: return ""
        val second = films.firstOrNull { it.provider != first.provider } ?: films.getOrNull(1)
        fun plain(p: Pick) = p.title.length + if (p.provider.isEmpty()) 2 else p.provider.length + 6
        val two = listOfNotNull(first, second).takeIf { l -> l.size == 2 && l.sumOf(::plain) + 14 <= LINE } ?: listOf(first)
        val s = SpannableStringBuilder(if (two.size > 1) "Son gelenler: " else "Son gelen: ")
        for ((i, p) in two.withIndex()) {
            if (i > 0) s.append(", ")
            if (p.provider.isNotEmpty()) s.append(TrailerActivity.locative(p.provider)).append(' ')
            strong(s, p.title)
        }
        return s
    }

    fun titles(films: List<Pick>): String = when (films.size) {
        0 -> ""
        1 -> films[0].title
        2 -> "${films[0].title} ve ${films[1].title}"
        else -> "${films[0].title} ve ${films.size - 1} yapım daha"
    }

    /** Where the owner is in a series. */
    fun left(place: SeriesMemory.Place?): String {
        place ?: return "Henüz başlamadın"
        val at = place.at
        val which = if (at.season == place.next.season) "${at.number}. bölüm" else at.label
        return if (place.done) "${which}ü bitirdin" else "${which}de kaldın"
    }
}
