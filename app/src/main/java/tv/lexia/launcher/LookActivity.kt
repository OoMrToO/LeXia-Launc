package tv.lexia.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Bundle
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import org.json.JSONObject

/**
 * "Resmini seç": a title's scene pictures (TMDB) along the bottom, the one under the remote on the
 * whole screen. OK makes it the title's picture everywhere ([Looks.pick]); the first card leaves the
 * choice to LeXia again. Geri changes nothing.
 */
class LookActivity : Activity() {

    companion object {
        private const val PICK = "pick"
        private const val MAX = 24

        fun open(a: Activity, p: Pick) {
            a.startActivity(Intent(a, LookActivity::class.java).putExtra(PICK, p.toJson().toString()))
            a.overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
        }
    }

    private lateinit var ui: Ui
    private lateinit var film: Pick
    private lateinit var row: android.widget.LinearLayout
    private lateinit var note: android.widget.TextView
    /** Two pictures that take turns, the new one coming in over the old. */
    private val pics = arrayOfNulls<ImageView>(2)
    private var front = 0
    private var wanted = ""
    private val show = Runnable { showBig() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val p = try { Pick.from(JSONObject(intent.getStringExtra(PICK).orEmpty())) } catch (_: Exception) { null }
        if (p == null || p.id <= 0) {
            finish()
            return
        }
        film = p
        ui = Ui(this)
        val m = ui.match
        val w = ui.wrap
        val frame = FrameLayout(this)
        frame.setBackgroundColor(Color.BLACK)
        for (i in 0..1) {
            val v = ImageView(this)
            v.scaleType = ImageView.ScaleType.CENTER_CROP
            v.alpha = 0f
            frame.addView(v, ui.fl(m, m))
            pics[i] = v
        }
        frame.addView(Fx.vignette(this), ui.fl(m, m))
        val low = View(this)
        low.background = ui.gradient(
            GradientDrawable.Orientation.TOP_BOTTOM,
            Color.argb(0, 0, 0, 0), Color.argb(150, 0, 0, 0), Color.argb(235, 0, 0, 0)
        )
        frame.addView(low, ui.fl(m, (resources.displayMetrics.heightPixels * 0.55f).toInt(), Gravity.BOTTOM))

        val col = ui.vbox()
        col.clipChildren = false
        col.clipToPadding = false
        val words = ui.vbox()
        words.setPadding(ui.u(110), 0, ui.u(110), 0)
        words.addView(ui.label("RESMİNİ SEÇ"))
        val title = ui.text(film.title, 52, C.TEXT, 800)
        title.maxLines = 1
        title.ellipsize = TextUtils.TruncateAt.END
        title.setShadowLayer(ui.uf(24), 0f, ui.uf(3), Color.argb(140, 0, 0, 0))
        HomeLook.tintTitle(title, 0)
        words.addView(title, ui.ll(w, w, top = 10))
        note = ui.text("Resimler getiriliyor…", 21, C.TEXT2, 500)
        words.addView(note, ui.ll(w, w, top = 10))
        col.addView(words, ui.ll(m, w))
        row = ui.hbox()
        row.clipChildren = false
        row.clipToPadding = false
        val s = HorizontalScrollView(this)
        s.isHorizontalScrollBarEnabled = false
        s.overScrollMode = View.OVER_SCROLL_NEVER
        s.clipChildren = false
        s.clipToPadding = false
        s.setPadding(ui.u(110), ui.u(26), ui.u(110), ui.u(56))
        s.addView(row)
        col.addView(s, ui.ll(m, w))
        frame.addView(col, ui.fl(m, w, Gravity.BOTTOM))
        setContentView(frame)
        window.setBackgroundDrawable(null)
        Sound.attach(this)
        wanted = film.backdrop
        showBig()
        load()
    }

    private fun load() {
        note.text = "Resimler getiriliyor…"
        val own = film.identityBackdrop
        val now = film.backdrop
        Thread {
            val found = try { TmdbDiscover.scenes(film, MAX) } catch (_: Exception) { emptyList() }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                row.removeAllViews()
                val chosen = Looks.picked(film.kind, film.id)
                val paths = (listOf(now, own) + film.looks.map { it.path } + found).filter { it.isNotEmpty() }.distinct().take(MAX)
                if (paths.size < 2) {
                    note.text = if (found.isEmpty()) "Başka resim bulunamadı ya da bağlantı yok." else "Bu yapımın başka resmi yok."
                }
                else note.text = "Seçtiğin resim ana ekranda, listelerde ve film sayfasında görünür."
                if (chosen != null) row.addView(card("", "LeXia seçsin"))
                for (p in paths) row.addView(card(p, if (p == chosen) "Senin seçimin" else if (p == now) "Şimdiki resim" else ""))
                (row.getChildAt(if (chosen != null) 1 else 0) as? android.view.ViewGroup)?.getChildAt(0)?.requestFocus()
            }
        }.start()
    }

    /** One picture; [path] empty: "LeXia seçsin". */
    private fun card(path: String, name: String): View {
        val col = ui.vbox()
        col.clipChildren = false
        val box = FrameLayout(this)
        box.isFocusable = true
        box.isClickable = true
        box.background = ui.round(C.CARD, D.CARD)
        box.clipToOutline = true
        if (path.isNotEmpty()) {
            val img = ImageView(this)
            img.scaleType = ImageView.ScaleType.CENTER_CROP
            box.addView(img, ui.fl(ui.match, ui.match))
            Img.load(this, "w780", path, ui.u(300), img)
        } else {
            val icon = ImageView(this)
            icon.setImageResource(R.drawable.ic_dice)
            icon.setColorFilter(C.TEXT, android.graphics.PorterDuff.Mode.SRC_IN)
            box.addView(icon, ui.fl(ui.u(48), ui.u(48), Gravity.CENTER))
        }
        val fx = Fx.decorate(ui, box, D.CARD)
        val t = ui.text(name, 17, C.TEXT2, 600)
        t.gravity = Gravity.CENTER
        t.maxLines = 1
        box.setOnFocusChangeListener { _, f ->
            ui.lift(box, f, 1.08f, 30)
            fx(f)
            t.setTextColor(if (f) C.TEXT else C.TEXT2)
            if (f) {
                wanted = path.ifEmpty { film.identityBackdrop }
                // A picture a moment after the remote stops: passing cards download nothing large.
                row.removeCallbacks(show)
                row.postDelayed(show, 260)
            }
        }
        box.setOnClickListener {
            Looks.pick(Prefs(this), film, path.ifEmpty { null })
            Sound.event(Sound.ADD)
            finish()
        }
        col.addView(box, ui.ll(ui.u(300), ui.u(169)))
        col.addView(t, ui.ll(ui.u(300), ui.wrap, top = 14))
        col.layoutParams = ui.ll(ui.wrap, ui.wrap, right = 28)
        return col
    }

    private fun showBig() {
        val path = wanted
        if (path.isEmpty()) return
        val back = if (pics[front]?.drawable == null) front else 1 - front
        val v = pics[back] ?: return
        val old = pics[1 - back]
        val wide = resources.displayMetrics.widthPixels
        Img.load(this, Img.backdropSize(wide), path, wide, v) { ok ->
            if (!ok || isFinishing || wanted != path) return@load
            front = back
            v.animate().cancel()
            old?.animate()?.cancel()
            v.animate().alpha(1f).setDuration(D.MED).start()
            if (old !== v) old?.animate()?.alpha(0f)?.setDuration(D.SLOW)?.start()
        }
    }

    override fun dispatchGenericMotionEvent(ev: android.view.MotionEvent): Boolean =
        Pointer.handle(this, ev) || super.dispatchGenericMotionEvent(ev)

    override fun onDestroy() {
        if (::row.isInitialized) row.removeCallbacks(show)
        super.onDestroy()
    }

    override fun finish() {
        super.finish()
        overridePendingTransition(R.anim.lx_in, R.anim.lx_out)
    }
}
