package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import java.util.concurrent.Executors
import kotlin.random.Random

/**
 * Sinema Gecesi (the home screen's die, and Keşfet's): LeXia picks one film for tonight and gets it
 * ready. The film's picture fills the screen, its poster stands on the right, one short line tells
 * what it is about (its slogan, or the first sentence of its story); after a few seconds its trailer
 * plays behind and, with the remote resting, takes the whole screen as on the home screen (HeroCinema);
 * behind, its sources are looked up the way Listem's are, and "Gösterime hazır" shows only when one
 * this TV can play was really found. "Bu filmi izle" opens the source page, which starts at once from
 * what was found. Not watched, not turned down, Listem first, better scored more often; a film passed
 * over stays away for two weeks.
 */
class CinemaNightActivity : Activity() {

    companion object {
        private var pending: List<Pick> = emptyList()
        private var pendingListem = true

        /** [withListem]: Listem's films join (not when the choice was narrowed elsewhere, as in Keşfet). */
        fun open(a: Activity, films: List<Pick>, withListem: Boolean = true) {
            pending = films
            pendingListem = withListem
            a.startActivity(Intent(a, CinemaNightActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** A film shown stays away two days; one passed over ("Başka film seç") two weeks. */
        private const val SHOWN_MS = 2L * 24 * 60 * 60 * 1000
        private const val PASSED_MS = 14L * 24 * 60 * 60 * 1000
        /** The choice is made among this many of the best fitting films, so it is not always the same one. */
        private const val SHORTLIST = 12
        /** How long a film is on screen before its trailer starts (as on the home screen). */
        private const val TRAILER_DELAY_MS = 5_000L

        /**
         * Who can be offered: Listem's films first in line, then [given]; films only, out already,
         * with a poster, not watched, not turned down, not finished, not hidden.
         */
        internal fun candidates(
            saved: List<Pick>, given: List<Pick>, watched: Set<String>, down: Set<String>,
            finished: (String) -> Boolean, hidden: (Pick) -> Boolean = { false },
            out: (Pick) -> Boolean = { Surprise.watchable(it) }
        ): List<Pick> = (saved + given)
            .filter { !it.isSeries && it.poster.isNotEmpty() && out(it) }
            .distinctBy { it.key }
            .filter { it.key !in watched && it.key !in down && !finished(it.key) && !hidden(it) }

        /**
         * One film: how well it fits tonight is its score, three times as much from [listem], half again
         * in a [liked] genre, a little more when [ready] (it can be played at once). Then one of the best
         * [SHORTLIST], by chance. Not one shown on this page, nor one kept [away] (shown or passed over
         * lately) unless nothing else is left. Null when there is no film at all.
         */
        internal fun choose(
            pool: List<Pick>, shownNow: Set<String>, away: Set<String>, listem: Set<String>,
            liked: List<String>, ready: (Pick) -> Boolean, random: Random = Random,
            fit: ((Pick) -> Double)? = null
        ): Pick? {
            var left = pool.filter { it.key !in shownNow && it.key !in away }
            if (left.isEmpty()) left = pool.filter { it.key !in shownNow }
            if (left.isEmpty()) return null
            // Not named "fit": that would call itself instead of [fit] (it crashed, TV 30 Kasım).
            fun weight(p: Pick): Double {
                var w = ((if (p.imdb > 0) p.imdb else 6.5) - 5.5).coerceAtLeast(0.5)
                if (p.key in listem) w *= 3.0
                // What was learned about the owner (genres, decades, length, tonight's time) when known.
                if (fit != null) w *= fit(p) else if (p.genres.any { it in liked }) w *= 1.5
                if (ready(p)) w *= 1.3
                return w
            }
            val shortlist = left.map { it to weight(it) }.sortedByDescending { it.second }.take(SHORTLIST)
            var r = random.nextDouble() * shortlist.sumOf { it.second }
            for ((p, w) in shortlist) {
                r -= w
                if (r <= 0) return p
            }
            return shortlist.last().first
        }
    }

    private lateinit var ui: Ui
    private lateinit var prefs: Prefs
    private lateinit var store: MediaPlaybackStore
    private lateinit var frame: FrameLayout
    private lateinit var stage: FrameLayout
    private lateinit var picture: ImageView
    private lateinit var shadeLeft: View
    private lateinit var shadeLow: View
    private lateinit var trailer: HeroTrailer
    private lateinit var cinema: HeroCinema
    private val handler = Handler(Looper.getMainLooper())
    private val trailerSoon = Runnable { startTrailer() }
    private var swallowUp = false
    private lateinit var poster: ImageView
    /** The poster and, over it, its corner badges (best quality found, TR; 17 Aralık). */
    private lateinit var posterBox: FrameLayout
    private lateinit var content: View
    private lateinit var logo: ImageView
    private lateinit var title: TextView
    private lateinit var meta: TextView
    /** The IMDb box before the facts (HomeLook), changed with each film. */
    private lateinit var metaRow: LinearLayout
    /** The film's own colour, read from its picture (0 until it is in): İzle and the name take it. */
    private var accent = 0
    private lateinit var reason: TextView
    /** Why this film, in one plain line (under the story line). */
    private lateinit var whyLine: TextView
    private lateinit var moodBtn: TextView
    /** Every film that may be offered; [pool] is it narrowed to the chosen mood. */
    private var allPool: List<Pick> = emptyList()
    /** The mood chosen with "Ruh hali" (the same words the search understands), or null. */
    private var mood: Pair<String, Wish>? = null
    /** "Şaşırt beni": the next film comes from outside the usual genres. */
    private var surprise = false
    private lateinit var statusDot: View
    private lateinit var statusText: TextView
    private lateinit var statusRow: LinearLayout
    private lateinit var playBtn: TextView

    private val tr = Locale("tr", "TR")
    private val worker = Workers.single()
    private var pool: List<Pick> = emptyList()
    private var listem: Set<String> = emptySet()
    private var liked: List<String> = emptyList()
    private var taste: Taste.Profile = Taste.profile(Taste.Signals(emptyList(), emptyList(), emptyList(), emptyList(), emptyList()))
    private var tired: (String) -> Double = { 1.0 }
    private var bedtime: Int? = null
    private var top: Set<String> = emptySet()
    private val shownNow = HashSet<String>()
    private var film: Pick? = null
    /** Which film the source search under way is for (a newer pick drops an older answer). */
    private var searchFor = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        prefs = Prefs(this)
        store = MediaPlaybackStore(this)
        val given = pending
        pending = emptyList()
        // Listem's films first in line, then what the page was given; films only, out already.
        val allSaved = prefs.watchlist.filter { !it.isSeries }
        listem = allSaved.map { it.key }.toSet()
        val saved = if (pendingListem) allSaved else emptyList()
        liked = prefs.likedGenres()
        taste = Taste.cached(this)
        tired = Taste.fatigue(this)
        bedtime = Taste.bedtime(this)
        top = given.take(10).map { it.key }.toSet()
        // Genres known to be disliked stay out (Listem's own films still come: the owner saved them).
        val down = taste.disliked
        pool = candidates(saved, given, prefs.watched, prefs.disliked.keys, { store.isFinished(it) }, { Remote.isHidden(it) })
            .filter { p -> p.key in listem || p.genres.none { it in down } }
        allPool = pool

        frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        build()
        setContentView(frame)
        Sound.attach(this)
        showNext(first = true)
    }

    override fun onResume() {
        super.onResume()
        if (::trailer.isInitialized && !trailer.active) queueTrailer()
    }

    override fun onPause() {
        super.onPause()
        stopTrailer()
    }

    override fun onDestroy() {
        searchFor++
        handler.removeCallbacksAndMessages(null)
        if (::cinema.isInitialized) cinema.release()
        if (::trailer.isInitialized) trailer.release()
        worker.shutdownNow()
        super.onDestroy()
    }

    // ---------- The choice ----------

    /** Films shown or passed over lately, and until when they stay away. */
    private fun away(): MutableMap<String, Long> {
        val now = System.currentTimeMillis()
        val out = HashMap<String, Long>()
        try {
            val o = JSONObject(prefs.cinemaSeen.ifBlank { "{}" })
            for (k in o.keys()) o.optLong(k).takeIf { it > now }?.let { out[k] = it }
        } catch (_: Exception) {
        }
        return out
    }

    private fun keepAway(key: String, ms: Long) {
        val all = away()
        val until = System.currentTimeMillis() + ms
        if ((all[key] ?: 0L) < until) all[key] = until
        // Kept small: the 200 that stay away longest.
        val kept = all.entries.sortedByDescending { it.value }.take(200)
        prefs.cinemaSeen = JSONObject().apply { kept.forEach { put(it.key, it.value) } }.toString()
    }

    /** Films offered this time as "farklı bir şey" (out of the bubble), for the line under them. */
    private val outsideNow = HashSet<String>()

    /**
     * Now and then (Taste.exploreShare) a well-liked film outside the owner's genres, so the
     * suggestions do not keep going round the same few; otherwise the usual choice.
     */
    private fun choose(): Pick? {
        val forced = surprise
        surprise = false
        if (forced || (mood == null && !taste.empty && Random.nextDouble() < Taste.exploreShare(this))) {
            val away = away().keys
            val out = Taste.outside(pool.filter { it.key !in shownNow && it.key !in away && it.key !in listem }, taste).take(6)
            if (out.isNotEmpty()) {
                val p = out.random()
                outsideNow.add(p.key)
                Taste.exploreShown(this, p.key)
                return p
            }
        }
        return chooseUsual()
    }

    private fun chooseUsual(): Pick? = choose(pool, shownNow, away().keys, listem, liked,
        { it.where.isNotEmpty() || it.provider.isNotEmpty() || store.isAvailable(it.key) }, fit = { tonight(it) })

    /** The learned fit of [p], less when it would run well past the usual bedtime. */
    private fun tonight(p: Pick): Double {
        var w = if (taste.empty) (if (p.genres.any { it in liked }) 1.5 else 1.0) else taste.fit(p)
        // Offered lately and not played: it comes up less (not never).
        w *= tired(p.key)
        val bed = bedtime ?: return w
        val c = java.util.Calendar.getInstance()
        val h = c.get(java.util.Calendar.HOUR_OF_DAY)
        val now = (if (h < 5) h + 24 else h) * 60 + c.get(java.util.Calendar.MINUTE)
        if (h in 5..16 || p.runtime <= 0) return w
        if (now + p.runtime > bed + 30) w *= 0.4
        return w
    }

    private fun moodSaid(name: String) = when (name) {
        "Rahatlat" -> "Rahatlatıcı bir şey istedin"
        "Heyecan" -> "Heyecanlı bir şey istedin"
        "Duygulandır" -> "Duygusal bir şey istedin"
        "Kafa yaksın" -> "Kafa yakan bir şey istedin"
        "Güldür" -> "Güldürecek bir şey istedin"
        "Sürükleyici" -> "Ekrana bağlayan bir şey istedin"
        else -> "$name istedin"
    }

    /** The moods, quick: one list, one press; the film changes at once. */
    private fun askMood() {
        // Four buttons fit beside the poster; the duel lives here too (it was a fifth button).
        val names = listOf("Fark etmez") + Wish.MOODS.map { it.first } + "Şaşırt beni" + (if (pool.size >= 2) listOf("Film düellosu") else emptyList())
        val rows = names.map { n ->
            n to when (n) {
                "Fark etmez" -> "Sana en uygun film"
                "Şaşırt beni" -> "Alışık olmadığın, çok beğenilmiş bir film"
                "Film düellosu" -> "İki film yan yana, sen seç"
                else -> Wish.parse(Wish.MOODS.first { it.first == n }.second)?.let { w -> narrowed(w).size.let { c -> if (c == 0) "Uyan film yok" else "$c film" } }.orEmpty()
            }
        }
        val current = mood?.first?.let { names.indexOf(it) } ?: 0
        Dialogs.list(this, "Bu akşam nasıl bir şey?", rows, "LeXia filmi buna göre seçer.", R.drawable.ic_sparkle, current = current) { i ->
            when (val n = names[i]) {
                "Fark etmez" -> { mood = null; pool = allPool }
                "Şaşırt beni" -> { mood = null; pool = allPool; surprise = true }
                "Film düellosu" -> { DuelActivity.open(this, pool); return@list }
                else -> {
                    val w = Wish.parse(Wish.MOODS.first { it.first == n }.second) ?: return@list
                    val narrow = narrowed(w)
                    if (narrow.isEmpty()) {
                        Glass.toast(this, "Bu ruh haline uyan film kalmadı")
                        return@list
                    }
                    mood = n to w
                    pool = narrow
                }
            }
            showNext(first = false)
        }
    }

    /** [allPool] for a mood: its genres, none it avoids, the asked length. */
    private fun narrowed(w: Wish): List<Pick> = Wish.rank(w, allPool, null, emptySet(), fit = { 1.0 })

    /**
     * One short line that makes you want it: the film's slogan, else the first sentence of its
     * story (a second one joins a very short first); with neither, why it was chosen.
     */
    private fun hook(p: Pick): String {
        p.tagline.trim().takeIf { it.isNotEmpty() }?.let { return it }
        val story = p.overview.trim().replace(Regex("\\s+"), " ")
        if (story.isEmpty()) return why(p)
        val sentences = Regex("(?<=[.!?…])\\s+(?=[\\p{Lu}\"“'‘])").split(story).filter { it.isNotBlank() }
        var line = sentences.firstOrNull().orEmpty()
        if (line.length < 60 && sentences.size > 1 && line.length + sentences[1].length < 170) line += " " + sentences[1]
        return line
    }

    /** One plain sentence on why this film, from what is true about it. */
    private fun why(p: Pick): String {
        val parts = ArrayList<String>()
        mood?.let { (name, _) -> parts.add(moodSaid(name)) }
        if (p.key in outsideNow) {
            val g = p.genres.firstOrNull()?.lowercase(tr).orEmpty()
            return "Farklı bir şey: çok beğenilmiş bir $g filmi, belki seversin."
        }
        if (p.key in listem) parts.add("Listende bekliyordu")
        // Said only as sure as LeXia is: a long liking, or what the last days show.
        val strong = p.genres.firstOrNull { it in liked || taste.level(it) == Taste.Level.STRONG || taste.level(it) == Taste.Level.WEAK }
        val lately = p.genres.firstOrNull { taste.level(it) == Taste.Level.TEMPORARY }
        when {
            strong != null -> parts.add("sevdiğin ${strong.lowercase(tr)} türünden")
            lately != null -> parts.add("son günlerde ${lately.lowercase(tr)} türüne ilgin var")
        }
        if (parts.size < 2 && p.key in top) parts.add("bu haftanın öne çıkanlarından")
        val where = p.provider.ifEmpty { p.where.firstOrNull().orEmpty() }
        if (parts.size < 2 && where.isNotEmpty()) parts.add("${TrailerActivity.locative(where)} izlenebilir")
        // The score is on the line above: not said twice.
        if (parts.isEmpty()) parts.add(if (p.imdb >= 7.5) "Çok sevilmiş, bu akşam için iyi bir seçim" else "Bu akşam için iyi bir seçim")
        val text = if (parts.size == 1) parts[0] else parts.dropLast(1).joinToString(", ") + " ve " + parts.last()
        return text.replaceFirstChar { it.titlecase(tr) } + "."
    }

    /** "2024  ·  Bilim Kurgu, Dram  ·  2 sa 12 dk  ·  23:40'ta biter". */
    private fun facts(p: Pick): String {
        val bits = ArrayList<String>()
        if (p.year.isNotEmpty()) bits.add(p.year.take(4))
        if (p.genres.isNotEmpty()) bits.add(p.genres.take(2).joinToString(", "))
        if (p.runtime > 0) {
            bits.add(if (p.runtime >= 60) "${p.runtime / 60} sa ${p.runtime % 60} dk" else "${p.runtime} dk")
            val end = Calendar.getInstance().apply { add(Calendar.MINUTE, p.runtime) }
            bits.add(String.format(tr, "şimdi başlarsan %02d:%02d gibi biter", end.get(Calendar.HOUR_OF_DAY), end.get(Calendar.MINUTE)))
        }
        return bits.joinToString("  ·  ")
    }

    // ---------- The screen ----------

    private fun build() {
        val m = ui.match
        val w = ui.wrap
        // The picture and, over it, its trailer: they move closer together when the trailer takes the screen.
        stage = FrameLayout(this)
        picture = ImageView(this)
        picture.scaleType = ImageView.ScaleType.CENTER_CROP
        Fx.grade(picture)
        stage.addView(picture, ui.fl(m, m))
        frame.addView(stage, ui.fl(m, m))
        // The cinema screen's edge, as on the film page (one still drawing).
        frame.addView(Fx.vignette(this), ui.fl(m, m))
        // Shade for the words, as on the film page: deep on the left and gone by two thirds of the
        // width, a long soft fall at the bottom; the picture free on the right.
        val left = View(this)
        left.background = ui.gradient(GradientDrawable.Orientation.LEFT_RIGHT,
            Color.argb(242, 0, 0, 0), Color.argb(212, 0, 0, 0), Color.argb(150, 0, 0, 0),
            Color.argb(60, 0, 0, 0), Color.argb(0, 0, 0, 0))
        frame.addView(left, ui.fl(m, m))
        shadeLeft = left
        val low = View(this)
        low.background = ui.gradient(GradientDrawable.Orientation.BOTTOM_TOP,
            Color.BLACK, Color.argb(200, 0, 0, 0), Color.argb(70, 0, 0, 0), Color.TRANSPARENT)
        frame.addView(low, ui.fl(m, ui.u(560), Gravity.BOTTOM))
        shadeLow = low

        val row = ui.hbox()
        row.gravity = Gravity.CENTER_VERTICAL
        row.clipChildren = false
        row.clipToPadding = false
        row.setPadding(ui.u(110), ui.u(70), ui.u(110), ui.u(70))
        content = row

        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        val kicker = ui.label("SİNEMA GECESİ")
        col.addView(kicker)
        logo = ImageView(this)
        logo.adjustViewBounds = true
        logo.maxHeight = ui.u(190)
        logo.maxWidth = ui.u(760)
        logo.scaleType = ImageView.ScaleType.FIT_START
        logo.visibility = View.GONE
        col.addView(logo, ui.ll(w, w, top = 22))
        title = ui.text("", 72, C.TEXT, 800)
        title.letterSpacing = -0.025f
        title.maxLines = 2
        title.ellipsize = TextUtils.TruncateAt.END
        title.setLineSpacing(0f, 0.92f)
        title.setShadowLayer(ui.uf(30), 0f, ui.uf(4), Color.argb(130, 0, 0, 0))
        col.addView(title, ui.ll(m, w, top = 10))
        // One line of facts as on the film page: the IMDb box, then year · genres · length · end.
        metaRow = ui.hbox()
        metaRow.gravity = Gravity.CENTER_VERTICAL
        meta = ui.text("", 22, C.TEXT2, 500)
        meta.maxLines = 1
        meta.ellipsize = TextUtils.TruncateAt.END
        meta.setShadowLayer(ui.uf(10), 0f, ui.uf(1), Color.argb(150, 0, 0, 0))
        metaRow.addView(meta, ui.ll(0, w, weight = 1f))
        col.addView(metaRow, ui.ll(m, w, top = 20))
        reason = ui.text("", 26, C.TEXT, 400)
        reason.maxLines = 2
        reason.ellipsize = TextUtils.TruncateAt.END
        reason.maxWidth = ui.u(900)
        reason.setLineSpacing(0f, 1.25f)
        reason.setShadowLayer(ui.uf(12), 0f, ui.uf(1), Color.argb(160, 0, 0, 0))
        col.addView(reason, ui.ll(m, w, top = 24))
        whyLine = ui.text("", 20, C.TEXT2, 500)
        whyLine.maxLines = 1
        whyLine.ellipsize = TextUtils.TruncateAt.END
        col.addView(whyLine, ui.ll(m, w, top = 16))

        statusRow = ui.hbox()
        statusRow.gravity = Gravity.CENTER_VERTICAL
        statusDot = View(this)
        statusRow.addView(statusDot, ui.ll(ui.u(12), ui.u(12), right = 14))
        statusText = ui.text("", 22, C.TEXT2, 600)
        statusRow.addView(statusText)
        statusRow.visibility = View.INVISIBLE
        col.addView(statusRow, ui.ll(w, w, top = 30))

        // As the film page and the home screen (HomeLook): İzle filled with the film's colour, the rest
        // round glass buttons named below.
        val buttons = ui.hbox()
        buttons.clipChildren = false
        buttons.clipToPadding = false
        buttons.gravity = Gravity.TOP
        buttons.setPadding(0, ui.u(10), 0, ui.u(10))
        playBtn = HomeLook.play(ui, this, "Bu filmi izle") { accent }
        playBtn.setOnClickListener { play() }
        fun act(label: String, icon: Int, go: () -> Unit): LinearLayout {
            val b = HomeLook.round(ui, this, label, icon) { accent }
            b.setOnClickListener { go() }
            return b
        }
        val other = act("Başka film", R.drawable.ic_dice) {
            film?.let { keepAway(it.key, PASSED_MS) }
            showNext(first = false)
        }
        // "Ruh hali": a mood narrows the choice (the search understands the same words).
        val moodCell = act("Ruh hali", R.drawable.ic_sparkle) { askMood() }
        moodBtn = moodCell.getChildAt(1) as TextView
        val details = act("Detaylar", R.drawable.ic_info) { film?.let { DetailActivity.open(this, it, full = true) } }
        buttons.addView(playBtn, ui.ll(w, ui.u(76), right = 22))
        for (b in listOf(other, moodCell, details)) buttons.addView(b, ui.ll(w, w, left = 8, right = 8))
        col.addView(buttons, ui.ll(w, w, top = 30))
        row.addView(col, ui.ll(0, w, weight = 1f, right = 80))

        // The poster, large, on the right.
        poster = ImageView(this)
        poster.scaleType = ImageView.ScaleType.CENTER_CROP
        poster.background = ui.round(C.CARD, D.CARD)
        poster.clipToOutline = true
        poster.elevation = ui.uf(30)
        poster.outlineProvider = android.view.ViewOutlineProvider.BACKGROUND
        posterBox = FrameLayout(this)
        posterBox.clipChildren = false
        posterBox.addView(poster, ui.fl(ui.match, ui.match))
        row.addView(posterBox, ui.ll(ui.u(440), ui.u(660)))
        frame.addView(row, ui.fl(m, m))

        trailer = HeroTrailer(this, stage).also { t ->
            t.height = HeroTrailer.fullScreen(this)
            t.onStutter = { t.stepDown() }
            t.onShowing = { on ->
                if (::cinema.isInitialized) cinema.trailerShowing(on)
                trailerLight(on)
            }
            t.onCues = { if (::cinema.isInitialized) cinema.cues(it) }
        }
        // HeroCinema's four shades: this page has only the side and the bottom ones.
        val none1 = View(this)
        val none2 = View(this)
        cinema = HeroCinema(
            this, ui, frame, row, stage, listOf(none1, shadeLeft, shadeLow, none2),
            film = { film },
            logo = { logo.drawable?.takeIf { logo.visibility == View.VISIBLE } },
            // A trailer not known to be dubbed or original may carry Turkish subtitles in its picture.
            wordsInPicture = {
                val key = trailer.where()?.first
                val label = film?.trailers?.firstOrNull { it.key == key }?.label?.lowercase(tr).orEmpty()
                !("dubla" in label || "orijinal" in label || "original" in label) || "altyaz" in label
            },
            captionsAllowed = {
                val key = trailer.where()?.first
                val label = film?.trailers?.firstOrNull { it.key == key }?.label?.lowercase(tr).orEmpty()
                "dubla" !in label && "altyaz" !in label && "türkçe" !in label
            }
        )
    }

    // ---------- The trailer ----------

    /** While the trailer plays the shades lighten, so it shows in its own colours. */
    private fun trailerLight(on: Boolean) {
        val time = if (on) 1400L else 600L
        shadeLeft.animate().alpha(if (on) 0.7f else 1f).setDuration(time).start()
        shadeLow.animate().alpha(if (on) 0.8f else 1f).setDuration(time).start()
    }

    private fun queueTrailer() {
        handler.removeCallbacks(trailerSoon)
        if (prefs.heroTrailer && !Fx.lite) handler.postDelayed(trailerSoon, TRAILER_DELAY_MS)
    }

    private fun startTrailer() {
        val p = film ?: return
        if (!prefs.heroTrailer || Fx.lite || !hasWindowFocus() || isFinishing) return
        if (p.homeTrailer.isBlank()) return
        trailer.sound = prefs.heroTrailerSound
        trailer.start(p.homeTrailer)
    }

    private fun stopTrailer() {
        handler.removeCallbacks(trailerSoon)
        if (::cinema.isInitialized) cinema.wake()
        if (::trailer.isInitialized) trailer.stop()
    }

    /**
     * The trailer had the whole screen: the first key brings the page back. OK opens the film's
     * page (as the screen says), Back only wakes; the arrows go on and move as usual.
     */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_UP && swallowUp) {
            swallowUp = false
            return true
        }
        if (::cinema.isInitialized && event.action == KeyEvent.ACTION_DOWN) {
            val wasOn = cinema.on
            cinema.wake()
            if (wasOn) when (event.keyCode) {
                KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                    film?.let { DetailActivity.open(this, it) }
                    swallowUp = true
                    return true
                }
                KeyEvent.KEYCODE_BACK -> {
                    swallowUp = true
                    return true
                }
            }
        }
        if (::cinema.isInitialized && event.action == KeyEvent.ACTION_UP && ::trailer.isInitialized) {
            cinema.rest(trailer.active)
        }
        return super.dispatchKeyEvent(event)
    }

    /** No film left to offer: said plainly, with the way back. */
    private fun showEmpty() {
        stopTrailer()
        frame.removeAllViews()
        val box = ui.vbox()
        box.gravity = Gravity.CENTER_HORIZONTAL
        box.addView(ui.label("SİNEMA GECESİ"))
        box.addView(ui.text("Bu akşam önerecek film kalmadı", 52, C.TEXT, 800), ui.ll(ui.wrap, ui.wrap, top = 18))
        val sub = ui.text("İzlediğin ve geçtiğin filmler bir süre gelmez. Listem'e film ekleyebilirsin; yeni filmler her sabah gelir.", 24, C.TEXT2, 500)
        sub.gravity = Gravity.CENTER
        sub.maxWidth = ui.u(1100)
        box.addView(sub, ui.ll(ui.wrap, ui.wrap, top = 16))
        val close = ui.pill("Kapat", 72, 25, primary = true)
        close.setOnClickListener { finish() }
        box.addView(close, ui.ll(ui.wrap, ui.u(72), top = 44))
        frame.addView(box, ui.fl(ui.match, ui.wrap, Gravity.CENTER))
        close.requestFocus()
    }

    private fun showNext(first: Boolean) {
        val p = choose()
        if (p == null) {
            showEmpty()
            return
        }
        shownNow.add(p.key)
        keepAway(p.key, SHOWN_MS)
        val app = applicationContext
        Perf.later("offered-${p.key}") { Taste.offered(app, p.key) }
        film = p
        stopTrailer()
        queueTrailer()
        val fade = if (Fx.lite || first) 0L else D.FAST
        content.animate().cancel()
        content.animate().alpha(if (first) 1f else 0f).setDuration(fade).withEndAction {
            fill(p)
            content.animate().alpha(1f).setDuration(if (Fx.lite) 0L else D.MED).start()
            if (first || currentFocus == null) playBtn.requestFocus()
        }.start()
        prepare(p)
    }

    private fun fill(p: Pick) {
        title.text = p.title
        LogoName.name(title, logo)
        logo.setImageDrawable(null)
        if (p.logo.isNotEmpty()) LogoName.wait(title, logo)
        meta.text = facts(p)
        // The IMDb box (HomeLook) before the facts, as on the film page.
        if (metaRow.childCount > 1) metaRow.removeViewAt(0)
        if (p.imdb > 0) metaRow.addView(HomeLook.imdb(ui, p.imdb), 0, ui.ll(ui.wrap, ui.wrap, right = 22))
        reason.text = hook(p)
        // Why this one, said once: not again when the story line is already the reason.
        val w = why(p)
        whyLine.text = "✦  " + w
        whyLine.visibility = if (reason.text == w) View.GONE else View.VISIBLE
        val width = resources.displayMetrics.widthPixels
        picture.setImageDrawable(null)
        accent = 0
        HomeLook.stylePlay(ui, playBtn, 0)
        HomeLook.tintTitle(title, 0)
        Img.load(this, Img.backdropSize(width), p.backdrop.ifEmpty { p.poster }, width, picture) { ok ->
            if (!ok || film?.key != p.key) return@load
            // The film's colour from its picture (a picture still fading in is the last layer).
            val bmp = when (val d = picture.drawable) {
                is android.graphics.drawable.BitmapDrawable -> d.bitmap
                is android.graphics.drawable.TransitionDrawable ->
                    (d.getDrawable(d.numberOfLayers - 1) as? android.graphics.drawable.BitmapDrawable)?.bitmap
                else -> null
            }
            val c = bmp?.let { Fx.accent(it) } ?: 0
            if (c == 0) return@load
            accent = c
            HomeLook.stylePlay(ui, playBtn, c)
            if (title.visibility != View.GONE) HomeLook.tintTitle(title, c)
            HomeLook.glow(poster, c)
        }
        poster.setImageDrawable(null)
        Img.load(this, "w780", p.poster, ui.u(440), poster)
        for (i in posterBox.childCount - 1 downTo 0) posterBox.getChildAt(i).let { if (it !== poster) posterBox.removeView(it) }
        TrMarks.addBadge(ui, posterBox, p)
        // Above the poster, which stands out on its own shadow.
        for (i in 0 until posterBox.childCount) posterBox.getChildAt(i).let { if (it !== poster) it.translationZ = ui.uf(32) }
        if (p.logo.isNotEmpty()) Img.load(this, Img.logoSize(ui.u(760)), p.logo, ui.u(760), logo, opaque = false, skipDark = true) { ok ->
            if (film?.key != p.key) return@load
            if (ok) {
                LogoName.came(title, logo)
                logo.postDelayed({ Fx.shine(logo) }, 600)
            } else LogoName.name(title, logo)
        }
    }

    // ---------- Getting it ready ----------

    private fun status(text: String, dot: Int, pulse: Boolean) {
        statusRow.visibility = View.VISIBLE
        statusText.text = text
        statusDot.background = ui.round(dot, 6)
        statusDot.animate().cancel()
        statusDot.alpha = 1f
        if (pulse && !Fx.lite) pulseDot()
    }

    private fun pulseDot() {
        statusDot.animate().alpha(0.25f).setDuration(700).withEndAction {
            statusDot.animate().alpha(1f).setDuration(700).withEndAction {
                if (statusText.text.endsWith("…")) pulseDot()
            }.start()
        }.start()
    }

    /**
     * Its sources, looked up behind as for Listem: what the screen says is what was found. With no
     * source add-on, nothing is said (the source page tells how to add one).
     */
    private fun prepare(p: Pick) {
        val ticket = ++searchFor
        statusRow.visibility = View.INVISIBLE
        val tv = TvAbility.of(this)
        try {
            worker.submit {
                val any = try { Housekeeping.hasSources(applicationContext) } catch (_: Exception) { false }
                if (!any) return@submit
                runOnUiThread {
                    if (!isFinishing && ticket == searchFor) status("Kaynaklar hazırlanıyor…", Color.argb(170, 255, 255, 255), pulse = true)
                }
                val found = try { Housekeeping.findSources(applicationContext, p) } catch (_: Exception) { emptyList() }
                val min = prefs.playMinRes
                val playable = found.count { it.tags.troubleOn(tv).isEmpty() && !it.tags.cinemaCopy && !it.tags.belowMin(min) }
                // "LeXia Referans" (21 Aralık): one of them plays at its very best on this TV.
                val reference = try { Reference.bestOf(found, p.title, tv, SourceMemory(applicationContext)) } catch (_: Exception) { null }
                runOnUiThread {
                    if (isFinishing || isDestroyed || ticket != searchFor) return@runOnUiThread
                    when {
                        reference != null -> status("LeXia Referans  ·  ${Reference.line(reference.tags)}", QualityBadges.Tint.GOLD.idle, pulse = false)
                        playable > 0 -> status("Gösterime hazır  ·  $playable kaynak", Color.parseColor("#34C759"), pulse = false)
                        found.any { it.tags.belowMin(min) } && found.all { it.tags.belowMin(min) || it.tags.troubleOn(tv).isNotEmpty() } ->
                            status("Yalnızca düşük kaliteli kaynak bulundu", Color.parseColor("#FFB020"), pulse = false)
                        found.isNotEmpty() -> status("Bulunan kaynaklar bu TV'de sorun çıkarabilir", Color.parseColor("#FFB020"), pulse = false)
                        else -> status("Şu an kaynak bulunamadı  ·  “Bu filmi izle”ye basınca yeniden aranır", Color.argb(140, 255, 255, 255), pulse = false)
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    /** The source page plays it: with the sources just found it starts at once, from where it was left. */
    private fun play() {
        val p = film ?: return
        MediaSourcePickerActivity.open(this, p)
        finish()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
