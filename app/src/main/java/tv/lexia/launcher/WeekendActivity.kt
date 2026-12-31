package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * Hafta sonu rehberi: what is new this week, page by page like a story. In cinemas, new on the
 * platforms, new episodes over the weekend and LeXia's pick. Opens by itself once a week, on the
 * first visit from Friday evening, and any time from the bell.
 */
class WeekendActivity : Activity() {

    companion object {
        /** Not hidden, with a picture. */
        private fun list(o: JSONObject, name: String): List<Pick> =
            Pick.all(o.optJSONArray(name) ?: return emptyList()).filter { it.title.isNotEmpty() && it.backdrop.isNotEmpty() && !Remote.isHidden(it) }

        /** Out in cinemas this week, or in the next three days. */
        private fun cinema(o: JSONObject) = (list(o, "cinema") + list(o, "soon"))
            .filter { p -> Episodes.daysUntil(p.release)?.let { it in -6..3 } == true }
            .distinctBy { it.key }
            .sortedByDescending { it.imdb }

        /** New on the platforms; the ones chosen in Platformlarım, else all. */
        private fun streaming(o: JSONObject, prefs: Prefs): List<Pick> {
            val mine = prefs.platforms
            val skip = prefs.watched + prefs.disliked.keys
            return list(o, "platforms").filter { it.key !in skip }.mapNotNull { Arrivals.forOwner(it, mine) }
        }

        /** This week's films in cinemas and what is new on the platforms, for the bell; not on the main thread. */
        internal fun week(ctx: Context): Pair<List<Pick>, List<Pick>> {
            val o = try { PickFile.json(ctx) } catch (_: Exception) { null } ?: return emptyList<Pick>() to emptyList()
            Remote.loadSaved(ctx)
            return cinema(o) to streaming(o, Prefs(ctx)).distinctBy { it.key }
        }

        /** The week, Monday to Sunday, so Friday to Sunday share one key. */
        private fun weekKey(): String {
            val c = Calendar.getInstance()
            c.firstDayOfWeek = Calendar.MONDAY
            c.minimalDaysInFirstWeek = 4
            return "${c.getWeekYear()}-${c.get(Calendar.WEEK_OF_YEAR)}"
        }

        /** Friday from 17:00, Saturday or Sunday, and not yet shown this week. */
        fun due(ctx: Context): Boolean {
            val c = Calendar.getInstance()
            val d = c.get(Calendar.DAY_OF_WEEK)
            val weekend = (d == Calendar.FRIDAY && c.get(Calendar.HOUR_OF_DAY) >= 17) || d == Calendar.SATURDAY || d == Calendar.SUNDAY
            return weekend && Prefs(ctx).weekendSeen != weekKey() && !Remote.isOff("weekend")
        }

        /** "Timothée C."; one with a single name keeps it as it is ("Zendaya", not "Zendaya Z."). */
        internal fun shortName(name: String): String {
            val words = name.trim().split(' ').filter { it.isNotEmpty() }
            return if (words.size < 2) name.trim() else words.first() + " " + words.last().take(1) + "."
        }

        /** The plan as it was read last: asked for on every poster the remote comes to. */
        @Volatile private var keptPlan: Triple<String, String, Map<String, Pick>>? = null

        /** The weekend plan's days, in order, with their names. */
        private val planDays = listOf("fri" to "Cuma akşamı", "sat" to "Cumartesi", "sun" to "Pazar")

        /** This week's plan: day ("fri", "sat", "sun") to film; an older week's plan counts as empty. */
        internal fun plan(ctx: Context): Map<String, Pick> {
            val raw = Prefs(ctx).weekendPlan
            val week = weekKey()
            keptPlan?.takeIf { it.first === raw && it.second == week }?.let { return it.third }
            val o = try { JSONObject(raw) } catch (e: Exception) { return emptyMap() }
            if (o.optString("week") != week) return emptyMap()
            val days = o.optJSONObject("days") ?: return emptyMap()
            return planDays.mapNotNull { (d, _) -> days.optJSONObject(d)?.let { j -> d to Pick.from(j) } }.toMap()
                .also { keptPlan = Triple(raw, week, it) }
        }

        private fun savePlan(ctx: Context, plan: Map<String, Pick>, told: String = "") {
            val days = JSONObject()
            for ((d, p) in plan) days.put(d, p.toJson())
            Prefs(ctx).weekendPlan = JSONObject().put("week", weekKey()).put("days", days).put("told", told).toString()
        }

        /**
         * Today's film from the weekend plan, once a day (the home screen says it when it opens):
         * null when there is none or it was already said today.
         */
        fun todayOnce(ctx: Context): String? {
            val day = when (Calendar.getInstance().get(Calendar.DAY_OF_WEEK)) {
                Calendar.FRIDAY -> "fri"
                Calendar.SATURDAY -> "sat"
                Calendar.SUNDAY -> "sun"
                else -> return null
            }
            val plan = plan(ctx)
            val film = plan[day] ?: return null
            val today = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date())
            val told = try { JSONObject(Prefs(ctx).weekendPlan).optString("told") } catch (e: Exception) { "" }
            if (told == today) return null
            savePlan(ctx, plan, today)
            return film.title
        }

        /** How wide a story stands. */
        private const val STORY = 780

        fun open(a: Activity) {
            Prefs(a).weekendSeen = weekKey()
            a.startActivity(Intent(a, WeekendActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private class Item(val film: Pick, val line: String)
    private class Section(val label: String, val title: String, val items: List<Item>, val cover: Boolean = false)

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private val tr = Locale("tr", "TR")
    private var sections: List<Section> = emptyList()
    private var page = 0
    private var shown: Item? = null

    private lateinit var backA: ImageView
    private lateinit var backB: ImageView
    private lateinit var behind: Behind
    private lateinit var segments: LinearLayout
    private lateinit var label: TextView
    private lateinit var heading: TextView
    private lateinit var title: TextView
    private lateinit var meta: TextView
    private lateinit var line: TextView
    private lateinit var about: TextView
    private lateinit var listBtn: LinearLayout
    private lateinit var trailerBtn: LinearLayout
    private lateinit var nextBtn: LinearLayout
    private lateinit var prevBtn: LinearLayout
    /** "İzle": only for what is out to watch (not in cinemas, not the cover). */
    private lateinit var playBtn: TextView
    /** The shown film's own colour (0 until its picture is read). */
    private var tint = 0
    private lateinit var posters: LinearLayout
    private lateinit var text: LinearLayout

    /** The film's silent trailer behind the page, a few seconds after it is chosen. */
    private lateinit var trailerStage: FrameLayout
    private lateinit var trailer: HeroTrailer
    private val trailerSoon = Runnable { startTrailer() }
    private val handler = android.os.Handler(android.os.Looper.getMainLooper())
    private lateinit var logoView: ImageView
    private lateinit var badges: LinearLayout
    private lateinit var whereBadge: TextView
    private lateinit var imdbBadge: LinearLayout
    private lateinit var imdbScore: TextView
    private lateinit var certBadge: TextView
    private lateinit var cast: LinearLayout
    private lateinit var infoBtn: LinearLayout
    private lateinit var planBtn: LinearLayout
    private lateinit var familyBtn: TextView
    /** "Aileyle": only what suits everyone (general audience, 7+, family and animation). */
    private var family = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        // The film list and the watch records read off the main thread.
        PickFile.loadAway(this, { load() }) { got ->
            sections = got
            build()
        }
    }

    private fun build() {
        if (sections.isEmpty()) {
            Glass.toast(this, "Bu hafta için liste henüz hazır değil")
            finish()
            return
        }
        val m = ui.match
        val w = ui.wrap
        val frame = Layers(this, C.BG)
        // As the home screen: the picture at the top right, melting into the page where the words and the posters are.
        val scene = FrameLayout(this)
        HomeLook.scene(scene)
        frame.addView(scene, ui.fl(m, m))
        backA = ImageView(this)
        backB = ImageView(this)
        for (b in listOf(backA, backB)) {
            b.scaleType = ImageView.ScaleType.CENTER_CROP
            b.alpha = 0f
            Fx.grade(b)
            scene.addView(b, ui.fl(m, m))
        }
        trailerStage = FrameLayout(this)
        scene.addView(trailerStage, ui.fl(m, m))
        trailer = HeroTrailer(this, trailerStage)
        val shade = Shade(this, Shades.HOME)
        behind = Behind(this, backA, backB, shade = shade)
        // It ended, or gathers more of itself: the film's picture again, not a dark page.
        trailer.onShowing = { on -> behind.cover(on, if (on) 900 else D.MED) }
        frame.addView(shade, ui.fl(m, m))

        val page = ui.vbox()
        page.clipChildren = false
        page.clipToPadding = false
        page.setPadding(ui.u(TopMenu.SIDE), ui.u(38), ui.u(TopMenu.SIDE), ui.u(40))

        // Top: one segment per page, and the weekend's dates.
        val top = ui.hbox()
        top.gravity = Gravity.CENTER_VERTICAL
        heading = ui.heading("Hafta Sonu", 40)
        top.addView(heading, ui.ll(w, w))
        top.addView(ui.text(datesWords(), 20, C.TEXT2, 600), ui.ll(w, w, left = 18, top = 8))
        segments = ui.hbox()
        top.addView(segments, ui.ll(0, ui.u(5), left = 44, right = 44, weight = 1f))
        familyBtn = ui.iconPill("", R.drawable.ic_family, 52, 19)
        familyBtn.setOnClickListener {
            family = !family
            styleFamily()
            reload()
        }
        top.addView(familyBtn)
        val marathon = ui.iconPill("Fragman maratonu", R.drawable.ic_film, 52, 19)
        marathon.setOnClickListener {
            val films = sections.flatMap { it.items }.map { it.film }.filter { it.trailer.isNotEmpty() }.distinctBy { it.key }
            if (films.isEmpty()) Glass.toast(this, "Bu hafta fragman bulunamadı") else TrailerActivity.marathon(this, films)
        }
        top.addView(marathon)
        styleFamily()
        page.addView(top, ui.ll(m, w))

        text = ui.vbox()
        // The words stand on the buttons, which stay where they are from film to film (25 Aralık).
        text.gravity = Gravity.START or Gravity.BOTTOM
        text.clipChildren = false
        text.clipToPadding = false
        label = HomeLook.eyebrow(ui, "")
        text.addView(label, ui.ll(w, w))
        logoView = ImageView(this)
        logoView.visibility = View.GONE
        text.addView(logoView, ui.ll(w, w, top = 14))
        title = ui.text("", 72, C.TEXT, 800)
        title.letterSpacing = -0.045f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.maxWidth = ui.u(900)
        text.addView(title, ui.ll(w, w, top = 12))
        // Where it is (platform or cinema), IMDb and the age band, as small badges.
        badges = ui.hbox()
        badges.gravity = Gravity.CENTER_VERTICAL
        whereBadge = ui.whereBadge()
        badges.addView(whereBadge, ui.ll(w, w, right = 18))
        imdbBadge = HomeLook.imdb(ui, 0.0)
        imdbScore = imdbBadge.getChildAt(1) as TextView
        badges.addView(imdbBadge, ui.ll(w, w, right = 18))
        certBadge = ui.certBadge()
        badges.addView(certBadge, ui.ll(w, w, right = 18))
        meta = ui.text("", 21, C.TEXT2, 500)
        badges.addView(meta)
        text.addView(badges, ui.ll(w, w, top = 16))
        line = ui.text("", 24, C.TEXT, 600)
        text.addView(line, ui.ll(w, w, top = 14))
        about = ui.text("", 22, C.TEXT2, 400)
        about.maxLines = 2
        about.ellipsize = TextUtils.TruncateAt.END
        about.setLineSpacing(0f, 1.2f)
        text.addView(about, ui.ll(ui.u(STORY), w, top = 12))
        // The leading actors' faces, under the story.
        cast = ui.hbox()
        text.addView(cast, ui.ll(w, w, top = 22))
        // The film's buttons under its words (HomeLook): İzle in its colour, the rest round glass named below.
        val buttons = ui.hbox()
        buttons.clipChildren = false
        buttons.clipToPadding = false
        buttons.gravity = Gravity.CENTER_VERTICAL
        fun round(label: String, icon: Int, go: () -> Unit): LinearLayout {
            val b = HomeLook.round(ui, this, label, icon) { tint }
            b.setOnClickListener { go() }
            return b
        }
        playBtn = HomeLook.play(ui, this, "İzle") { tint }
        playBtn.setOnClickListener { shown?.film?.let { MediaSourcePickerActivity.open(this, it) } }
        trailerBtn = round("Fragman", R.drawable.ic_film) { shown?.film?.let { if (it.hasTrailer) TrailerActivity.open(this, it) } }
        listBtn = round("Listeme ekle", R.drawable.ic_plus) { toggleList() }
        planBtn = round("Programa ekle", R.drawable.ic_calendar) { choosePlanDay() }
        infoBtn = round("Detaylar", R.drawable.ic_info) { shown?.film?.let { Passage.open(this, it) } }
        buttons.addView(playBtn, ui.ll(w, ui.u(HomeLook.CAPSULE), right = 14))
        for (b in listOf(trailerBtn, listBtn, planBtn, infoBtn)) buttons.addView(b, ui.ll(w, w, right = 14))
        text.addView(buttons, ui.ll(w, w, top = 34))
        // As wide as the five buttons: in the words' own 900 the last one was squeezed to a letter a line.
        val tlp = ui.ll(ui.u(1300), 0, weight = 1f, top = 20)
        tlp.gravity = Gravity.START
        page.addView(text, tlp)
        text.addOnLayoutChangeListener { _, _, t, _, b, _, ot, _, ob -> if (b - t != ob - ot) text.post { fitText() } }

        // Below, on the left: the pages (round glass, like the film's), then this page's posters.
        val foot = ui.hbox()
        foot.clipChildren = false
        foot.clipToPadding = false
        foot.gravity = Gravity.CENTER_VERTICAL
        prevBtn = round("Önceki", R.drawable.ic_left) { go(this.page - 1) }
        nextBtn = round("Sonraki", R.drawable.ic_right) { if (this.page < sections.size - 1) go(this.page + 1) else finish() }
        foot.addView(prevBtn, ui.ll(w, w, right = 14))
        foot.addView(nextBtn, ui.ll(w, w, right = 30))

        posters = ui.hbox()
        posters.clipChildren = false
        posters.clipToPadding = false
        posters.setPadding(ui.u(10), ui.u(26), ui.u(10), ui.u(20))
        val scroll = GlideRow(this)
        scroll.isHorizontalScrollBarEnabled = false
        scroll.overScrollMode = View.OVER_SCROLL_NEVER
        scroll.clipChildren = false
        scroll.clipToPadding = false
        Fx.softEdges(scroll, ui)
        scroll.addView(posters)
        foot.addView(scroll, ui.ll(0, w, weight = 1f))
        page.addView(foot, ui.ll(m, w, top = 10))
        Hall(page, dims = false)

        frame.addView(page, ui.fl(m, m))
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        go(0)
        remember()
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.SLOW).start()
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    override fun onResume() {
        super.onResume()
        updateListBtn()
        // Back on the page: the chosen film's trailer comes again after a breath.
        if (::trailer.isInitialized && sections.getOrNull(page)?.cover == false && !Fx.lite && prefs.heroTrailer) {
            handler.removeCallbacks(trailerSoon)
            handler.postDelayed(trailerSoon, 3_000L)
        }
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        // Media keys page through, like a story.
        if (event.action == KeyEvent.ACTION_DOWN) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_MEDIA_NEXT, KeyEvent.KEYCODE_MEDIA_FAST_FORWARD, KeyEvent.KEYCODE_CHANNEL_DOWN -> {
                    if (page < sections.size - 1) go(page + 1)
                    return true
                }
                KeyEvent.KEYCODE_MEDIA_PREVIOUS, KeyEvent.KEYCODE_MEDIA_REWIND, KeyEvent.KEYCODE_CHANNEL_UP -> {
                    if (page > 0) go(page - 1)
                    return true
                }
            }
        }
        return super.dispatchKeyEvent(event)
    }

    /** "14–16 Kasım" for this week's Friday to Sunday. */
    private fun weekendDates(): String {
        val c = Calendar.getInstance()
        while (c.get(Calendar.DAY_OF_WEEK) != Calendar.FRIDAY) c.add(Calendar.DAY_OF_YEAR, if (c.get(Calendar.DAY_OF_WEEK) == Calendar.SATURDAY || c.get(Calendar.DAY_OF_WEEK) == Calendar.SUNDAY) -1 else 1)
        val fri = c.clone() as Calendar
        c.add(Calendar.DAY_OF_YEAR, 2)
        val month = SimpleDateFormat("MMMM", tr)
        return if (fri.get(Calendar.MONTH) == c.get(Calendar.MONTH)) {
            "${fri.get(Calendar.DAY_OF_MONTH)}–${c.get(Calendar.DAY_OF_MONTH)} ${month.format(c.time)}".uppercase(tr)
        } else {
            "${fri.get(Calendar.DAY_OF_MONTH)} ${month.format(fri.time)} – ${c.get(Calendar.DAY_OF_MONTH)} ${month.format(c.time)}".uppercase(tr)
        }
    }

    /** The same, as a name: "14–16 Kasım". */
    private fun datesWords() = weekendDates().split(' ').joinToString(" ") { w -> w.lowercase(tr).replaceFirstChar { it.titlecase(tr) } }

    private fun dayName(date: String): String = when (val d = Episodes.daysUntil(date)) {
        null -> ""
        0 -> "Bugün"
        1 -> "Yarın"
        -1 -> "Dün"
        else -> try {
            SimpleDateFormat("EEEE", tr).format(SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(date)!!)
                .replaceFirstChar { it.titlecase(tr) }
        } catch (e: Exception) {
            if (d < 0) "" else "$d gün sonra"
        }
    }

    /** This week's pages, from the saved film list; empty pages are left out. */
    private fun load(): List<Section> {
        val o = try {
            PickFile.json(this) ?: return emptyList()
        } catch (e: Exception) {
            return emptyList()
        }
        Remote.loadSaved(this)
        fun list(name: String): List<Pick> = list(o, name).filter(::suits)
        val skip = prefs.watched + prefs.disliked.keys
        val out = ArrayList<Section>()
        // Not the same ones every day ([WeekendTurn]); on every page but those that go by a day of their own.
        val seen = WeekendTurn.read(prefs.weekendShown)
        fun turn(films: List<Pick>, fresh: (Pick) -> Boolean = { false }) = WeekendTurn.order(films, seen, fresh = fresh)
        fun justCame(date: String) = Episodes.daysUntil(date)?.let { it in -2..0 } == true

        // In cinemas: out this week, or coming in the next three days.
        val cinema = turn(cinema(o).filter(::suits)) { justCame(it.release) }
            .map { p ->
                val d = Episodes.daysUntil(p.release) ?: 0
                Item(p, if (d > 0) "${dayName(p.release)} vizyonda" else "Bu hafta vizyona girdi")
            }
        if (cinema.isNotEmpty()) out.add(Section("BU HAFTA VİZYONDA", "Sinemada", cinema.take(8)))

        // New on the platforms; the ones chosen in Platformlarım, else all.
        val streaming = turn(streaming(o, prefs).filter(::suits)) { justCame(it.added) }
            // (Its platform has a badge of its own.)
            .map { Item(it, if (it.provider.isEmpty() || Episodes.daysUntil(it.added) == null) "Platformlara yeni geldi" else PlatformMonthActivity.came(it).replaceFirstChar { c -> c.titlecase(tr) }) }
        if (streaming.isNotEmpty()) out.add(Section("PLATFORMLARA YENİ GELENLER", "Platformlarda", streaming.take(10)))

        // New episodes from today to Sunday.
        Episodes.load(o)
        val days = run {
            val c = Calendar.getInstance()
            when (c.get(Calendar.DAY_OF_WEEK)) {
                Calendar.FRIDAY -> 2
                Calendar.SATURDAY -> 1
                Calendar.SUNDAY -> 0
                else -> (Calendar.SUNDAY + 7 - c.get(Calendar.DAY_OF_WEEK)) % 7
            }
        }
        val store = MediaPlaybackStore(this)
        val history = WatchHistory(this)
        // The owner's series first, also those the day's list does not have.
        val episodes = ComingEpisodes(o, prefs, history.entries().map { it.pick }, store).coming(days).sortedBy { if (it.mine) 0 else 1 }.map { e ->
            val what = when {
                e.next.kind == "finale" -> "Sezon finali"
                e.next.kind == "premiere" -> "Yeni sezon"
                e.next.season > 0 && e.next.episode > 0 -> "${e.next.season}. sezon ${e.next.episode}. bölüm"
                else -> "Yeni bölüm"
            }
            Item(e.pick, "$what  ·  ${dayName(e.next.date)}")
        }.filter { it.film.backdrop.isNotEmpty() && suits(it.film) }
        if (episodes.isNotEmpty()) out.add(Section("HAFTA SONU YENİ BÖLÜMLER", "Dizilerde", episodes.take(10)))

        // A series that has finished, short enough for one weekend.
        val all = (list("top10tv") + list("platforms") + list("picks") + list("local")).distinctBy { it.key }
        val above = (cinema.take(8) + streaming.take(10)).mapTo(HashSet()) { it.film.key }
        val finish = turn(all.filter { it.isSeries && it.whole && it.seasons in 1..2 && it.key !in skip && it.key !in above })
            .map { Item(it, "Tamamı yayında  ·  ${it.seasons} sezon") }
        if (finish.isNotEmpty()) out.add(Section("BU HAFTA SONU BİTİR", "Bitir", finish.take(8)))

        // What was left half way: films and series to finish. As the home screen's "Yarım kalanlar", not only what
        // the day's list or Listem has (23 Aralık); without "Eskiler" and what was taken out of it.
        val everything = (all + list("top10") + list("cinema") + prefs.watchlist).distinctBy { it.key }
        val known = history.entries().map { it.pick.key }.toSet()
        val memory = SeriesMemory(store)
        val fuller = everything.associateBy { it.key }
        val going = history.going(store, prefs.contOff).filter { (p, s) -> s != WatchState.ABANDONED || memory.fresh(p) != null }
            .map { (p, _) -> fuller[p.key] ?: p }.filter { it.backdrop.isNotEmpty() }
        val left = (going + everything.filter { it.key !in known }).mapNotNull { p ->
            WatchMarks.of(store, p)?.takeIf { it.fraction != null || it.episode != null }?.let { m ->
                // The episode to go on with was not begun: it is next, not left half way.
                Triple(p, m.at, (if (m.finished) "Sıradaki  ·  " else "Yarım kaldı  ·  ") +
                    (m.episode ?: m.fraction?.let { f -> "%${(f * 100).toInt()} izlendi" }.orEmpty()))
            }
        }.filter { suits(it.first) }.sortedByDescending { it.second }
            .map { (p, _, l) -> Item(p, l) }
        if (left.isNotEmpty()) out.add(Section("YARIM KALANLAR", "Yarım kalanlar", left.take(8)))

        // LeXia's pick: well rated films and series of all of today's lists, not yet watched and on no page before.
        above += (finish.take(8) + left.take(8)).map { it.film.key }
        val picks = turn((list("picks") + all + list("top10")).distinctBy { it.key }
            .filter { it.key !in skip && it.key !in above && it.imdb >= 7.0 && (Episodes.daysUntil(it.release) ?: 0) <= 0 })
            .map { Item(it, if (it.isSeries) "LeXia'nın hafta sonu dizisi" else "LeXia'nın hafta sonu filmi") }
        if (picks.isNotEmpty()) out.add(Section("HAFTA SONU ÖNERİMİZ", "Önerimiz", picks.take(8)))

        // The weekend plan, last: Friday evening, Saturday, Sunday.
        val plan = plan(this)
        val planned = planDays.mapNotNull { (d, name) -> plan[d]?.let { Item(it, name) } }
        if (planned.isNotEmpty()) out.add(Section("HAFTA SONU PROGRAMIN", "Programın", planned))

        if (out.isEmpty()) return out
        // The cover: the weekend's dates, what is in it, the week's biggest film behind.
        val films = cinema.size + streaming.count { !it.film.isSeries }
        val shows = episodes.size + streaming.count { it.film.isSeries }
        val summary = listOfNotNull(
            "$films yeni film".takeIf { films > 0 },
            "$shows yeni bölüm ve dizi".takeIf { shows > 0 },
            "${finish.size} bitirilecek dizi".takeIf { finish.isNotEmpty() }
        ).joinToString("  ·  ")
        // The best of those that stand first today, not of all of them: that was the same film for weeks.
        val star = out.map { it.items.first() }.maxByOrNull { it.film.imdb } ?: return out
        val highlights = out.map { it.items.first() }.distinctBy { it.film.key }
        out.add(0, Section("BU HAFTA SONU", "Kapak", listOf(Item(star.film, summary)) + highlights.filter { it.film.key != star.film.key }, cover = true))
        return out
    }

    /** What the pages hold today has been shown: it steps back in the days to come. */
    private fun remember() {
        val keys = sections.filter { !it.cover }.flatMap { it.items }.map { it.film.key }.distinct()
        val kept = prefs
        Perf.later("weekend-shown") { kept.weekendShown = WeekendTurn.add(kept.weekendShown, keys) }
    }

    /** "Aileyle" on: nothing frightening or violent, only what suits everyone. */
    private fun suits(p: Pick): Boolean {
        if (!family) return true
        fun has(vararg w: String) = p.genres.any { g -> val l = g.lowercase(tr); w.any { it in l } }
        if (has("korku", "gerilim", "suç", "savaş")) return false
        return p.cert == "Genel" || p.cert == "7+" || has("aile", "animasyon", "çocuk")
    }

    private fun styleFamily() {
        familyBtn.text = if (family) "Aileyle" else "Aile modu"
        ui.setPillIcon(familyBtn, if (family) R.drawable.ic_check else R.drawable.ic_family)
        (familyBtn.layoutParams as? LinearLayout.LayoutParams)?.rightMargin = ui.u(14)
    }

    /** The pages again (family switched, plan changed), staying on the same page where it still is. */
    private fun reload() {
        val turn = ++reloads
        // A press never waits for the lists: they are gone through away from the screen.
        PickFile.loadAway(this, { load() }) { again ->
            if (turn != reloads) return@loadAway
            if (again.isEmpty()) {
                Glass.toast(this, "Aileyle izlenecek bir şey bulunamadı")
                family = false
                styleFamily()
                return@loadAway
            }
            val keep = sections.getOrNull(page)?.title
            sections = again
            val i = sections.indexOfFirst { it.title == keep }.takeIf { it >= 0 } ?: 0
            // The remote may have gone down to a poster meanwhile: those are made anew.
            go(i, focusNext = posters.hasFocus())
        }
    }

    /** Counts the reloads: only the last one's lists are shown. */
    private var reloads = 0

    /** "Programa ekle": the chosen film goes to Friday evening, Saturday or Sunday. */
    private fun choosePlanDay() {
        val film = shown?.film ?: return
        val plan = plan(this).toMutableMap()
        val current = plan.entries.firstOrNull { it.value.key == film.key }?.key
        val rows = planDays.map { (d, name) -> name to (plan[d]?.title?.takeIf { d != current }.orEmpty()) } +
            listOfNotNull(("Programdan çıkar" to "").takeIf { current != null })
        Dialogs.list(this, "Programa ekle", rows, film.title, R.drawable.ic_calendar, planDays.indexOfFirst { it.first == current }) { i ->
            if (i < planDays.size) {
                plan.entries.removeAll { it.value.key == film.key }
                plan[planDays[i].first] = film
                Glass.toast(this, "${planDays[i].second}: ${film.title}")
            } else {
                plan.entries.removeAll { it.value.key == film.key }
            }
            savePlan(this, plan)
            updatePlanBtn()
            reload()
        }
    }

    private fun updatePlanBtn() {
        if (!::planBtn.isInitialized) return
        val film = shown?.film
        val day = film?.let { f -> plan(this).entries.firstOrNull { it.value.key == f.key }?.key }
        day?.let { d -> HomeLook.relabel(planBtn, planDays.first { it.first == d }.second, R.drawable.ic_check) }
            ?: HomeLook.relabel(planBtn, "Programa ekle", R.drawable.ic_calendar)
    }

    /** The chosen film's silent trailer, after a few seconds on it. */
    private fun startTrailer() {
        val p = shown?.film ?: return
        if (sections.getOrNull(page)?.cover == true || Fx.lite || !prefs.heroTrailer || !hasWindowFocus()) return
        val key = p.homeTrailer
        if (key.isBlank()) return
        trailer.sound = false
        trailer.start(key, p)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(trailerSoon)
        if (::trailer.isInitialized) trailer.stop()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        if (::trailer.isInitialized) trailer.release()
        super.onDestroy()
    }

    /** Shows page [i]: the segments, the posters and the first film. */
    private fun go(i: Int, focusNext: Boolean = true) {
        if (i !in sections.indices) return
        page = i
        val s = sections[i]
        segments.removeAllViews()
        for (k in sections.indices) {
            val seg = View(this)
            seg.background = ui.round(if (k < i) Color.WHITE else if (k == i) C.LIME else Color.argb(60, 255, 255, 255), 3)
            segments.addView(seg, ui.ll(0, ui.match, weight = 1f, right = if (k < sections.size - 1) 8 else 0))
        }
        label.text = s.label
        prevBtn.visibility = if (i > 0) View.VISIBLE else View.GONE
        HomeLook.relabel(nextBtn, when {
            s.cover -> "Başla"
            i < sections.size - 1 -> "Sonraki · ${i + 2}/${sections.size}"
            else -> "Bitir"
        }, if (i < sections.size - 1) R.drawable.ic_right else R.drawable.ic_check)
        posters.removeAllViews()
        for (item in s.items) posters.addView(poster(item))
        show(s.items.first(), force = true)
        if (focusNext) nextBtn.requestFocus()
    }

    private fun poster(item: Item): View {
        val cw = 150
        val card = FrameLayout(this)
        card.isFocusable = true
        card.isClickable = true
        card.background = ui.round(C.CARD, D.CARD)
        card.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        card.addView(img, ui.fl(ui.match, ui.match))
        Img.poster(this, ui, item.film, ui.u(cw), img)
        val fx = Fx.decorate(ui, card, D.CARD)
        card.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.1f, 30)
            fx(f)
            if (f) show(item)
        }
        card.setOnClickListener { DetailActivity.grow(this, item.film, card) }
        card.layoutParams = ui.ll(ui.u(cw), ui.u(cw * 3 / 2), right = 26)
        return card
    }

    /** The page has turned: its words are still to slide in. */
    private var turned = false
    private val words = Words { listOf(title, logoView, badges, meta, line, about, cast) }

    /** Puts [item] in the large picture and the text. */
    private fun show(item: Item, force: Boolean = false) {
        if (!force && shown === item) return
        shown = item
        val p = item.film
        val cover = sections.getOrNull(page)?.cover == true && sections[page].items.firstOrNull() === item
        handler.removeCallbacks(trailerSoon)
        trailer.stop()
        logoAsk++
        if (!cover && !Fx.lite && prefs.heroTrailer && p.homeTrailer.isNotBlank()) handler.postDelayed(trailerSoon, 3_000L)
        if (force) {
            turned = true
            text.animate().cancel()
            text.alpha = 0f
        }
        words.put(wait = behind.turns(p.backdrop)) {
            LogoName.name(title, logoView)
            if (cover) {
                // The cover: the weekend's dates big, what is in it, the week's film behind.
                title.text = datesWords()
                badges.visibility = View.GONE
                line.text = item.line
                HomeLook.story(about, "Bu hafta neler var, sayfa sayfa. Beğendiğini Programa ekle; o gün ana ekran hatırlatır.", ui.u(STORY))
                about.visibility = View.VISIBLE
                cast.removeAllViews()
            } else {
                title.text = p.title
                loadLogo(p)
                badges.visibility = View.VISIBLE
                val where = when {
                    item.line.contains("vizyon") -> ""
                    p.provider.isNotEmpty() -> p.provider
                    else -> p.where.firstOrNull()
                }
                ui.setWhere(whereBadge, where)
                imdbBadge.visibility = if (p.imdb > 0) View.VISIBLE else View.GONE
                imdbScore.text = String.format(tr, "%.1f", p.imdb)
                certBadge.text = p.cert
                certBadge.visibility = if (p.cert.isEmpty()) View.GONE else View.VISIBLE
                meta.text = p.details(2)
                meta.visibility = if (meta.text.isNullOrBlank()) View.GONE else View.VISIBLE
                line.text = item.line
                HomeLook.story(about, p.overview, ui.u(STORY))
                about.visibility = if (p.overview.isEmpty()) View.GONE else View.VISIBLE
                showCast(p)
            }
            for (b in listOf(trailerBtn, planBtn, listBtn, infoBtn)) b.visibility = if (cover) View.GONE else View.VISIBLE
            if (!cover && !p.hasTrailer) trailerBtn.visibility = View.GONE
            // Out to watch: İzle first; in cinemas (or the cover) it stays away.
            playBtn.visibility = if (cover || item.line.contains("vizyon") || p.id <= 0 || Cinemas.only(this, p)) View.GONE else View.VISIBLE
            updateListBtn()
            updatePlanBtn()
            fitText()
            // A new page's words slide in, with their picture.
            if (turned) {
                turned = false
                text.translationX = ui.uf(30)
                text.animate().alpha(1f).translationX(0f).setDuration(D.SLOW).start()
            }
        }
        behind.film(p.backdrop) { v, small ->
            words.now { applyTint(behind.tone) }
            if (v == null) return@film
            // It settles as it comes in; the sharp one goes on from where its small copy is.
            val from = if (Fx.lite) 1f else small?.scaleX ?: 1.04f
            v.animate().cancel()
            v.scaleX = from
            v.scaleY = from
            if (from != 1f) v.animate().scaleX(1f).scaleY(1f).setDuration(900).start()
        }
    }

    /** Counts the films shown, so a late logo is not put over another one's words. */
    private var logoAsk = 0

    private fun loadLogo(p: Pick) {
        val ask = logoAsk
        // The week's cover may show the same film's picture with its own words: not over those.
        LogoName.of(this, ui, p, title, logoView, LogoName.Place.LIST, on = { !isFinishing && shown?.film?.key == p.key && logoAsk == ask }) { fitText() }
    }

    /** Up to five leading actors: a round photo and the name; OK opens their page. */
    private fun showCast(p: Pick) {
        cast.removeAllViews()
        for (c in p.cast.filter { it.photo.isNotEmpty() }.take(5)) {
            val col = ui.vbox()
            col.gravity = Gravity.CENTER_HORIZONTAL
            val face = FrameLayout(this)
            val disc = GradientDrawable()
            disc.shape = GradientDrawable.OVAL
            disc.setColor(Color.argb(40, 255, 255, 255))
            face.background = disc
            face.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
            face.clipToOutline = true
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            face.addView(img, ui.fl(ui.match, ui.match))
            Img.load(this, "w185", c.photo, ui.u(84), img)
            col.addView(face, ui.ll(ui.u(84), ui.u(84)))
            val name = ui.text(shortName(c.name), 15, C.TEXT2, 600)
            name.maxLines = 1
            name.ellipsize = android.text.TextUtils.TruncateAt.END
            col.addView(name, ui.ll(ui.wrap, ui.wrap, top = 8))
            cast.addView(col, ui.ll(ui.u(110), ui.wrap, right = 12))
        }
        cast.visibility = if (cast.childCount > 0) View.VISIBLE else View.GONE
    }

    /** Its buttons always keep their names: a long name or a tall logo gets smaller, then the story shorter (24 Aralık). */
    private fun fitText() {
        about.maxLines = 2
        cast.visibility = if (cast.childCount > 0) View.VISIBLE else View.GONE
        // The room between the lines: the whole of it, or a little less before the name gets smaller.
        fun gaps(part: Float) {
            for ((v, top) in listOf(logoView to 14, badges to 16, line to 14, about to 12, cast to 22, playBtn.parent as View to 34))
                (v.layoutParams as LinearLayout.LayoutParams).topMargin = ui.u(top * part)
        }
        gaps(1f)
        HomeLook.fit(text, title, tint, logoView, listOf({ about.maxLines = 1 }, { cast.visibility = View.GONE }), first = listOf({ gaps(0.75f) }, { gaps(0.5f) }))
    }

    /** The shown film's picture is in: its name fits the room it has. */
    private fun applyTint(c: Int) {
        tint = c
        fitText()
        HomeLook.stylePlay(ui, playBtn, c)
    }

    private fun inList(): Boolean = shown?.let { s -> prefs.watchlist.any { it.key == s.film.key } } == true

    private fun updateListBtn() {
        if (!::listBtn.isInitialized) return
        HomeLook.relabel(listBtn, if (inList()) "Listemde" else "Listeme ekle", if (inList()) R.drawable.ic_check else R.drawable.ic_plus)
    }

    private fun toggleList() {
        val film = shown?.film ?: return
        val list = prefs.watchlist
        prefs.watchlist = if (inList()) list.filter { it.key != film.key } else listOf(film) + list
        updateListBtn()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
