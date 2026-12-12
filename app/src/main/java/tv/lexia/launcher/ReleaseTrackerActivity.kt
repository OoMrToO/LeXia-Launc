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

    private data class Tracked(
        val pick: Pick,
        val platforms: List<String>,
        val theatricalDate: String,
        val digitalDate: String,
        val arrival: String
    )

    companion object {
        fun open(a: Activity) {
            a.startActivity(Intent(a, ReleaseTrackerActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        private val dayPattern = Regex("^\\d{4}-\\d{2}-\\d{2}$")

        private fun tracked(ctx: android.content.Context): List<Tracked> {
            val saved = Prefs(ctx).watchlist
            if (saved.isEmpty()) return emptyList()

            val feed = try {
                JSONObject(java.io.File(ctx.filesDir, "pick.json").readText())
            } catch (_: Exception) {
                JSONObject()
            }
            val details = HashMap<String, MutableList<Pick>>()
            val cinemas = HashMap<String, Pick>()
            val digitals = HashMap<String, Pick>()
            for (bucket in listOf("platforms", "cinema", "soon", "digital")) {
                val items = feed.optJSONArray(bucket) ?: continue
                for (i in 0 until items.length()) {
                    val p = runCatching { Pick.from(items.getJSONObject(i)) }.getOrNull() ?: continue
                    details.getOrPut(p.key) { ArrayList() }.add(p)
                    if (bucket == "cinema" || bucket == "soon") cinemas[p.key] = p
                    if (bucket == "digital") digitals[p.key] = p
                }
            }

            return saved.map { original ->
                val current = details[original.key].orEmpty()
                val platformItems = current.filter { PlatformCatalog.valid(it.provider) }
                val platforms = PlatformCatalog.validNames(
                    listOfNotNull(original.provider.takeIf { it.isNotBlank() }) +
                        original.where + platformItems.map { it.provider } + current.flatMap { it.where }
                )
                val theatrical = cinemas[original.key]?.release?.takeIf(dayPattern::matches).orEmpty()
                val digital = digitals[original.key]?.digital?.takeIf(dayPattern::matches).orEmpty()
                val latestArrival = platformItems.map { it.provider to it.added }
                    .filter { (_, date) -> dayPattern.matches(date) }
                    .maxByOrNull { it.second }
                    ?.let { (name, date) -> "$name · ${dateLabel(date)}" }.orEmpty()
                val best = current.firstOrNull { it.provider.isNotBlank() } ?: current.firstOrNull()
                val pick = Pick.from(JSONObject(original.toJson().toString()).apply {
                        put(
                            "provider",
                            listOfNotNull(
                                original.provider.takeIf { PlatformCatalog.valid(it) },
                                best?.provider?.takeIf { PlatformCatalog.valid(it) }
                            ).firstOrNull().orEmpty()
                        )
                        put("release", theatrical)
                        put("digital", digital)
                        if (best != null) {
                            if (best.backdrop.isNotBlank()) put("backdrop", best.backdrop)
                            if (best.poster.isNotBlank()) put("poster", best.poster)
                        }
                        if (best != null && PlatformCatalog.valid(best.provider)) {
                            put("provider", best.provider)
                            put("added", best.added)
                        }
                        put("where", org.json.JSONArray(platforms))
                    })
                Tracked(pick, platforms, theatrical, digital, latestArrival)
            }
        }

        private fun dateLabel(value: String): String {
            return try {
                val date = SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(value) ?: return value
                SimpleDateFormat("d MMM", Locale("tr", "TR")).format(date)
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

        val upcoming = titles.filter { hasFuture(it.theatricalDate) || hasFuture(it.digitalDate) }
            .sortedBy { listOf(it.theatricalDate, it.digitalDate).filter(::hasFuture).minOrNull().orEmpty() }
        val available = titles.filter { it.platforms.isNotEmpty() }
            .sortedWith(compareByDescending<Tracked> { it.arrival.isNotEmpty() }.thenBy { it.pick.title.lowercase(Locale("tr", "TR")) })
        val unknown = titles.filter { it.platforms.isEmpty() && !hasFuture(it.theatricalDate) && !hasFuture(it.digitalDate) }

        section("YAKLAŞAN VİZYON VE DİJİTAL ÇIKIŞLAR", upcoming, ::upcomingLine)
        section("TÜRKİYE'DE İZLENEBİLİR", available) { item ->
            buildString {
                append(item.platforms.joinToString(" · "))
                if (item.arrival.isNotEmpty()) append("\nYeni geldi: ").append(item.arrival)
            }
        }
        section("YAYIN BİLGİSİ BEKLENİYOR", unknown) { "Yeni yayın tarihi veya Türkiye platformu henüz bulunamadı." }
        content.findViewWithTag<View>("tracker:first")?.requestFocus()
    }

    private fun hasFuture(date: String): Boolean =
        date.isNotBlank() && dayPattern.matches(date) && Episodes.daysUntil(date)?.let { it >= 0 } == true

    private fun upcomingLine(item: Tracked): String = buildList {
        if (hasFuture(item.theatricalDate)) add("Sinema · ${dateLabel(item.theatricalDate)}")
        if (hasFuture(item.digitalDate)) add("Dijital · ${dateLabel(item.digitalDate)}")
        if (item.platforms.isNotEmpty()) add("Şimdi: ${item.platforms.joinToString(" · ")}")
    }.joinToString("\n").ifBlank { "Yaklaşan tarih bulunamadı." }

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
