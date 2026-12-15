package tv.lexia.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/**
 * How a premium channel looks: its white logo (assets/premium) or, without one, its name drawn as a
 * logo ("beIN" small over "MOVIES" large); the row's glass card in the channel kind's colour.
 * Pictures are read and drawn off the main thread and kept.
 */
internal object PremiumLook {
    private val kept = ConcurrentHashMap<String, Bitmap>()
    private val lane = Executors.newSingleThreadExecutor { r -> Thread(r, "premium-logo").apply { priority = Thread.MIN_PRIORITY } }

    /** The asset path of [b]'s logo for the player ("file:///android_asset/…"), or null. */
    fun assetUri(b: PremiumTv.Brand): String? = b.logo?.let { "file:///android_asset/premium/$it.png" }

    /** [b]'s logo, [h] pixels high at most. Reads a file or draws: not on the main thread. */
    fun logo(ctx: Context, b: PremiumTv.Brand, h: Int): Bitmap? {
        val id = "${b.key}@$h"
        kept[id]?.let { return it }
        val bmp = b.logo?.let { name ->
            try {
                ctx.assets.open("premium/$name.png").use { BitmapFactory.decodeStream(it) }
            } catch (e: Exception) {
                null
            }
        } ?: wordmark(ctx, b.markTop, b.markBig, h)
        if (bmp != null) kept[id] = bmp
        return bmp
    }

    /** Sets [b]'s logo on [view] when it is ready (at once when kept). */
    fun into(ctx: Context, view: ImageView, b: PremiumTv.Brand, h: Int) {
        view.tag = b.key
        kept["${b.key}@$h"]?.let { view.setImageBitmap(it); return }
        view.setImageDrawable(null)
        val app = ctx.applicationContext
        lane.execute {
            val bmp = try { logo(app, b, h) } catch (e: Throwable) { null } ?: return@execute
            view.post { if (view.tag == b.key) view.setImageBitmap(bmp) }
        }
    }

    private fun font(ctx: Context, file: String): Typeface = try {
        Typeface.createFromAsset(ctx.assets, "fonts/$file.ttf")
    } catch (e: Exception) {
        Typeface.DEFAULT_BOLD
    }

    /** A name drawn as a logo: [top] small and spaced over [big] heavy, white on clear, [h] high. */
    fun wordmark(ctx: Context, top: String, big: String, h: Int): Bitmap? {
        if (big.isBlank()) return null
        val bigPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = font(ctx, "Inter_800ExtraBold")
            textSize = h * (if (top.isBlank()) 0.62f else 0.5f)
            letterSpacing = -0.02f
        }
        val topPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            typeface = font(ctx, "Inter_700Bold")
            textSize = h * 0.24f
            letterSpacing = 0.18f
        }
        val bw = bigPaint.measureText(big)
        val tw = if (top.isBlank()) 0f else topPaint.measureText(top)
        val w = (maxOf(bw, tw) + h * 0.1f).toInt().coerceAtLeast(1)
        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(bmp)
        val bigBase: Float
        if (top.isBlank()) {
            bigBase = h / 2f - (bigPaint.descent() + bigPaint.ascent()) / 2f
        } else {
            val topBase = -topPaint.ascent() + h * 0.02f
            c.drawText(top, (w - tw) / 2f, topBase, topPaint)
            bigBase = h - bigPaint.descent() - h * 0.04f
        }
        c.drawText(big, (w - bw) / 2f, bigBase, bigPaint)
        return bmp
    }

    /**
     * The row's card (330×186): dark glass, a thin line and a soft light in the kind's colour on the
     * left, "● CANLI" at the top, the logo in the middle, the name under it while chosen. Chosen, it
     * grows, a white ring comes and its shadow takes the kind's colour.
     */
    fun card(ctx: Context, ui: Ui, ch: PremiumTv.Channel, onFocus: () -> Unit, onClick: () -> Unit, onLong: (View) -> Unit): View {
        val k = ch.kind.color
        val box = FrameLayout(ctx)
        box.isFocusable = true
        box.isClickable = true
        box.contentDescription = ch.name
        val bg = ui.gradient(GradientDrawable.Orientation.TL_BR, Color.parseColor("#2A2D33"), Color.parseColor("#141518"), radius = D.CARD)
        bg.setStroke(ui.u(2), Color.argb(36, 255, 255, 255))
        box.background = bg
        box.clipToOutline = true
        val light = View(ctx)
        light.background = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            gradientRadius = ui.uf(210)
            setGradientCenter(0f, 0.5f)
            colors = intArrayOf(Color.argb(90, Color.red(k), Color.green(k), Color.blue(k)), Color.TRANSPARENT)
        }
        box.addView(light, ui.fl(ui.match, ui.match))
        val line = View(ctx)
        line.background = ui.round(k, 3)
        val llp = ui.fl(ui.u(6), ui.match, Gravity.START)
        llp.setMargins(0, ui.u(30), 0, ui.u(30))
        box.addView(line, llp)
        val live = LinearLayout(ctx)
        live.orientation = LinearLayout.HORIZONTAL
        live.gravity = Gravity.CENTER_VERTICAL
        val dot = View(ctx)
        dot.background = ui.round(Color.parseColor("#FF3B30"), 5)
        live.addView(dot, ui.ll(ui.u(10), ui.u(10), right = 8))
        val liveText = ui.text("CANLI", 15, Color.argb(220, 255, 255, 255), 800)
        liveText.letterSpacing = 0.12f
        live.addView(liveText)
        val tl = ui.fl(ui.wrap, ui.wrap, Gravity.TOP or Gravity.START)
        tl.setMargins(ui.u(20), ui.u(14), 0, 0)
        box.addView(live, tl)
        val logo = ImageView(ctx)
        logo.scaleType = ImageView.ScaleType.FIT_CENTER
        box.addView(logo, ui.fl(ui.u(200), ui.u(72), Gravity.CENTER))
        PremiumLook.into(ctx, logo, ch.brand, ui.u(96))
        val name = ui.text(ch.name, 16, Color.argb(200, 255, 255, 255), 600)
        name.maxLines = 1
        name.ellipsize = TextUtils.TruncateAt.END
        name.alpha = 0f
        val nlp = ui.fl(ui.wrap, ui.wrap, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL)
        nlp.bottomMargin = ui.u(10)
        box.addView(name, nlp)
        val ring = View(ctx)
        ring.background = ui.round(Color.TRANSPARENT, D.CARD, 4, Color.WHITE)
        ring.alpha = 0f
        box.addView(ring, ui.fl(ui.match, ui.match))
        HomeLook.glow(box, k)
        box.setOnFocusChangeListener { v, f ->
            ui.lift(v, f, 1.08f, 30)
            ring.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            name.animate().alpha(if (f) 1f else 0f).setDuration(D.FAST).start()
            light.animate().alpha(if (f) 1f else 0.7f).setDuration(D.FAST).start()
            if (f) onFocus()
        }
        light.alpha = 0.7f
        box.setOnClickListener { onClick() }
        box.isLongClickable = true
        box.setOnLongClickListener { onLong(box); true }
        box.layoutParams = ui.ll(ui.u(330), ui.u(186), right = 24)
        return box
    }
}
