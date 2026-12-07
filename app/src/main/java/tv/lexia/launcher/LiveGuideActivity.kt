package tv.lexia.launcher

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.TextPaint
import android.text.TextUtils
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * The TV guide, as a TV box shows it: the channels down the left, their programmes hour by hour
 * across, a red line at the present minute. ▲ ▼ go through the channels, ◀ ▶ through the
 * programmes (the hours follow), CH+ / CH− a page at a time, the number keys jump to a channel.
 * OK on a programme opens its card: İzle (on now), Hatırlat (later), Kanalı aç (over), and its
 * page when it is a known film or series. The chosen programme is told large at the top.
 */
class LiveGuideActivity : Activity() {

    companion object {
        const val EXTRA_GROUP = "group"
        /** Opened over the player: the channel chosen switches the player, the guide closes. */
        const val EXTRA_FROM_PLAYER = "fromPlayer"
        private const val REQUEST_WATCH = 47

        fun open(a: Activity, group: String) {
            a.startActivity(Intent(a, LiveGuideActivity::class.java).putExtra(EXTRA_GROUP, group))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private lateinit var ui: Ui
    private val main = Handler(Looper.getMainLooper())
    private val work = Executors.newFixedThreadPool(3)
    private lateinit var grid: GuideView
    private lateinit var badge: TextView
    private lateinit var where: TextView
    private lateinit var title: TextView
    private lateinit var about: TextView
    private lateinit var meta: TextView
    private lateinit var clock: TextView
    private var group = ""
    private var fromPlayer = false
    private var channels: List<LiveTv.Channel> = emptyList()
    private var allChannels: List<LiveTv.Channel> = emptyList()
    private lateinit var name: TextView
    /** Only programmes of this kind (Mavi tuş): "Film", "Spor"…; empty for all. */
    private var kind = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        group = intent.getStringExtra(EXTRA_GROUP).orEmpty().ifBlank { "Tüm kanallar" }
        fromPlayer = intent.getBooleanExtra(EXTRA_FROM_PLAYER, false)
        val m = ui.match
        val w = ui.wrap
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.parseColor("#08090C"))
        val glow = View(this)
        glow.background = ui.gradient(GradientDrawable.Orientation.TOP_BOTTOM, Color.parseColor("#1A1C24"), Color.parseColor("#08090C"))
        frame.addView(glow, ui.fl(m, ui.u(420)))

        val box = ui.vbox()
        // The chosen programme, top.
        val head = ui.vbox()
        head.setPadding(ui.u(96), ui.u(44), ui.u(96), 0)
        val top = ui.hbox()
        top.gravity = Gravity.CENTER_VERTICAL
        badge = ui.text("", 15, Color.WHITE, 800)
        badge.letterSpacing = 0.08f
        badge.setPadding(ui.u(12), ui.u(4), ui.u(12), ui.u(4))
        top.addView(badge)
        where = ui.text("", 21, C.TEXT2, 600)
        where.maxLines = 1
        where.ellipsize = TextUtils.TruncateAt.END
        top.addView(where, ui.ll(0, w, left = 16, weight = 1f))
        name = ui.text("TV Rehberi  ·  $group", 21, C.TEXT3, 600)
        top.addView(name, ui.ll(w, w, left = 24))
        clock = ui.text("", 28, C.TEXT, 400)
        top.addView(clock, ui.ll(w, w, left = 36))
        head.addView(top)
        title = ui.text("", 48, C.TEXT, 700)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        head.addView(title, ui.ll(ui.u(1500), w, top = 14))
        meta = ui.text("", 21, C.TEXT2, 500)
        meta.maxLines = 1
        head.addView(meta, ui.ll(w, w, top = 8))
        about = ui.text("", 20, C.TEXT3, 400)
        about.maxLines = 2
        about.ellipsize = TextUtils.TruncateAt.END
        about.setLineSpacing(0f, 1.15f)
        head.addView(about, ui.ll(ui.u(1300), ui.u(64), top = 8))
        box.addView(head, ui.ll(m, w))

        grid = GuideView(this, ui)
        grid.onChosen = ::showChosen
        grid.onPick = ::pick
        grid.loader = { ch, from, to -> LiveTv.programmes(applicationContext, ch, from, to) }
        grid.work = work
        grid.onKind = ::nextKind
        box.addView(grid, ui.ll(m, 0, top = 16, weight = 1f))

        val hint = ui.text("", 17, C.TEXT3, 500)
        hint.text = hintText()
        hint.gravity = Gravity.CENTER
        box.addView(hint, ui.ll(m, w, top = 6, bottom = 22))
        frame.addView(box, ui.fl(m, m))
        setContentView(frame)
        tick()

        channels = LiveTv.channelsOf(this, group).ifEmpty { LiveTv.withoutShut(this, LiveTv.cached(this)) }
        allChannels = channels
        val current = com.nuvio.tv.LeXiaLive.current.takeIf { fromPlayer }.orEmpty()
        grid.set(channels, channels.indexOfFirst { it.key == current }.coerceAtLeast(0))
        grid.requestFocus()
        // The guide comes in once (the first time it is read from the internet).
        work.execute {
            runCatching { LiveGuide.ensure(applicationContext) }
            runOnUiThread { if (!isFinishing) grid.reload() }
        }
    }

    /** The keys, and what each colour in the guide is. */
    private fun hintText(): CharSequence {
        val b = android.text.SpannableStringBuilder()
        for (k in LiveTv.KINDS) {
            val at = b.length
            b.append("●")
            b.setSpan(android.text.style.ForegroundColorSpan(LiveGuide.kindColor(k)), at, b.length, 0)
            b.append(" ").append(k).append("   ")
        }
        b.append("     ▲ ▼  Kanal     ◀ ▶  Saat     OK  Program kartı     Mavi  Tür     CH+ CH−  Sayfa     0–9  Kanal no")
        return b
    }

    /**
     * Mavi: only one kind (Film → Dizi → Spor → Haber → Çocuk → Belgesel → all); the channels with
     * none of it in the next day and a half step aside.
     */
    private fun nextKind() {
        val kinds = listOf("") + LiveTv.KINDS
        val start = kinds.indexOf(kind).coerceAtLeast(0)
        val current = channels.getOrNull(grid.row())?.key
        work.execute {
            val t = System.currentTimeMillis()
            var i = start
            var found: List<LiveTv.Channel>? = null
            var k = kind
            // The next kind the guide holds at all.
            for (step in 1..kinds.size) {
                i = (start + step) % kinds.size
                k = kinds[i]
                if (k.isEmpty()) { found = allChannels; break }
                val list = allChannels.filter { ch -> LiveGuide.of(ch.real).any { it.kind == k && it.end > t && it.start < t + 36 * 3_600_000L } }
                if (list.isNotEmpty()) { found = list; break }
            }
            val list = found ?: allChannels
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                kind = if (found == null) "" else k
                channels = list
                grid.only = kind
                grid.set(list, list.indexOfFirst { it.key == current }.coerceAtLeast(0))
                name.text = if (kind.isEmpty()) "TV Rehberi  ·  $group" else "TV Rehberi  ·  Yalnızca ${kindPlural(kind)}"
                if (kind.isNotEmpty()) Glass.toast(this, "Yalnızca ${kindPlural(kind)}  ·  ${list.size} kanal")
            }
        }
    }

    private fun kindPlural(k: String): String = when (k) {
        "Film" -> "filmler"
        "Dizi" -> "diziler"
        "Spor" -> "spor"
        "Haber" -> "haberler"
        "Çocuk" -> "çocuk programları"
        "Belgesel" -> "belgeseller"
        else -> k.lowercase()
    }

    private val ticker = object : Runnable {
        override fun run() {
            tick()
            grid.invalidate()
            main.postDelayed(this, 30_000L)
        }
    }

    private fun tick() {
        clock.text = LiveTv.clock(System.currentTimeMillis())
    }

    override fun onResume() {
        super.onResume()
        main.postDelayed(ticker, 30_000L)
    }

    override fun onPause() {
        main.removeCallbacks(ticker)
        super.onPause()
    }

    override fun onDestroy() {
        work.shutdownNow()
        super.onDestroy()
    }

    private fun showChosen(ch: LiveTv.Channel, p: LiveGuide.Prog?) {
        val t = System.currentTimeMillis()
        where.text = listOf(if (ch.number > 0) "${ch.number}" else "", ch.name).filter { it.isNotBlank() }.joinToString("  ")
        if (p == null) {
            badge.text = "KANAL"
            badge.background = ui.round(Color.argb(60, 255, 255, 255), 8)
            title.text = ch.name
            meta.text = "Program bilgisi yok  ·  OK ile izle"
            about.text = ""
            return
        }
        val reminded = LiveReminders.isSet(this, ch.key, p.start)
        when {
            t in p.start until p.end -> {
                badge.text = "CANLI"
                badge.background = ui.round(Color.parseColor("#FF3B30"), 8)
            }
            p.end <= t -> {
                badge.text = "BİTTİ"
                badge.background = ui.round(Color.argb(60, 255, 255, 255), 8)
            }
            else -> {
                badge.text = if (reminded) "HATIRLATICI KURULU" else LiveReminders.whenText(p.start).uppercase(java.util.Locale("tr", "TR"))
                badge.background = ui.round(if (reminded) Color.parseColor("#FF9F0A") else Color.argb(60, 255, 255, 255), 8)
            }
        }
        title.text = p.title
        val span = "${LiveTv.clock(p.start)} – ${LiveTv.clock(p.end)}"
        val mins = ((p.end - p.start) / 60_000L).toInt()
        meta.text = when {
            t in p.start until p.end -> "$span  ·  ${((p.end - t) / 60_000L).coerceAtLeast(1)} dk kaldı"
            p.end <= t -> "$span  ·  Bitti"
            reminded -> "$span  ·  $mins dk  ·  Hatırlatıcı kurulu"
            else -> "$span  ·  $mins dk"
        } + (if (p.kind.isNotBlank()) "  ·  ${p.kind}" else "") +
            (if (LiveReminders.isSeries(this, ch.key, p.title)) "  ·  Her bölüm hatırlatılıyor" else "")
        about.text = p.about
    }

    /**
     * OK on a programme: its card first (as Apple TV shows one): picture and what it is when it is a
     * known film or series, when, what it is about; İzle (on now) or Hatırlat (later), its page.
     */
    private fun pick(ch: LiveTv.Channel, p: LiveGuide.Prog?) {
        if (p == null) return watch(ch)
        val t = System.currentTimeMillis()
        Thread {
            // A moment at most for the film or series it is; the card does not wait longer.
            val task = java.util.concurrent.FutureTask { runCatching { LiveTv.lookUp(p.title) }.getOrNull() }
            Thread(task).start()
            val found = try { task.get(1_500, java.util.concurrent.TimeUnit.MILLISECONDS) } catch (e: Exception) { null }
            runOnUiThread { if (!isFinishing) card(ch, p, found, t) }
        }.start()
    }

    private fun card(ch: LiveTv.Channel, p: LiveGuide.Prog, found: Pick?, t: Long) {
        val on = t in p.start until p.end
        val later = p.start > t
        val set = later && LiveReminders.isSet(this, ch.key, p.start)
        val kind = found?.let { f -> listOf(if (f.isSeries) "Dizi" else "Film", f.year, f.genres.firstOrNull().orEmpty()).filter { it.isNotBlank() }.joinToString(" · ") }
            ?: p.kind
        val whenText = if (on) "Şimdi · ${LiveTv.untilText(p.end)}" else if (later) LiveReminders.whenText(p.start) + " – " + LiveTv.clock(p.end)
            else LiveTv.clock(p.start) + " – " + LiveTv.clock(p.end) + " · Bitti"
        val subtitle = listOf(ch.name, whenText, kind).filter { it.isNotBlank() }.joinToString("  ·  ")
        val buttons = ArrayList<Pair<String, () -> Unit>>()
        if (on) buttons.add("İzle" to { watch(ch) })
        if (later) buttons.add((if (set) "Hatırlatıcıyı kaldır" else "Hatırlat") to {
            val now = LiveReminders.toggle(this, ch.key, ch.name, p.title, p.start)
            Glass.toast(this, if (now) "Hatırlatıcı kuruldu: ${LiveReminders.whenText(p.start)} ${p.title}" else "Hatırlatıcı kaldırıldı")
            grid.invalidate()
            showChosen(ch, p)
        })
        // A series: every coming episode on this channel, not just this one.
        if ((on || later) && (found?.isSeries == true || p.kind == "Dizi")) {
            val following = LiveReminders.isSeries(this, ch.key, p.title)
            buttons.add((if (following) "Bölüm hatırlatıcısını kaldır" else "Her bölümü hatırlat") to {
                val now = LiveReminders.toggleSeries(this, ch.key, ch.name, p.title)
                Glass.toast(this, if (now) "Her yeni bölümde haber vereceğim: ${LiveTv.cleanTitle(p.title)}" else "Bölüm hatırlatıcısı kaldırıldı")
                main.postDelayed({ if (!isFinishing) { grid.invalidate(); showChosen(ch, p) } }, 1_500L)
            })
        }
        if (!on && !later) buttons.add("Kanalı aç" to { watch(ch) })
        if (found != null) buttons.add((if (found.isSeries) "Dizinin sayfası" else "Filmin sayfası") to { DetailActivity.open(this, found, full = true) })
        buttons.add("Kapat" to {})
        Dialogs.programme(this, p.title, subtitle, p.about.ifBlank { found?.overview.orEmpty() }, found?.backdrop.orEmpty(), buttons)
    }

    private fun watch(ch: LiveTv.Channel) {
        if (fromPlayer) {
            com.nuvio.tv.LeXiaLive.zapRequest = ch.key
            finish()
            overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
            return
        }
        LiveTv.watch(this, ch, channels, group, REQUEST_WATCH,
            opening = { Glass.toast(this, "${ch.name} açılıyor…") },
            failed = { Glass.toast(this, "${ch.name} şu an açılmıyor", long = true) }
        )
    }

    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_WATCH) return
        // Back from the player: the guide rests on the channel last watched.
        val key = data?.getStringExtra(com.nuvio.tv.LeXiaPlayerActivity.RESULT_LIVE_KEY).orEmpty()
        val at = channels.indexOfFirst { it.key == key }
        if (at >= 0) grid.jumpTo(at)
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}

/**
 * The guide's grid, drawn in one view (hundreds of cells would make a slow view tree on a TV):
 * the channel column, the half-hour marks, the programmes, the present minute. It keeps the remote.
 */
internal class GuideView(ctx: Context, private val ui: Ui) : View(ctx) {

    var onChosen: (LiveTv.Channel, LiveGuide.Prog?) -> Unit = { _, _ -> }
    var onPick: (LiveTv.Channel, LiveGuide.Prog?) -> Unit = { _, _ -> }
    var loader: (LiveTv.Channel, Long, Long) -> List<LiveGuide.Prog> = { _, _, _ -> emptyList() }
    var work: java.util.concurrent.ExecutorService? = null
    var onKind: () -> Unit = {}
    /** Only this kind stands out ("Film", "Spor"…); empty for all. */
    var only = ""

    private var channels: List<LiveTv.Channel> = emptyList()
    private val progs = ConcurrentHashMap<String, List<LiveGuide.Prog>>()
    private val asked = ConcurrentHashMap.newKeySet<String>()
    private val logos = ConcurrentHashMap<String, Bitmap>()
    private val logoAsked = ConcurrentHashMap.newKeySet<String>()

    private val rowH = ui.uf(86)
    private val gap = ui.uf(6)
    private val chanW = ui.uf(340)
    private val headH = ui.uf(48)
    private val side = ui.uf(64)
    private val perMin = ui.uf(9.6f)
    private val radius = ui.uf(14)

    private var row = 0
    private var firstRow = 0
    /** The moment the remote is on: the chosen programme is the one that holds it. */
    private var at = System.currentTimeMillis()
    /** The left edge of the hours shown, on a half hour. */
    private var winStart = halfHour(System.currentTimeMillis())
    private var digits = ""
    private val main = Handler(Looper.getMainLooper())

    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val text = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ui.font(600); textSize = ui.uf(22); color = Color.WHITE }
    private val small = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ui.font(500); textSize = ui.uf(17); color = C.TEXT2 }
    private val numP = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = ui.font(600); textSize = ui.uf(19); color = C.TEXT3 }
    private val rect = RectF()

    init {
        isFocusable = true
        isFocusableInTouchMode = true
    }

    fun set(list: List<LiveTv.Channel>, start: Int) {
        channels = list
        row = start.coerceIn(0, (list.size - 1).coerceAtLeast(0))
        firstRow = (row - 2).coerceAtLeast(0)
        at = System.currentTimeMillis()
        winStart = halfHour(at) - 30 * 60_000L
        changed()
    }

    /** Programmes read again (the guide has just come in). */
    fun reload() {
        asked.clear()
        progs.clear()
        changed()
    }

    fun jumpTo(i: Int) {
        row = i.coerceIn(0, (channels.size - 1).coerceAtLeast(0))
        at = System.currentTimeMillis()
        winStart = halfHour(at) - 30 * 60_000L
        changed()
    }

    fun row(): Int = row

    private fun halfHour(t: Long): Long = t - t % (30 * 60_000L)

    private fun visibleRows(): Int = ((height - headH) / (rowH + gap)).toInt().coerceAtLeast(1)
    private fun winMinutes(): Long = ((width - side * 2 - chanW) / perMin).toLong().coerceAtLeast(30)

    private fun chosen(): LiveGuide.Prog? = channels.getOrNull(row)?.let { ch -> progs[ch.key]?.firstOrNull { at in it.start until it.end } }

    private fun changed() {
        val vis = visibleRows()
        if (row < firstRow) firstRow = row
        if (row >= firstRow + vis) firstRow = row - vis + 1
        firstRow = firstRow.coerceIn(0, (channels.size - vis).coerceAtLeast(0))
        // The hours follow the chosen programme.
        val winEnd = winStart + winMinutes() * 60_000L
        if (at < winStart) winStart = halfHour(at)
        if (at >= winEnd - 15 * 60_000L) winStart = halfHour(at) - 30 * 60_000L
        load(firstRow - 3, firstRow + vis + 6)
        channels.getOrNull(row)?.let { onChosen(it, chosen()) }
        invalidate()
    }

    private fun load(from: Int, to: Int) {
        val ex = work ?: return
        val t = System.currentTimeMillis()
        for (i in from.coerceAtLeast(0)..to.coerceAtMost(channels.size - 1)) {
            val ch = channels[i]
            if (asked.add(ch.key)) ex.execute {
                val list = try { loader(ch, t - 4 * 3_600_000L, t + 36 * 3_600_000L) } catch (e: Exception) { emptyList() }
                progs[ch.key] = list
                post {
                    invalidate()
                    if (channels.getOrNull(row)?.key == ch.key) onChosen(ch, chosen())
                }
            }
            if (ch.logo.isNotBlank() && logoAsked.add(ch.key)) ex.execute {
                val b = try { Net.bitmap(ch.logo, ui.u(110), opaque = false) } catch (e: Exception) { null }
                if (b != null) {
                    logos[ch.key] = b
                    post { invalidate() }
                }
            }
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        changed()
    }

    // ── The remote ──────────────────────────────────────────────────────────────

    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        if (channels.isEmpty()) return super.onKeyDown(keyCode, event)
        val digit = when (keyCode) {
            in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 -> keyCode - KeyEvent.KEYCODE_0
            in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 -> keyCode - KeyEvent.KEYCODE_NUMPAD_0
            else -> -1
        }
        if (digit >= 0) {
            typed(digit)
            return true
        }
        when (keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> step(-1)
            KeyEvent.KEYCODE_DPAD_DOWN -> step(1)
            KeyEvent.KEYCODE_CHANNEL_UP, KeyEvent.KEYCODE_PAGE_UP -> step(-visibleRows())
            KeyEvent.KEYCODE_CHANNEL_DOWN, KeyEvent.KEYCODE_PAGE_DOWN -> step(visibleRows())
            KeyEvent.KEYCODE_DPAD_LEFT -> side(-1)
            KeyEvent.KEYCODE_DPAD_RIGHT -> side(1)
            // Red (or Rehber) again: the guide closes, as it opened.
            KeyEvent.KEYCODE_PROG_RED, KeyEvent.KEYCODE_GUIDE -> (context as? android.app.Activity)?.finish()
            KeyEvent.KEYCODE_PROG_BLUE -> if (event.repeatCount == 0) onKind()
            KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> {
                if (event.repeatCount == 0) channels.getOrNull(row)?.let { onPick(it, chosen()) }
            }
            else -> return super.onKeyDown(keyCode, event)
        }
        return true
    }

    private fun step(by: Int) {
        val to = (row + by).coerceIn(0, channels.size - 1)
        if (to == row) return
        row = to
        changed()
    }

    /** ◀ ▶: the programme before or after; with none known, half an hour. */
    private fun side(by: Int) {
        val now = System.currentTimeMillis()
        val list = channels.getOrNull(row)?.let { progs[it.key] }.orEmpty()
        val cur = list.indexOfFirst { at in it.start until it.end }
        val target = when {
            cur >= 0 -> list.getOrNull(cur + by)
            by > 0 -> list.firstOrNull { it.start > at }
            else -> list.lastOrNull { it.end <= at }
        }
        val next = target?.start ?: (at + by * 30 * 60_000L)
        // Not further back than the guide keeps, nor more than a day and a half ahead.
        if (next < now - 4 * 3_600_000L || next > now + 36 * 3_600_000L) return
        at = next
        changed()
    }

    private fun typed(d: Int) {
        digits = (if (digits.length >= 4) "" else digits) + d
        val n = digits.toIntOrNull() ?: return
        channels.indexOfFirst { it.number == n }.takeIf { it >= 0 }?.let {
            row = it
            changed()
        }
        main.removeCallbacksAndMessages(null)
        main.postDelayed({ digits = ""; invalidate() }, 1_600L)
        invalidate()
    }

    // ── Drawing ─────────────────────────────────────────────────────────────────

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val now = System.currentTimeMillis()
        val left = side + chanW
        val right = width - side
        val winEnd = winStart + winMinutes() * 60_000L
        val reminders = LiveReminders.all(context).map { "${it.key}|${it.start}" }.toSet()
        fun x(t: Long) = left + (t - winStart) / 60_000f * perMin

        // Half-hour marks.
        var mark = winStart
        while (mark < winEnd) {
            val mx = x(mark)
            small.color = C.TEXT3
            canvas.drawText(LiveTv.clock(mark), mx + ui.uf(8), headH - ui.uf(16), small)
            fill.color = Color.argb(30, 255, 255, 255)
            canvas.drawRect(mx, headH - ui.uf(8), mx + ui.uf(1.5f), height.toFloat(), fill)
            mark += 30 * 60_000L
        }

        val vis = visibleRows()
        for (i in 0 until vis) {
            val idx = firstRow + i
            val ch = channels.getOrNull(idx) ?: break
            val top = headH + i * (rowH + gap)
            val bottom = top + rowH
            val mine = idx == row
            // The channel.
            rect.set(side, top, side + chanW - gap, bottom)
            fill.color = if (mine) Color.argb(46, 255, 255, 255) else Color.argb(18, 255, 255, 255)
            canvas.drawRoundRect(rect, radius, radius, fill)
            var cx = side + ui.uf(16)
            if (ch.number > 0) {
                numP.color = if (mine) Color.WHITE else C.TEXT3
                canvas.drawText("${ch.number}", cx, top + rowH / 2 + ui.uf(7), numP)
            }
            cx += ui.uf(54)
            val logo = logos[ch.key]
            if (logo != null) {
                val lh = rowH - ui.uf(30)
                val lw = (logo.width.toFloat() / logo.height * lh).coerceAtMost(ui.uf(96))
                val lhh = lw / logo.width * logo.height
                rect.set(cx, top + (rowH - lhh) / 2, cx + lw, top + (rowH + lhh) / 2)
                canvas.drawBitmap(logo, null, rect, null)
            }
            cx += ui.uf(108)
            text.color = Color.WHITE
            text.textSize = ui.uf(20)
            canvas.drawText(TextUtils.ellipsize(ch.name, text, side + chanW - gap - cx - ui.uf(12), TextUtils.TruncateAt.END).toString(), cx, top + rowH / 2 + ui.uf(7), text)

            // Its programmes.
            canvas.save()
            canvas.clipRect(left, top, right, bottom)
            val list = progs[ch.key]
            if (list.isNullOrEmpty()) {
                rect.set(left, top, right, bottom)
                fill.color = if (mine) Color.WHITE else Color.argb(14, 255, 255, 255)
                canvas.drawRoundRect(rect, radius, radius, fill)
                small.color = if (mine) Color.parseColor("#111216") else C.TEXT3
                canvas.drawText(if (list == null) "…" else "Program bilgisi yok", left + ui.uf(20), top + rowH / 2 + ui.uf(6), small)
            } else {
                for (p in list) {
                    if (p.end <= winStart || p.start >= winEnd) continue
                    val x0 = maxOf(x(p.start), left) + gap / 2
                    val x1 = minOf(x(p.end), right.toFloat()) - gap / 2
                    if (x1 - x0 < ui.uf(4)) continue
                    val chosen = mine && at in p.start until p.end
                    val live = now in p.start until p.end
                    // Another kind than the one asked for, or over: faint.
                    val past = p.end <= now || (only.isNotEmpty() && p.kind != only)
                    val tone = LiveGuide.kindColor(p.kind)
                    rect.set(x0, top, x1, bottom)
                    fill.color = when {
                        chosen -> Color.WHITE
                        past -> Color.argb(10, 255, 255, 255)
                        tone != 0 -> Color.argb(if (live) 62 else 34, Color.red(tone), Color.green(tone), Color.blue(tone))
                        live -> Color.argb(40, 255, 255, 255)
                        else -> Color.argb(22, 255, 255, 255)
                    }
                    canvas.drawRoundRect(rect, radius, radius, fill)
                    // Its kind, a thin bar at the left.
                    if (tone != 0 && x1 - x0 > ui.uf(30)) {
                        fill.color = if (past && !chosen) Color.argb(90, Color.red(tone), Color.green(tone), Color.blue(tone)) else tone
                        rect.set(x0 + ui.uf(7), top + ui.uf(16), x0 + ui.uf(11), bottom - ui.uf(16))
                        canvas.drawRoundRect(rect, ui.uf(2), ui.uf(2), fill)
                    }
                    // How far what is on now has gone, a thin line at the bottom.
                    if (live && !chosen) {
                        fill.color = Color.argb(90, 255, 255, 255)
                        canvas.drawRect(x0 + radius / 2, bottom - ui.uf(4), x0 + (x(now) - x0).coerceIn(0f, x1 - x0) , bottom - ui.uf(1.5f), fill)
                    }
                    val reminded = p.start > now && "${ch.key}|${p.start}" in reminders
                    val tx = if (tone != 0 && x1 - x0 > ui.uf(30)) ui.uf(22) else ui.uf(14)
                    val room = x1 - x0 - tx - ui.uf(14) - if (reminded) ui.uf(26) else 0f
                    if (room > ui.uf(24)) {
                        text.textSize = ui.uf(20)
                        text.color = when {
                            chosen -> Color.parseColor("#111216")
                            past -> C.TEXT3
                            else -> Color.WHITE
                        }
                        canvas.drawText(TextUtils.ellipsize(p.title, text, room, TextUtils.TruncateAt.END).toString(), x0 + tx, top + ui.uf(36), text)
                        small.color = if (chosen) Color.parseColor("#55575E") else C.TEXT3
                        canvas.drawText(TextUtils.ellipsize("${LiveTv.clock(p.start)} – ${LiveTv.clock(p.end)}", small, room, TextUtils.TruncateAt.END).toString(), x0 + tx, top + ui.uf(64), small)
                    }
                    if (reminded) {
                        fill.color = Color.parseColor("#FF9F0A")
                        canvas.drawCircle(x1 - ui.uf(18), top + ui.uf(18), ui.uf(7), fill)
                    }
                }
            }
            canvas.restore()
        }

        // The present minute.
        if (now in winStart until winEnd) {
            val nx = x(now)
            fill.color = Color.parseColor("#FF3B30")
            canvas.drawRect(nx - ui.uf(1.5f), headH - ui.uf(6), nx + ui.uf(1.5f), headH + vis * (rowH + gap), fill)
            canvas.drawCircle(nx, headH - ui.uf(6), ui.uf(6), fill)
        }

        // The number being typed.
        if (digits.isNotEmpty()) {
            text.textSize = ui.uf(44)
            text.color = Color.WHITE
            val tw = text.measureText(digits)
            rect.set(width - side - tw - ui.uf(48), headH + ui.uf(12), width - side, headH + ui.uf(92))
            fill.color = Color.argb(230, 22, 23, 28)
            canvas.drawRoundRect(rect, radius, radius, fill)
            canvas.drawText(digits, rect.left + ui.uf(24), rect.bottom - ui.uf(22), text)
        }
    }
}
