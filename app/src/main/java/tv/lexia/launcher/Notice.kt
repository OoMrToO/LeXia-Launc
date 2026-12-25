package tv.lexia.launcher

/** One thing the bell tells: its page or its film opens with [open]. */
internal class Notice(
    val id: String, val icon: Int, val title: String, val sub: String, val days: Int? = null,
    val pick: Pick? = null, val films: List<Pick> = emptyList(), val tag: String = "",
    val series: Boolean = false, val badge: String = "", val unit: String = "", val hot: Boolean = false,
    val waiting: List<Ep> = emptyList(),
    /** What it is about ([NoticeLog]): a platform's row is about each of its titles. */
    val about: List<String> = listOf(NoticeLog.about(id)),
    /** In the bell without the pink mark: next week's episode is good to know, not news. */
    val quiet: Boolean = false,
    /** An episode is out and waits to be watched. */
    val toWatch: Boolean = false,
    /** Said on its card once it is chosen: where the series was left, the film's day. */
    val note: String = "",
    /** What OK does there ("İzle"); empty: it opens the page. */
    val act: String = "",
    val open: () -> Unit
) {
    /** Not looked at yet: [seen] is what the bell has shown. */
    fun isNew(seen: Map<String, Long>) = !quiet && about.any { it !in seen }

    /** It is said at the top of the home screen: not what has a button there already ("Güncelleme geldi", the Home button's). */
    val drops: Boolean get() = id.substringBefore(':') !in listOf("upd", "home")

    /** For the strip at the top of the home screen: the title's own name, and under it what happened. */
    val said: Pair<String, String> get() {
        val name = pick?.title?.takeIf { it.isNotBlank() && it in title } ?: return title to sub
        val what = title.replaceFirst(name, "").trim(' ', ':', '·')
        // The episode is part of the news; what is said of a film is whole without the rest.
        return name to (if (series && waiting.size <= 1 && sub.isNotBlank() && days != null) "$what  ·  $sub" else if (series && toWatch) "$what  ·  $sub" else what)
    }
}
