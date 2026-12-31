package tv.lexia.launcher

import android.animation.ValueAnimator
import android.app.Activity
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.RectF
import android.graphics.drawable.Drawable
import android.media.AudioAttributes
import android.media.SoundPool
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.ViewConfiguration
import android.view.ViewTreeObserver
import android.view.Window
import android.view.animation.LinearInterpolator

/**
 * The sounds of LeXia, like on Apple TV: a soft tick when focus moves, a whoosh when a film page
 * opens, a lower tone going back and a small "ding" when something goes into Listem.
 * Ayarlar › Görünüm › Gezinme sesi: Sinema / Yumuşak / Klasik / Kapalı.
 */
object Sound {
    const val OPEN = 1
    const val BACK = 2
    const val ADD = 3

    private var pool: SoundPool? = null
    private var tick = 0
    private var soft = 0
    private var whoosh = 0
    private var back = 0
    private var ding = 0
    /** "Sinema": its own tick, open, back and add. */
    private var deep = 0
    private var deepOpen = 0
    private var deepBack = 0
    private var deepAdd = 0
    private val loaded = HashSet<Int>()
    private var last = 0L
    private var app: Context? = null
    /** The TV's sound system takes its time over every tick (12 ms measured): the step of the remote does not wait for it (31 Aralık). */
    private val player = java.util.concurrent.Executors.newSingleThreadExecutor(Perf.quietThreads("sound", android.os.Process.THREAD_PRIORITY_DEFAULT))

    private fun load(a: Activity) {
        if (pool != null) return
        app = a.applicationContext
        val p = SoundPool.Builder()
            // The hall after a "Sinema" tick rings on under the next ones: cut off, it clicked.
            .setMaxStreams(6)
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build()
            )
            .build()
        p.setOnLoadCompleteListener { _, id, status -> if (status == 0) loaded.add(id) }
        val c = a.applicationContext
        tick = p.load(c, R.raw.tick, 1)
        soft = p.load(c, R.raw.tick_soft, 1)
        whoosh = p.load(c, R.raw.whoosh, 1)
        back = p.load(c, R.raw.back, 1)
        ding = p.load(c, R.raw.ding, 1)
        deep = p.load(c, R.raw.cinema_tick, 1)
        deepOpen = p.load(c, R.raw.cinema_open, 1)
        deepBack = p.load(c, R.raw.cinema_back, 1)
        deepAdd = p.load(c, R.raw.cinema_add, 1)
        pool = p
    }

    /** Ticks on every focus move inside [a] while the setting is on; OK presses get a small push. */
    fun attach(a: Activity) {
        // The remote's rules (OK push, ◀ ▶ held in a row) even when the click sound cannot load.
        Press.attach(a)
        try {
            load(a)
        } catch (e: Exception) {
            return
        }
        val prefs = Prefs(a)
        a.window.decorView.viewTreeObserver.addOnGlobalFocusChangeListener(
            ViewTreeObserver.OnGlobalFocusChangeListener { old, new ->
                if (old != null && new != null && prefs.navSound) play()
            }
        )
    }

    private fun on(): Boolean {
        val c = app ?: return false
        return Prefs(c).navSound && !Remote.isOff("sound")
    }

    fun play() {
        val p = pool ?: return
        if (!on()) return
        // Holding a direction key repeats fast; keep it from turning into a buzz.
        val now = SystemClock.uptimeMillis()
        if (now - last < 45) return
        last = now
        val (id, vol) = when (Prefs(app!!).soundTone) {
            "classic" -> tick to 0.35f
            "soft" -> soft to 0.45f
            else -> deep to 0.14f
        }
        if (id in loaded) player.execute { p.play(id, vol, vol, 1, 0, 1f) }
    }

    /** One of [OPEN], [BACK], [ADD]. */
    fun event(kind: Int) {
        val p = pool ?: return
        if (!on()) return
        val own = Prefs(app!!).soundTone.let { it != "classic" && it != "soft" }
        val (id, vol) = if (own) when (kind) {
            OPEN -> deepOpen to 0.2f
            BACK -> deepBack to 0.18f
            else -> deepAdd to 0.22f
        } else when (kind) {
            OPEN -> whoosh to 0.32f
            BACK -> back to 0.3f
            else -> ding to 0.35f
        }
        if (id in loaded) player.execute { p.play(id, vol, vol, 2, 0, 1f) }
    }
}

/**
 * The feel of pressing: OK pushes the focused card or button in for a moment, and holding OK on
 * something with a menu fills a small ring until the menu opens.
 */
object Press {
    private val handler = Handler(Looper.getMainLooper())
    private var ring: RingDrawable? = null
    private var ringOn: View? = null
    private var ringAnim: ValueAnimator? = null
    private var pending: Runnable? = null

    fun attach(a: Activity) {
        val orig = a.window.callback ?: return
        if (orig is Wrap) return
        a.window.callback = Wrap(a, orig)
    }

    private class Wrap(val a: Activity, val orig: Window.Callback) : Window.Callback by orig {
        override fun dispatchKeyEvent(event: KeyEvent): Boolean {
            Glass.key(a, event)
            TvSilence.key(event)
            Unplugged.key(event)
            key(a, event)
            if (heldOutOfRow(a, event)) return true
            if (paced(event)) return true
            // The page first: ◀ ▶ past a row's end may have a meaning there (the next film, the apps at the side).
            return orig.dispatchKeyEvent(event) || atRowsEnd(a, event)
        }
    }

    private var lastStep = 0L

    /**
     * A direction key held: one step every [stepMs] at most, so the cards glide at an even speed
     * instead of piling up faster than the TV draws them (the remote repeats about 20 times a
     * second; each step scrolls a row and asks for pictures). A single press is never held back.
     */
    private fun paced(e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return false
        when (e.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {}
            else -> return false
        }
        val now = android.os.SystemClock.uptimeMillis()
        if (e.repeatCount == 0) {
            lastStep = now
            return false
        }
        if (now - lastStep < stepMs()) return true
        lastStep = now
        return false
    }

    private fun stepMs(): Long = if (Fx.lite || Perf.tight) 110L else 80L

    /**
     * ◀ ▶ held down runs along a row and stops at its end; it no longer jumps to the row below or
     * above (TV, 29 Kasım: holding right flew from Keşfet's tabs down into the rows).
     */
    fun heldOutOfRow(a: Activity, e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN || e.repeatCount == 0) return false
        val dir = sideways(e) ?: return false
        return leaves(a.currentFocus ?: return false, dir)
    }

    /**
     * A single press at a row's end stays there too, once the page had no use for it (25 Aralık: ▶ on the last app came
     * out among the films of the row below). From what stands in no row, as in a menu beside the page, it goes across.
     */
    fun atRowsEnd(a: Activity, e: KeyEvent): Boolean {
        if (e.action != KeyEvent.ACTION_DOWN) return false
        val dir = sideways(e) ?: return false
        return endsRow(a.currentFocus ?: a.window.decorView.findFocus() ?: return false, dir)
    }

    private fun sideways(e: KeyEvent): Int? = when (e.keyCode) {
        KeyEvent.KEYCODE_DPAD_LEFT -> View.FOCUS_LEFT
        KeyEvent.KEYCODE_DPAD_RIGHT -> View.FOCUS_RIGHT
        else -> null
    }

    /** [v] is the last of its row that way, and what the key would find is in another. */
    fun endsRow(v: View, dir: Int): Boolean {
        val row = rowOf(v) ?: return false
        if (!leaves(v, dir)) return false
        val next = try { v.focusSearch(dir) } catch (_: Exception) { null } ?: return false
        return generateSequence(next.parent) { it.parent }.none { it === row }
    }

    /** The row [v] is one of several in. */
    private fun rowOf(v: View): ViewGroup? {
        var x = v
        while (true) {
            val p = x.parent as? ViewGroup ?: return null
            // (A row of one card is a row too.)
            if (p is android.widget.HorizontalScrollView) return p
            if (p is android.widget.LinearLayout && p.orientation == android.widget.LinearLayout.HORIZONTAL &&
                (0 until p.childCount).any { i -> p.getChildAt(i).let { it !== x && it.visibility == View.VISIBLE && it.hasFocusable() } }) return p
            x = p
        }
    }

    /** What is next to [v] that way (or nothing) is not in its row. */
    private fun leaves(v: View, dir: Int): Boolean {
        // Text fields and seek bars use ◀ ▶ themselves.
        if (v is android.widget.EditText || v is android.widget.SeekBar) return false
        // A wide row (a setting whose value ◀ ▶ changes) is not in a row of cards: held, it keeps
        // changing its value.
        if (v.width > v.rootView.width * 0.45f) return false
        // Through the parents, so a list that scrolls in its next item (RecyclerView) still does.
        val next = try {
            v.focusSearch(dir)
        } catch (_: Exception) {
            return false
        } ?: return true
        val at = IntArray(2)
        v.getLocationInWindow(at)
        val top = at[1]
        val bottom = top + v.height
        next.getLocationInWindow(at)
        val mid = at[1] + next.height / 2
        val nextTop = at[1]
        val nextBottom = nextTop + next.height
        val curMid = (top + bottom) / 2
        val sameRow = mid in top..bottom || curMid in nextTop..nextBottom
        return !sameRow
    }

    private fun isOk(code: Int) = code == KeyEvent.KEYCODE_DPAD_CENTER || code == KeyEvent.KEYCODE_ENTER ||
        code == KeyEvent.KEYCODE_NUMPAD_ENTER || code == KeyEvent.KEYCODE_BUTTON_A

    private fun key(a: Activity, e: KeyEvent) {
        held(a, e)
        if (!isOk(e.keyCode)) return
        val v = a.currentFocus
        if (e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0) {
            if (v == null || !(v.isClickable || v.isLongClickable)) return
            push(v)
            if (v.isLongClickable) {
                val r = Runnable { startRing(a, v) }
                pending = r
                handler.postDelayed(r, 170)
            }
        } else if (e.action == KeyEvent.ACTION_UP) {
            stopRing()
        }
    }

    /**
     * Basılı tutunca hızlı kaydırma: while a direction key is held (repeating), cards pass without
     * growing ([Fx.held]); on letting go, the card the remote stopped on comes forward as usual.
     */
    private fun held(a: Activity, e: KeyEvent) {
        val dir = e.keyCode == KeyEvent.KEYCODE_DPAD_LEFT || e.keyCode == KeyEvent.KEYCODE_DPAD_RIGHT ||
            e.keyCode == KeyEvent.KEYCODE_DPAD_UP || e.keyCode == KeyEvent.KEYCODE_DPAD_DOWN
        if (!dir) return
        if (e.action == KeyEvent.ACTION_DOWN) {
            // Which way the cards lean and the light goes, on every page (only two of them told it, 25 Aralık).
            Fx.lastDir = when (e.keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                KeyEvent.KEYCODE_DPAD_UP -> -2
                else -> 2
            }
            Motion.key()
            // A fresh press always starts normal (a lost key-up never leaves the cards flat).
            if (e.repeatCount == 0) Fx.held = false
            if (e.repeatCount >= 2) Fx.held = true
        } else if (e.action == KeyEvent.ACTION_UP && Fx.held) {
            Fx.held = false
            a.currentFocus?.let { v -> v.post { if (v.isFocused) v.onFocusChangeListener?.onFocusChange(v, true) } }
        }
    }

    /** In by 5% and back, from whatever size the focus gave it. */
    private fun push(v: View) {
        // Pressed while still growing: back to the size the focus is taking (Ui.lift), so the card
        // does not stay small; a view lift does not grow keeps the size it has.
        val s = (v.getTag(R.id.lexia_lift_scale) as? Float) ?: v.scaleX
        Motion.to(v, Motion.GROW, s, push = -Motion.PRESS.push(s * 0.05f), pull = Motion.PRESS)
    }

    private fun startRing(a: Activity, v: View) {
        pending = null
        if (!v.isAttachedToWindow || !v.isFocused) return
        stopRing()
        val root = a.window.decorView
        val at = IntArray(2)
        v.getLocationInWindow(at)
        val w = v.width * v.scaleX
        val h = v.height * v.scaleY
        // The place in the window already has the card's lift in it.
        val cx = at[0] + w / 2f
        val cy = at[1] + h / 2f
        val size = (minOf(w, h) * 0.42f).coerceIn(60f, 150f)
        val d = RingDrawable(size / 14f)
        d.setBounds((cx - size / 2).toInt(), (cy - size / 2).toInt(), (cx + size / 2).toInt(), (cy + size / 2).toInt())
        root.overlay.add(d)
        ring = d
        ringOn = root
        val anim = ValueAnimator.ofFloat(0f, 1f)
        anim.duration = (ViewConfiguration.getLongPressTimeout() - 170L).coerceAtLeast(200L)
        anim.interpolator = LinearInterpolator()
        anim.addUpdateListener { d.sweep = it.animatedValue as Float; d.invalidateSelf() }
        anim.start()
        ringAnim = anim
        // The menu opens at the end; the ring goes away a moment later in any case.
        handler.postDelayed({ stopRing() }, anim.duration + 160)
    }

    private fun stopRing() {
        pending?.let { handler.removeCallbacks(it) }
        pending = null
        ringAnim?.cancel()
        ringAnim = null
        val d = ring ?: return
        ringOn?.overlay?.remove(d)
        ring = null
        ringOn = null
    }

    private class RingDrawable(val stroke: Float) : Drawable() {
        var sweep = 0f
        private val back = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.argb(150, 0, 0, 0) }
        private val track = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = Color.argb(70, 255, 255, 255)
        }
        private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.STROKE; strokeWidth = stroke; color = Color.WHITE; strokeCap = Paint.Cap.ROUND
        }
        private val r = RectF()

        override fun draw(canvas: Canvas) {
            val b = bounds
            canvas.drawCircle(b.exactCenterX(), b.exactCenterY(), b.width() / 2f, back)
            val inset = stroke * 1.6f
            r.set(b.left + inset, b.top + inset, b.right - inset, b.bottom - inset)
            canvas.drawOval(r, track)
            canvas.drawArc(r, -90f, 360f * sweep, false, fill)
        }

        override fun setAlpha(alpha: Int) {}
        override fun setColorFilter(colorFilter: ColorFilter?) {}
        @Deprecated("Deprecated in Java")
        override fun getOpacity() = PixelFormat.TRANSLUCENT
    }
}
