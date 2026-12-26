package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.util.Locale

/**
 * "Platformlara yeni gelenler": what came to Turkey's platforms in the last 30 days (pick.py reads every
 * catalog daily), all together ("Tümü"), one platform at a time, and what is announced ("Yakında"). The
 * platform is only information: every title opens its page in LeXia and plays from its sources
 * (TV, 25 Kasım: no subscription advice, no platform app). Was "Bu ay hangi platform?".
 */
class PlatformMonthActivity : Activity() {

    companion object {
        internal fun validPlatform(name: String) = PlatformCatalog.valid(name)

        fun open(a: Activity) {
            a.startActivity(Intent(a, PlatformMonthActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        private var lists: Pair<Long, JSONObject>? = null

        /**
         * pick.json's two platform lists only, kept until the file changes: the bell's menu asked for
         * them on the main thread and read the whole 3 MB file each time it opened.
         */
        @Synchronized
        private fun platformLists(ctx: Context): JSONObject {
            val file = java.io.File(ctx.filesDir, "pick.json")
            val stamp = file.lastModified()
            lists?.takeIf { it.first == stamp && stamp != 0L }?.let { return it.second }
            val o = PickFile.json(ctx) ?: throw java.io.FileNotFoundException("pick.json")
            val small = JSONObject()
            for (k in listOf("platforms", "platform_soon")) o.optJSONArray(k)?.let { small.put(k, it) }
            o.optJSONObject("platform_logos")?.let { l ->
                HomeLook.moreLogos = l.keys().asSequence().mapNotNull { k -> l.optString(k).takeIf { it.startsWith("/") }?.let { k to it } }.toMap()
            }
            lists = stamp to small
            return small
        }

        /** Platform name to today's new titles there ("Platformlarda yeni"), most first. */
        fun fresh(ctx: Context): List<Pair<String, List<Pick>>> = try {
            val a = platformLists(ctx).optJSONArray("platforms")
            val by = LinkedHashMap<String, MutableList<Pick>>()
            val format = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                timeZone = java.util.TimeZone.getTimeZone("Europe/Istanbul")
            }
            val through = format.format(java.util.Date())
            val from = java.util.Calendar.getInstance(java.util.TimeZone.getTimeZone("Europe/Istanbul")).apply {
                add(java.util.Calendar.DAY_OF_YEAR, -29)
            }.let { format.format(it.time) }
            // Each platform's own: a title new on two of them stands under both.
            for (p in Pick.all(a).flatMap(Arrivals::each)) {
                // No day: already on the platform when LeXia began reading it, and out in the last 30 days.
                if (validPlatform(p.provider) && p.poster.isNotBlank() && (p.added.isBlank() || p.added in from..through)) {
                    by.getOrPut(p.provider) { ArrayList() }.add(p)
                }
            }
            by.entries.sortedWith(compareBy({ -it.value.size }, { it.key }))
                .map { it.key to newestFirst(it.value.distinctBy { p -> p.key }) }
        } catch (_: Exception) {
            emptyList()
        }

        /** Those lists in one, latest first: what is new to an owner of [mine], once each, under his platform. */
        internal fun together(lists: List<Pair<String, List<Pick>>>, mine: Set<String>): List<Pick> =
            newestFirst(lists.flatMap { it.second }.distinctBy { it.key }.mapNotNull { Arrivals.forOwner(it, mine) })

        const val ALL = "Tümü"
        const val SOON = "Yakında"

        internal fun newestFirst(list: List<Pick>): List<Pick> =
            list.sortedWith(compareByDescending<Pick> { it.added }.thenByDescending { it.release })

        /** Announced on the platforms in the next 60 days (new series, new seasons), soonest first. */
        fun soon(ctx: Context): List<Pick> = try {
            val a = platformLists(ctx).optJSONArray("platform_soon")
            Pick.all(a).flatMap(Arrivals::each)
                .filter { validPlatform(it.provider) && it.poster.isNotBlank() && (Episodes.daysUntil(it.added) ?: -1) >= 0 }
                .distinctBy { it.key + it.provider }
                .sortedBy { it.added }
        } catch (_: Exception) {
            emptyList()
        }

        /** "Netflix · 3 gün önce geldi", "Disney+ · Yeni sezon · 20 Aralık'ta", "Netflix · Yeni dizi · yarın". */
        internal fun line(p: Pick): String = "${p.provider}  ·  ${came(p)}"

        /** "3 gün önce geldi", "Yeni sezon · 20 Aralık'ta", "Yeni dizi · yarın". */
        internal fun came(p: Pick): String {
            val d = Episodes.daysUntil(p.added)
            val tr = Locale("tr", "TR")
            val date = runCatching {
                java.text.SimpleDateFormat("d MMMM", tr).format(java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(p.added)!!)
            }.getOrNull()
            return when {
                d == null -> if (p.newSeason) "Yeni sezon" else "Son 30 günde"
                d > 0 -> (if (p.newSeason) "Yeni sezon" else "Yeni dizi") + " · " + when (d) {
                    1 -> "yarın"
                    else -> date?.let { TrailerActivity.locative(it) } ?: "$d gün sonra"
                }
                else -> (if (p.newSeason) "Yeni sezon · " else "") + when (-d) {
                    0 -> "bugün geldi"
                    1 -> "dün geldi"
                    else -> "${-d} gün önce geldi"
                }
            }
        }

        /** Platform name to the Listem films found there; free ones under "" ; with nothing known left out. */
        fun tally(ctx: Context): Triple<List<Pair<String, List<Pick>>>, List<Pick>, Int> {
            val prefs = Prefs(ctx)
            val today = HashMap<String, Pick>()
            try {
                val o = PickFile.json(ctx) ?: throw IllegalStateException()
                for (n in listOf("picks", "platforms", "top10", "top10tv", "cinema", "soon", "local", "history")) {
                    val a = o.optJSONArray(n) ?: continue
                    for (p in Pick.all(a)) {
                        if (!today.containsKey(p.key) || p.provider.isNotEmpty()) today[p.key] = p
                    }
                }
            } catch (e: Exception) {
            }
            val by = LinkedHashMap<String, MutableList<Pick>>()
            val free = ArrayList<Pick>()
            var unknown = 0
            val watched = prefs.watched
            for (saved in prefs.watchlist.filter { it.key !in watched }) {
                val p = today[saved.key] ?: saved
                val names = (listOfNotNull(p.provider.takeIf { it.isNotEmpty() }) + p.where).distinct()
                when {
                    names.isEmpty() -> unknown++
                    else -> for (n in names) by.getOrPut(n) { ArrayList() }.add(p)
                }
            }
            val ranked = by.entries.sortedWith(compareBy({ -it.value.size }, { it.key })).map { it.key to it.value.toList() }
            return Triple(ranked, free, unknown)
        }
    }

    private lateinit var ui: Ui
    private lateinit var body: LinearLayout
    /** The posters past the screen's edge. */
    private lateinit var later: LaterCards
    /** The platforms on top, each with what lights it or puts it out; they stay when another is chosen. */
    private val chips = ArrayList<Pair<View, (Boolean) -> Unit>>()
    /** Platform to its new titles (today's "Platformlarda yeni"), the platform with most first. */
    private var fresh: List<Pair<String, List<Pick>>> = emptyList()
    /** Platform to the Listem films found there. */
    private var listed: Map<String, List<Pick>> = emptyMap()
    private var at = 0

    private val playback by lazy { MediaPlaybackStore(this) }
    private var seenChanges = MediaPlaybackStore.changes
    /** Titles marked "İzledim", for the posters. */
    private var watchedKeys: Set<String> = emptySet()

    override fun onResume() {
        super.onResume()
        // Back from the player or a film's page: the posters say what was watched since.
        val watched = Prefs(this).watched
        if (MediaPlaybackStore.changes == seenChanges && watched == watchedKeys) return
        seenChanges = MediaPlaybackStore.changes
        watchedKeys = watched
        WatchMarks.dressAgain(ui, body, playback, watched)
    }

    private val tr = Locale("tr", "TR")

    /** The chosen film's picture behind the page, softly changing as the remote moves. */
    internal lateinit var backdrop: ImageView
        private set
    private lateinit var shade: Shade
    private val pictureSoon = android.os.Handler(android.os.Looper.getMainLooper())
    /** The chosen film's colour (0 until its picture is here): its name, İzle, the label. */
    internal var tone = 0
        private set
    private var heroTitle: TextView? = null
    private var heroPlay: TextView? = null
    private var heroWhere: TextView? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.parseColor("#0A0B10"))
        backdrop = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            Fx.grade(this)
        }
        frame.addView(backdrop, ui.fl(ui.match, ui.match))
        // As the home screen (HomeLook): dark from the right, where the words stand, and from below.
        shade = Shade(this, Shades.PLATFORMS)
        frame.addView(shade, ui.fl(ui.match, ui.match))
        body = ui.vbox()
        body.setPadding(ui.u(110), ui.u(56), ui.u(110), ui.u(50))
        body.clipChildren = false
        body.clipToPadding = false
        frame.addView(body, ui.fl(ui.match, ui.match))
        Hall(body, dims = false)
        setContentView(frame)
        // The page paints its own ground: the window's black under it was drawn again every frame.
        window.setBackgroundDrawable(null)
        later = LaterCards(frame)
        Sound.attach(this)
        // The list is read off the main thread: the page opens at once.
        Thread {
            val byPlatform = fresh(this)
            val coming = soon(this)
            val f = buildList {
                if (byPlatform.size > 1) together(byPlatform, emptySet()).takeIf { it.isNotEmpty() }?.let { add(ALL to it) }
                addAll(byPlatform)
                if (coming.isNotEmpty()) add(SOON to coming)
            }
            val l = tally(this).first.toMap()
            // The platforms' logos come before the page shows: the chips open with them, not with
            // their names first (TV, 13 Aralık: "logolar geç yükleniyor").
            val logoWidth = ui.u(150)
            val logos = f.mapNotNull { (n, _) -> HomeLook.platformLogo(n)?.first }.distinct().mapNotNull { path ->
                val url = "https://image.tmdb.org/t/p/w300$path"
                if (Img.cached(url, logoWidth) != null) null
                else Img.fetch(url, logoWidth, false) { !isFinishing }?.let { url to it }
            }
            runOnUiThread {
                for ((url, bmp) in logos) Img.keep(url, bmp, logoWidth)
                if (isFinishing) return@runOnUiThread
                fresh = f
                listed = l
                show()
            }
        }.start()
        frame.alpha = 0f
        frame.animate().alpha(1f).setDuration(D.MED).start()
    }

    /** Each platform's own colour, as on the where badge. */
    private fun colorOf(name: String): Int {
        val t = TextView(this)
        ui.setWhere(t, name)
        return ((t.background as? GradientDrawable)?.color?.defaultColor) ?: Color.parseColor("#8A6CFF")
    }

    private fun show() {
        later.clear()
        (body.parent as View).setBackgroundColor(Color.parseColor("#0A0B10"))
        // Another platform: the page's name and the platforms stay, what is under them changes.
        val again = chips.isNotEmpty()
        if (again) while (body.childCount > 2) body.removeViewAt(body.childCount - 1)
        else {
            body.removeAllViews()
            body.addView(ui.label("PLATFORMLARA SON 30 GÜNDE GELENLER"))
        }
        if (fresh.isEmpty()) {
            body.addView(ui.text("Yeni gelen yapım bulunamadı.", 68, C.TEXT, 800), ui.ll(ui.wrap, ui.wrap, top = 14))
            val l = ui.text("Liste her gün yenilenir.", 28, C.TEXT2, 400)
            body.addView(l, ui.ll(ui.wrap, ui.wrap, top = 14))
            val back = ui.pill("Ana ekrana dön", 64, 23, primary = true)
            back.setOnClickListener { finish() }
            body.addView(back, ui.ll(ui.wrap, ui.u(64), top = 40))
            back.requestFocus()
            return
        }
        at = at.coerceIn(0, fresh.size - 1)
        val (name, films) = fresh[at]
        if (again) chips.forEachIndexed { i, (_, light) -> light(i == at) } else addPlatforms()

        // The chosen film, centred on the right: where it came, its name in its light, İzle and round buttons.
        val hero = ui.vbox()
        // The words stand on the buttons, which stay where they are from film to film (25 Aralık).
        hero.gravity = android.view.Gravity.CENTER_HORIZONTAL or android.view.Gravity.BOTTOM
        hero.clipChildren = false
        hero.clipToPadding = false
        // Where it came and when (the page's own name stands at the top).
        val where = ui.label("")
        hero.addView(where, ui.ll(ui.wrap, ui.wrap))
        val title = ui.text("", 76, C.TEXT, 800)
        title.letterSpacing = -0.02f
        title.gravity = android.view.Gravity.CENTER
        title.maxLines = 2
        title.ellipsize = android.text.TextUtils.TruncateAt.END
        val logo = ImageView(this)
        logo.visibility = View.GONE
        hero.addView(logo, ui.ll(ui.wrap, ui.wrap, top = 16))
        hero.addView(title, ui.ll(ui.wrap, ui.wrap, top = 12))
        val meta = ui.hbox()
        meta.gravity = android.view.Gravity.CENTER_VERTICAL
        hero.addView(meta, ui.ll(ui.wrap, ui.wrap, top = 16))
        val buttons = ui.hbox()
        buttons.gravity = android.view.Gravity.TOP
        buttons.clipChildren = false
        buttons.clipToPadding = false
        var shown: Pick = films.first()
        val play = HomeLook.play(ui, this, "İzle") { tone }
        play.setOnClickListener { Cinemas.play(this, shown) }
        buttons.addView(play, ui.ll(ui.wrap, ui.u(76), right = 14))
        fun round(label: String, icon: Int, go: () -> Unit): LinearLayout {
            val b = HomeLook.round(ui, this, label, icon) { tone }
            b.setOnClickListener { go() }
            buttons.addView(b, ui.ll(ui.wrap, ui.wrap, left = 8, right = 8))
            return b
        }
        fun hasTrailer(p: Pick) = p.trailer.isNotEmpty() || p.trailers.isNotEmpty() || StreailerTrailers.cached(p) != null
        val trailer = round("Fragman", R.drawable.ic_film) { if (hasTrailer(shown)) TrailerActivity.open(this, shown) }
        val prefs = Prefs(this)
        fun inList() = prefs.watchlist.any { it.key == shown.key }
        lateinit var list: LinearLayout
        fun listLook() = HomeLook.relabel(list, if (inList()) "Listemde" else "Listeme ekle", if (inList()) R.drawable.ic_check else R.drawable.ic_plus)
        list = round("Listeme ekle", R.drawable.ic_plus) {
            val l = prefs.watchlist
            prefs.watchlist = if (inList()) l.filter { it.key != shown.key } else listOf(shown) + l
            listLook()
        }
        // Still to come ("Yakında"): the bell says so on the day it arrives.
        fun reminded() = prefs.isReminded(shown)
        lateinit var remind: LinearLayout
        fun remindLook() = HomeLook.relabel(remind, if (reminded()) "Hatırlatılacak" else "Hatırlat", if (reminded()) R.drawable.ic_check else R.drawable.ic_bell)
        remind = round("Hatırlat", R.drawable.ic_bell) {
            val on = reminded()
            if (on) prefs.dropReminder(shown) else prefs.platReminders = prefs.platReminders + shown
            remindLook()
            Glass.toast(this, if (on) "Hatırlatma kaldırıldı" else "Geldiği gün haber vereceğim")
        }
        round("Detaylar", R.drawable.ic_info) { Passage.open(this, shown, full = true) }
        hero.addView(buttons, ui.ll(ui.wrap, ui.wrap, top = 32))
        val hlp = ui.ll(ui.u(900), 0, weight = 1f)
        hlp.gravity = android.view.Gravity.END
        body.addView(hero, hlp)
        heroTitle = title
        lines = listOf(where, title, logo, meta)
        heroPlay = play
        heroWhere = where

        // Its new titles: the chosen one goes up into the words above; OK opens its page.
        val posters = ui.hbox()
        posters.clipChildren = false
        posters.clipToPadding = false
        posters.setPadding(ui.u(6), ui.u(24), ui.u(60), ui.u(10))
        val row = GlideRow(this)
        row.isHorizontalScrollBarEnabled = false
        row.clipChildren = false
        row.clipToPadding = false
        Fx.softEdges(row, ui)
        row.addView(posters)
        body.addView(row, ui.ll(ui.match, ui.wrap, top = 10))
        // The film's buttons sit on the right, between the chips and the posters on the left: ▲ from a
        // poster and ▼ from a chip go to them (straight up or down they would be passed by).
        for (i in 0 until buttons.childCount) buttons.getChildAt(i).id = View.generateViewId()
        fun linkButtons() {
            val first = (0 until buttons.childCount).map { buttons.getChildAt(it) }.firstOrNull { it.visibility == View.VISIBLE } ?: return
            for (i in 0 until posters.childCount) posters.getChildAt(i).nextFocusUpId = first.id
            for ((chip, _) in chips) chip.nextFocusDownId = first.id
            val firstPoster = posters.getChildAt(0) ?: return
            if (firstPoster.id == View.NO_ID) firstPoster.id = View.generateViewId()
            for (i in 0 until buttons.childCount) buttons.getChildAt(i).nextFocusDownId = firstPoster.id
        }
        fun choose(p: Pick) {
            shown = p
            words.put(wait = p.backdrop.isNotBlank() && backdrop.drawable != null && backdrop.alpha > 0f && pictureOf != p.backdrop) { waited ->
                title.text = p.title
                LogoName.of(this, ui, p, title, logo, LogoName.Place.LIST, after = if (waited) 0L else LogoName.REST_MS, on = { !isFinishing && shown.key == p.key })
                meta.removeAllViews()
                if (p.imdb > 0) meta.addView(HomeLook.imdb(ui, p.imdb), ui.ll(ui.wrap, ui.wrap, right = 20))
                where.text = capitals(line(p))
                meta.addView(ui.text(listOfNotNull(p.year.takeIf { it.isNotBlank() }, p.genreWords(2).takeIf { it.isNotBlank() }).joinToString("  ·  "), 22, C.TEXT2, 500))
                // The new film never wears the last one's colour, not even until its picture comes.
                paintTone(0)
            }
            trailer.visibility = if (hasTrailer(p)) View.VISIBLE else View.GONE
            // No Turkish or English trailer in the list (an Italian film, TV 17 Aralık): the trailer
            // add-on, then the film's own-language one, looked up in the background.
            if (trailer.visibility != View.VISIBLE) Thread {
                val found = try { StreailerTrailers.lookup(p) } catch (_: Exception) { null }
                val full = if (found != null || p.id <= 0) null
                    else try { TmdbDiscover.complete(p)?.takeIf { it.trailer.isNotEmpty() } } catch (_: Exception) { null }
                if (found == null && full == null) return@Thread
                runOnUiThread {
                    if (isFinishing || isDestroyed || shown.key != p.key) return@runOnUiThread
                    if (full != null) shown = full
                    trailer.visibility = View.VISIBLE
                    linkButtons()
                }
            }.apply { isDaemon = true }.start()
            HomeLook.forFilm(ui, play, p, tone)
            play.visibility = if (p.id > 0) View.VISIBLE else View.GONE
            remind.visibility = if ((Episodes.daysUntil(p.added) ?: -1) > 0) View.VISIBLE else View.GONE
            if (remind.visibility == View.VISIBLE) remindLook()
            listLook()
            showPicture(p)
            linkButtons()
        }
        fun add(p: Pick) {
            val v = poster(p)
            val glow = (v.getTag(R.id.lexia_anim) as? (Boolean) -> Unit)
            v.setOnFocusChangeListener { _, f ->
                ui.lift(v, f, 1.08f)
                glow?.invoke(f)
                if (f && shown !== p) choose(p)
            }
            v.setOnClickListener { DetailActivity.grow(this, p, v) }
            posters.addView(v)
        }
        // What the screen's width shows at once, the rest a little later (24 Aralık).
        later.row(posters, first = 12, ahead = 5, films.take(30).map { p -> { add(p); if (posters.childCount > 12) linkButtons() } })
        choose(films.first())
        (chips.getOrNull(at)?.first ?: posters.getChildAt(0))?.requestFocus()
    }

    /** Top: the platforms as dark glass chips with their logo (as Keşfet's), the chosen one lit. */
    private fun addPlatforms() {
        val tabs = ui.hbox()
        tabs.clipChildren = false
        tabs.clipToPadding = false
        tabs.setPadding(ui.u(4), ui.u(14), ui.u(40), ui.u(14))
        fresh.forEachIndexed { i, (n, list) ->
            val chip = platformChip(n, list.size, i == at)
            chip.first.setOnClickListener {
                if (i == at) return@setOnClickListener
                val way = if (i > at) 1 else -1
                at = i
                TabFlow.turn(body, way, keep = 2) { show() }
            }
            tabs.addView(chip.first, ui.ll(ui.wrap, ui.u(70), right = 16))
            chips.add(chip)
        }
        val tabScroll = GlideRow(this)
        tabScroll.isHorizontalScrollBarEnabled = false
        tabScroll.clipChildren = false
        tabScroll.clipToPadding = false
        Fx.softEdges(tabScroll, ui)
        tabScroll.addView(tabs)
        body.addView(tabScroll, ui.ll(ui.match, ui.wrap, top = 8, left = -4))
    }

    /** A platform as a dark glass chip: its logo (white; Netflix red) or its name in its colour, and the count; and what lights it. */
    private fun platformChip(name: String, count: Int, on: Boolean): Pair<View, (Boolean) -> Unit> {
        val chip = ui.hbox()
        chip.gravity = android.view.Gravity.CENTER_VERTICAL
        chip.isFocusable = true
        chip.isClickable = true
        chip.setPadding(ui.u(28), 0, ui.u(28), 0)
        val brand = HomePeek.colors(name).second
        // In its own colour, light enough to be read on the dark glass (MUBI's is nearly black).
        val named = generateSequence(0.25f) { it + 0.1f }.map { Fx.blend(brand, Color.WHITE, minOf(1f, it)) }.first { Color.luminance(it) > 0.3f }
        val word = ui.text(name, 24, named, 800)
        word.maxLines = 1
        word.ellipsize = android.text.TextUtils.TruncateAt.END
        chip.addView(word)
        val logo = ImageView(this)
        logo.adjustViewBounds = true
        logo.maxHeight = ui.u(34)
        logo.maxWidth = ui.u(150)
        logo.visibility = View.GONE
        chip.addView(logo, ui.ll(ui.wrap, ui.wrap))
        var own = true
        HomeLook.platformLogo(name)?.let { (path, keeps) ->
            own = keeps
            Img.load(this, "w300", path, ui.u(150), logo, opaque = false, urgent = true) { ok ->
                if (ok) {
                    logo.visibility = View.VISIBLE
                    word.visibility = View.GONE
                }
            }
        }
        val n = ui.text("$count", 18, C.TEXT2, 600)
        chip.addView(n, ui.ll(ui.wrap, ui.wrap, left = 14))
        // Dark glass, as the page's other buttons: on a bright picture the clear one left them hard to read (25 Aralık).
        fun glass(on: Boolean): android.graphics.drawable.Drawable = android.graphics.drawable.LayerDrawable(arrayOf(
            ui.round(Color.argb(150, 0, 0, 0), 20),
            ui.glass(if (on) Color.argb(60, 255, 255, 255) else Color.argb(26, 255, 255, 255), 20, 2, 0.9f)
        ))
        var lit = on
        var idle = glass(on)
        fun style(f: Boolean) {
            chip.background = if (f) ui.round(Color.WHITE, 20) else idle
            n.setTextColor(if (f) C.INK2 else if (lit) C.TEXT else C.TEXT2)
            if (!own || logo.visibility != View.VISIBLE) logo.setColorFilter(if (f) C.INK else Color.WHITE, android.graphics.PorterDuff.Mode.SRC_IN)
            word.setTextColor(if (f) C.INK else if (lit) C.TEXT else named)
        }
        style(false)
        chip.setOnFocusChangeListener { _, f ->
            style(f)
            ui.lift(chip, f, 1.05f, 20)
        }
        return chip to { now -> lit = now; idle = glass(now); style(chip.isFocused) }
    }

    /** Counts [showPicture]'s choices; only the latest one's picture may colour the page. */
    private var pictureTurn = 0
    /** Whose picture stands behind the page, and the words waiting for the next one's. */
    private var pictureOf = ""
    private var lines = emptyList<View>()
    private val words = Words(::leaveBack) { lines }

    /** The last film's picture goes: this one has none, or one that takes long. */
    private fun leaveBack() {
        pictureOf = ""
        backdrop.animate().cancel()
        backdrop.animate().alpha(0f).setDuration(D.MED).withEndAction { backdrop.setImageDrawable(null) }.start()
        shade.suit(null, D.MED)
    }

    /** The film's picture behind the page, a moment after the remote stops on it. */
    private fun showPicture(p: Pick) {
        pictureSoon.removeCallbacksAndMessages(null)
        // Which choice this is: an answer for an earlier one (its picture came late) changes nothing.
        val turn = ++pictureTurn
        if (p.backdrop.isBlank()) {
            // (Nor is one still on its way shown.)
            backdrop.tag = ""
            return leaveBack()
        }
        pictureSoon.postDelayed({
            if (isFinishing) return@postDelayed
            // Cleared for a film without a picture: this one comes up from the dark, not over it.
            if (backdrop.alpha < 1f) {
                backdrop.animate().cancel()
                backdrop.alpha = 0f
                backdrop.setImageDrawable(null)
            }
            val wide = resources.displayMetrics.widthPixels
            Img.load(this, Img.backdropSize(wide), p.backdrop, wide, backdrop, opaque = false) { ok ->
                if (turn != pictureTurn) return@load
                pictureOf = if (ok) p.backdrop else ""
                val b = Img.bitmapOf(backdrop)
                if (ok && backdrop.alpha < 1f) backdrop.animate().alpha(1f).setDuration(D.SLOW).start()
                // It did not come: the last film's does not stay under this one's name.
                if (!ok) backdrop.animate().alpha(0f).setDuration(D.MED).start()
                val c = if (ok && b != null) Fx.accent(b) else 0
                words.now { paintTone(c) }
                shade.suit(if (ok && b != null) shade.need(b) else null, D.SLOW)
            }
        }, 260)
    }

    /** The film's colour on its name, İzle and the line above ([c] 0: neutral). */
    private fun paintTone(c: Int) {
        tone = c
        heroTitle?.let { HomeLook.tintTitle(it, c) }
        heroPlay?.let { HomeLook.stylePlay(ui, it, c) }
        heroWhere?.setTextColor(if (c == 0) C.TEXT2 else Fx.blend(c, Color.WHITE, 0.35f))
    }

    private fun poster(p: Pick): View {
        val box = FrameLayout(this)
        box.background = ui.round(C.CARD, D.CARD)
        box.clipToOutline = true
        val img = ImageView(this)
        img.scaleType = ImageView.ScaleType.CENTER_CROP
        box.addView(img, ui.fl(ui.match, ui.match))
        // The light and glow every LeXia poster has when chosen.
        box.setTag(R.id.lexia_anim, Fx.decorate(ui, box, D.CARD))
        Img.poster(this, ui, p, ui.u(150), img)
        WatchMarks.dress(ui, box, p, playback, watchedKeys, found = false, narrow = true)
        box.layoutParams = ui.ll(ui.u(150), ui.u(225), right = 18)
        box.isFocusable = true
        return box
    }

    override fun onDestroy() {
        words.drop()
        // The picture asked a moment after the remote stops: not for a page already gone.
        pictureSoon.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
