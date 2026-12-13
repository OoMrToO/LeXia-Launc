package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Locale

/** Listem's cinema, digital and Turkish-platform release dates in one place. */
class ReleaseTrackerActivity : Activity() {

    /** One Listem title and where it stands in Turkey; it is shown in exactly one section. */
    private data class Tracked(
        val pick: Pick,
        /** Turkish subscription platforms it is on now. */
        val platforms: List<String>,
        /** The nearest announced day ahead ("" none) and what happens then. */
        val next: String,
        val nextWhat: String,
        /** In Turkish cinemas since this day (last 60 days), else "". */
        val inCinema: String
    )

    companion object {
        fun open(a: Activity) {
            a.startActivity(Intent(a, ReleaseTrackerActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        private val dayPattern = Regex("^\\d{4}-\\d{2}-\\d{2}$")
        /** TMDB's answers for 6 hours: the page opens at once the second time. */
        private val cache = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, JSONObject>>()

        private fun details(p: Pick): JSONObject? {
            if (p.id <= 0) return null
            val kind = if (p.isSeries) "tv" else "movie"
            val key = "$kind:${p.id}"
            cache[key]?.let { (at, o) -> if (System.currentTimeMillis() - at < 6 * 3600_000L) return o }
            val extra = if (p.isSeries) "watch/providers" else "watch/providers,release_dates"
            val o = TmdbDiscover.json("$kind/${p.id}", mapOf("append_to_response" to extra)) ?: return null
            cache[key] = System.currentTimeMillis() to o
            return o
        }

        private fun platformsOf(o: JSONObject): List<String> {
            val tr = o.optJSONObject("watch/providers")?.optJSONObject("results")?.optJSONObject("TR") ?: return emptyList()
            val a = tr.optJSONArray("flatrate") ?: return emptyList()
            return PlatformCatalog.validNames((0 until a.length()).map { a.optJSONObject(it)?.optString("provider_name").orEmpty() })
        }

        private fun trDates(o: JSONObject, types: Set<Int>): List<String> {
            val all = o.optJSONObject("release_dates")?.optJSONArray("results") ?: return emptyList()
            for (i in 0 until all.length()) {
                val c = all.optJSONObject(i) ?: continue
                if (c.optString("iso_3166_1") != "TR") continue
                val d = c.optJSONArray("release_dates") ?: return emptyList()
                return (0 until d.length()).mapNotNull { d.optJSONObject(it) }
                    .filter { it.optInt("type") in types }
                    .map { it.optString("release_date").take(10) }.filter(dayPattern::matches).sorted()
            }
            return emptyList()
        }

        private fun track(saved: Pick): Tracked {
            val o = details(saved)
                ?: return Tracked(saved, PlatformCatalog.validNames(saved.where), "", "", "")
            val platforms = platformsOf(o)
            fun ahead(d: String) = (Episodes.daysUntil(d) ?: -1) >= 0
            if (saved.isSeries) {
                val n = o.optJSONObject("next_episode_to_air")
                val day = n?.optString("air_date").orEmpty()
                if (dayPattern.matches(day) && ahead(day)) {
                    val season = n!!.optInt("season_number")
                    val episode = n.optInt("episode_number")
                    val what = if (episode == 1) "$season. sezon başlıyor" else "$season. sezon $episode. bölüm"
                    return Tracked(saved, platforms, day, what, "")
                }
                return Tracked(saved, platforms, "", "", "")
            }
            val cinema = trDates(o, setOf(2, 3))
            val digital = trDates(o, setOf(4))
            val nextCinema = cinema.firstOrNull(::ahead)
            val nextDigital = digital.firstOrNull(::ahead)
            val next = listOfNotNull(nextCinema?.let { it to "Sinemada" }, nextDigital?.let { it to "Dijitalde" })
                .minByOrNull { it.first }
            val since = cinema.lastOrNull { !ahead(it) }?.takeIf { (Episodes.daysUntil(it) ?: -999) >= -60 }.orEmpty()
            return Tracked(saved, platforms, next?.first.orEmpty(), next?.second.orEmpty(), since)
        }

        private fun tracked(ctx: android.content.Context): List<Tracked> {
            val saved = Prefs(ctx).watchlist.take(60)
            if (saved.isEmpty()) return emptyList()
            val pool = java.util.concurrent.Executors.newFixedThreadPool(4)
            return try {
                saved.map { p -> pool.submit<Tracked> { track(p) } }.map { it.get() }
            } finally {
                pool.shutdown()
            }
        }

        private fun dateLabel(value: String): String {
            return try {
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(value) ?: return value
                SimpleDateFormat("d MMMM", Locale("tr", "TR")).format(date)
            } catch (_: Exception) {
                value
            }
        }
    }

    private lateinit var ui: Ui
    private lateinit var content: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val frame = FrameLayout(this).apply { setBackgroundColor(Color.parseColor("#0A0B10")) }
        frame.addView(View(this).apply { background = HomeLook.rightShade(ui) }, ui.fl(ui.match, ui.match))
        frame.addView(View(this).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(220, 8, 9, 13), Color.TRANSPARENT)
            )
        }, ui.fl(ui.match, ui.u(420), Gravity.BOTTOM))

        val page = ui.vbox().apply {
            clipChildren = false
            clipToPadding = false
            setPadding(ui.u(100), ui.u(48), ui.u(100), ui.u(24))
        }
        frame.addView(page, ui.fl(ui.match, ui.match))
        page.addView(ui.label("YAYIN TAKİPÇİSİ"))
        page.addView(ui.text("Listendeki yapımların nerede ve ne zaman yayınlanacağını takip et.", 25, C.TEXT2, 400),
            ui.ll(ui.wrap, ui.wrap, top = 8))

        val scroll = ScrollView(this).apply {
            isVerticalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
        }
        content = ui.vbox().apply {
            clipChildren = false
            clipToPadding = false
            setPadding(0, ui.u(20), 0, ui.u(60))
        }
        scroll.addView(content)
        page.addView(scroll, ui.ll(ui.match, 0, top = 12, weight = 1f))
        setContentView(frame)
        Sound.attach(this)

        content.addView(ui.text("Takip listen hazırlanıyor…", 24, C.TEXT2, 500), ui.ll(ui.wrap, ui.wrap, top = 24))
        Thread {
            val titles = tracked(this)
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                content.removeAllViews()
                show(titles)
            }
        }.start()
    }

    private fun show(titles: List<Tracked>) {
        if (titles.isEmpty()) {
            content.addView(ui.emptyState(
                R.drawable.ic_calendar,
                "Takip edilecek yapım yok",
                "Bir film veya diziyi Listem'e eklediğinde vizyon, dijital ve platform bilgileri burada görünür."
            ), ui.ll(ui.match, ui.wrap, top = 24))
            content.getChildAt(0)?.requestFocus()
            return
        }

        val tr = Locale("tr", "TR")
        val upcoming = titles.filter { it.next.isNotEmpty() }.sortedBy { it.next }
        val streaming = titles.filter { it.next.isEmpty() && it.platforms.isNotEmpty() }
            .sortedBy { it.pick.title.lowercase(tr) }
        val cinema = titles.filter { it.next.isEmpty() && it.platforms.isEmpty() && it.inCinema.isNotEmpty() }
        val unknown = titles.filter { it.next.isEmpty() && it.platforms.isEmpty() && it.inCinema.isEmpty() }

        section("YAKINDA", upcoming) { item ->
            buildString {
                append(item.nextWhat).append(" · ").append(dayWord(item.next))
                if (item.platforms.isNotEmpty()) append("\n").append(item.platforms.joinToString(" · "))
            }
        }
        section("PLATFORMDA İZLENEBİLİR", streaming) { it.platforms.joinToString(" · ") }
        section("SİNEMADA", cinema) { "${dateLabel(it.inCinema)} tarihinden beri sinemalarda" }
        section("HENÜZ BİLGİ YOK", unknown) { "Türkiye için tarih ya da platform bilgisi yok." }
        content.findViewWithTag<View>("tracker:first")?.requestFocus()
    }

    /** "bugün", "yarın", "5 gün sonra · 18 Aralık". */
    private fun dayWord(day: String): String = when (val d = Episodes.daysUntil(day)) {
        0 -> "bugün"
        1 -> "yarın"
        null -> dateLabel(day)
        else -> if (d <= 7) "$d gün sonra" else dateLabel(day)
    }

    private fun section(title: String, items: List<Tracked>, line: (Tracked) -> String) {
        if (items.isEmpty()) return
        content.addView(ui.label(title), ui.ll(ui.wrap, ui.wrap, top = 14, bottom = 8))
        items.forEach { item ->
            val card = FrameLayout(this).apply {
                if (content.findViewWithTag<View>("tracker:first") == null) tag = "tracker:first"
                background = ui.round(Color.argb(32, 255, 255, 255), 12, 1, Color.argb(35, 255, 255, 255))
                isFocusable = true
                isClickable = true
                setOnFocusChangeListener { view, focused ->
                    view.background = ui.round(
                        if (focused) Color.argb(68, 255, 255, 255) else Color.argb(32, 255, 255, 255),
                        12, 1, if (focused) Color.argb(150, 255, 255, 255) else Color.argb(35, 255, 255, 255)
                    )
                    ui.lift(view, focused, 1.025f)
                }
                setOnClickListener { DetailActivity.open(this@ReleaseTrackerActivity, item.pick, full = true) }
            }
            val row = ui.hbox().apply {
                clipChildren = false
                setPadding(ui.u(12), ui.u(10), ui.u(16), ui.u(10))
            }
            val poster = ImageView(this).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                background = ui.round(C.CARD, 8)
                clipToOutline = true
            }
            Img.load(this, "w500", item.pick.poster, ui.u(90), poster)
            row.addView(poster, ui.ll(ui.u(78), ui.u(112), right = 18))
            val info = ui.vbox()
            val name = ui.text(item.pick.title, 24, C.TEXT, 700).apply {
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }
            info.addView(name)
            info.addView(ui.text(if (item.pick.isSeries) "Dizi" else "Film", 16, C.TEXT3, 500), ui.ll(ui.wrap, ui.wrap, top = 3))
            info.addView(ui.text(line(item), 18, C.TEXT2, 500).apply {
                maxLines = 3
                ellipsize = android.text.TextUtils.TruncateAt.END
                setLineSpacing(ui.uf(2), 1.0f)
            }, ui.ll(ui.match, ui.wrap, top = 8))
            row.addView(info, ui.ll(0, ui.wrap, weight = 1f))
            card.addView(row, FrameLayout.LayoutParams(-1, -2))
            content.addView(card, ui.ll(ui.match, ui.wrap, bottom = 9))
        }
    }
}
