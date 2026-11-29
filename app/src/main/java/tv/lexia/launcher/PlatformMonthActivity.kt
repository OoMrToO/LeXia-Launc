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
 * "Bu ay platformlarda yeni": what came out on each platform lately, one platform at a time. The
 * platform is only information: every title opens its page in LeXia and plays from its sources
 * (TV, 25 Kasım: no subscription advice, no platform app). Was "Bu ay hangi platform?".
 */
class PlatformMonthActivity : Activity() {

    companion object {
        fun open(a: Activity) {
            a.startActivity(Intent(a, PlatformMonthActivity::class.java))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }

        /** Platform name to today's new titles there ("Platformlarda yeni"), most first. */
        fun fresh(ctx: Context): List<Pair<String, List<Pick>>> = try {
            val a = JSONObject(java.io.File(ctx.filesDir, "pick.json").readText()).optJSONArray("platforms")
            val by = LinkedHashMap<String, MutableList<Pick>>()
            if (a != null) for (i in 0 until a.length()) {
                val p = Pick.from(a.getJSONObject(i))
                if (p.provider.isNotBlank() && p.poster.isNotBlank()) by.getOrPut(p.provider) { ArrayList() }.add(p)
            }
            by.entries.sortedWith(compareBy({ -it.value.size }, { it.key })).map { it.key to it.value.distinctBy { p -> p.key } }
        } catch (_: Exception) {
            emptyList()
        }

        /** Platform name to the Listem films found there; free ones under "" ; with nothing known left out. */
        fun tally(ctx: Context): Triple<List<Pair<String, List<Pick>>>, List<Pick>, Int> {
            val prefs = Prefs(ctx)
            val today = HashMap<String, Pick>()
            try {
                val o = JSONObject(java.io.File(ctx.filesDir, "pick.json").readText())
                for (n in listOf("picks", "platforms", "top10", "top10tv", "cinema", "soon", "local", "history")) {
                    val a = o.optJSONArray(n) ?: continue
                    for (i in 0 until a.length()) {
                        val p = Pick.from(a.getJSONObject(i))
                        if (!today.containsKey(p.key) || p.provider.isNotEmpty()) today[p.key] = p
                    }
                }
            } catch (e: Exception) {
            }
            val by = LinkedHashMap<String, MutableList<Pick>>()
            val free = ArrayList<Pick>()
            var unknown = 0
            for (saved in prefs.watchlist.filter { it.key !in prefs.watched }) {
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
    /** Platform to its new titles (today's "Platformlarda yeni"), the platform with most first. */
    private var fresh: List<Pair<String, List<Pick>>> = emptyList()
    /** Platform to the Listem films found there. */
    private var listed: Map<String, List<Pick>> = emptyMap()
    private var at = 0
    private val tr = Locale("tr", "TR")

    /** The chosen film's picture behind the page, softly changing as the remote moves. */
    private lateinit var backdrop: ImageView
    private val pictureSoon = android.os.Handler(android.os.Looper.getMainLooper())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        ui = Ui(this)
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.parseColor("#0A0B10"))
        backdrop = ImageView(this).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            alpha = 0.55f
        }
        frame.addView(backdrop, ui.fl(ui.match, ui.match))
        // Dark from the left (where the words are) and from the bottom: the film shows on the right.
        frame.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(Color.argb(240, 8, 9, 13), Color.argb(170, 8, 9, 13), Color.argb(60, 8, 9, 13)))
        }, ui.fl(ui.match, ui.match))
        frame.addView(View(this).apply {
            background = GradientDrawable(GradientDrawable.Orientation.BOTTOM_TOP,
                intArrayOf(Color.argb(235, 8, 9, 13), Color.TRANSPARENT))
        }, ui.fl(ui.match, ui.u(360), android.view.Gravity.BOTTOM))
        body = ui.vbox()
        body.setPadding(ui.u(130), ui.u(80), ui.u(130), ui.u(60))
        body.clipChildren = false
        body.clipToPadding = false
        frame.addView(body, ui.fl(ui.match, ui.match))
        setContentView(frame)
        Sound.attach(this)
        // The list is read off the main thread: the page opens at once.
        Thread {
            val f = fresh(this)
            val l = tally(this).first.toMap()
            runOnUiThread {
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
        body.removeAllViews()
        (body.parent as View).background = null
        body.addView(ui.label("BU AY PLATFORMLARDA"))
        if (fresh.isEmpty()) {
            body.addView(ui.text("Platformlarda yeni yapım bulunamadı.", 68, C.TEXT, 800), ui.ll(ui.wrap, ui.wrap, top = 14))
            val l = ui.text("Liste her gün yenilenir; biraz sonra yeniden bak.", 28, C.TEXT2, 400)
            body.addView(l, ui.ll(ui.wrap, ui.wrap, top = 14))
            val back = ui.pill("Ana ekrana dön", 64, 23, primary = true)
            back.setOnClickListener { finish() }
            body.addView(back, ui.ll(ui.wrap, ui.u(64), top = 40))
            back.requestFocus()
            return
        }
        at = at.coerceIn(0, fresh.size - 1)
        val (name, films) = fresh[at]
        val accent = colorOf(name)
        (body.parent as View).background = ui.gradient(
            GradientDrawable.Orientation.TL_BR,
            Fx.blend(accent, Color.parseColor("#0A0B10"), 0.72f), Color.parseColor("#0A0B10"), Color.parseColor("#0A0B10")
        )
        body.addView(ui.text("${TrailerActivity.locative(name)} yeni", 68, C.TEXT, 800).also { it.letterSpacing = -0.02f }, ui.ll(ui.wrap, ui.wrap, top = 14))
        // The platform is only where it came out: everything here plays in LeXia (TV, 25 Kasım).
        val mine = listed[name]?.size ?: 0
        val sub = "${films.size} yeni yapım  ·  hepsi LeXia kaynaklarında izlenebilir" +
            (if (mine > 0) "  ·  listendeki $mine film de burada" else "")
        body.addView(ui.text(sub, 28, C.TEXT2, 400), ui.ll(ui.wrap, ui.wrap, top = 14))

        // The platforms, one button each: the chosen one lit.
        val tabs = ui.hbox()
        tabs.clipChildren = false
        tabs.clipToPadding = false
        var chosen: View? = null
        fresh.forEachIndexed { i, (n, list) ->
            val b = ui.pill("$n  ${list.size}", 58, 21, primary = i == at)
            b.setOnClickListener {
                if (i == at) return@setOnClickListener
                at = i
                show()
            }
            tabs.addView(b, ui.ll(ui.wrap, ui.u(58), right = 14))
            if (i == at) chosen = b
        }
        val tabScroll = android.widget.HorizontalScrollView(this)
        tabScroll.isHorizontalScrollBarEnabled = false
        tabScroll.clipChildren = false
        tabScroll.addView(tabs)
        body.addView(tabScroll, ui.ll(ui.match, ui.wrap, top = 44))

        // Its new titles: OK opens the film's page, where it plays.
        val posters = ui.hbox()
        posters.clipChildren = false
        posters.clipToPadding = false
        posters.setPadding(ui.u(6), ui.u(24), ui.u(60), ui.u(24))
        for (p in films.take(30)) posters.addView(poster(p))
        val row = android.widget.HorizontalScrollView(this)
        row.isHorizontalScrollBarEnabled = false
        row.clipChildren = false
        row.clipToPadding = false
        row.addView(posters)
        body.addView(row, ui.ll(ui.match, ui.wrap, top = 20))
        val title = ui.text(films.first().title, 34, C.TEXT, 700)
        body.addView(title, ui.ll(ui.wrap, ui.wrap, top = 6))
        val story = ui.text("", 22, C.TEXT2, 400)
        story.maxLines = 2
        story.ellipsize = android.text.TextUtils.TruncateAt.END
        story.maxWidth = ui.u(1100)
        story.setLineSpacing(0f, 1.15f)
        body.addView(story, ui.ll(ui.wrap, ui.wrap, top = 8))
        for (k in 0 until posters.childCount) {
            val v = posters.getChildAt(k)
            val p = films[k]
            val glow = (v.getTag(R.id.lexia_anim) as? (Boolean) -> Unit)
            v.setOnFocusChangeListener { _, f ->
                ui.lift(v, f, 1.08f)
                glow?.invoke(f)
                if (f) {
                    title.text = listOfNotNull(p.title, p.year.takeIf { it.isNotBlank() }, p.genres.firstOrNull()).joinToString("  ·  ")
                    story.text = p.overview
                    showPicture(p)
                }
            }
            v.setOnClickListener { DetailActivity.open(this, p) }
        }
        (chosen ?: posters.getChildAt(0))?.requestFocus()
    }

    /** The film's picture behind the page, a moment after the remote stops on it. */
    private fun showPicture(p: Pick) {
        pictureSoon.removeCallbacksAndMessages(null)
        if (p.backdrop.isBlank()) return
        pictureSoon.postDelayed({
            if (isFinishing) return@postDelayed
            Img.load(this, "w1280", p.backdrop, resources.displayMetrics.widthPixels, backdrop, opaque = false)
        }, 260)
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
        Img.load(this, "w500", p.poster, ui.u(150), img)
        box.layoutParams = ui.ll(ui.u(150), ui.u(225), right = 18)
        box.isFocusable = true
        return box
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
