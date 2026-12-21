package tv.lexia.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.os.SystemClock
import android.view.View
import kotlin.math.sin
import kotlin.random.Random

/**
 * "Filmin havası": over the film page's opening picture, once and briefly, the air of its genre: fog
 * along the ground (korku), star dust (bilim kurgu), embers (savaş), soft light rings (romantik).
 * The picture itself is not touched. A handful of small ready-made pictures only slide (nothing is
 * worked out per pixel); they are drawn on a background thread before the first frame, and let go
 * when it ends. It counts its own late frames: a TV it is heavy on loses only this, not the page's looks.
 */
class FilmMood(ctx: Context) : View(ctx) {
    enum class Kind { FOG, STARS, EMBERS, LIGHTS }

    private class P(val x: Float, val y: Float, val z: Float, val f: Float, val art: Int)

    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    private val at = RectF()
    private var kind = Kind.FOG
    private var art: List<Bitmap> = emptyList()
    private var parts: List<P> = emptyList()

    private var asked = false
    private var startedAt = 0L
    /** When the fade out began, in ms after the start; 0 while it goes on. */
    private var leaveAt = 0L
    private var leaveMs = FADE_MS
    private var lastAt = 0L
    private var frames = 0
    private var late = 0

    val running: Boolean get() = startedAt > 0L

    init {
        visibility = GONE
        isFocusable = false
    }

    override fun hasOverlappingRendering() = false

    /** Readies the pictures off the main thread, then plays once; [still] is asked again just before. */
    fun play(k: Kind, still: () -> Boolean) {
        if (asked || heavyUntil > SystemClock.elapsedRealtime()) return
        asked = true
        Thread({
            Perf.belowScreen()
            val made = try { draw(k) } catch (_: Throwable) { emptyList() }
            val dots = seed(k, made.size)
            post {
                if (made.isEmpty() || !asked || !isAttachedToWindow || !still()) return@post
                kind = k
                art = made
                parts = dots
                frames = 0
                late = 0
                lastAt = 0L
                leaveAt = 0L
                leaveMs = FADE_MS
                startedAt = SystemClock.uptimeMillis()
                visibility = VISIBLE
                invalidate()
            }
        }, "lexia-mood").apply { isDaemon = true }.start()
    }

    /** Gives way (the trailer came, the page goes down): fades out quickly; [now]: at once. */
    fun leave(now: Boolean = false) {
        asked = false
        if (!running) return
        if (now) end()
        else if (leaveAt == 0L) {
            // From the strength it has now, not from full.
            leaveMs = 450L
            leaveAt = SystemClock.uptimeMillis() - startedAt
        }
    }

    private fun end() {
        startedAt = 0L
        visibility = GONE
        // Not recycled: a frame still on its way may hold them.
        art = emptyList()
        parts = emptyList()
    }

    override fun onDetachedFromWindow() {
        asked = false
        end()
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        if (startedAt == 0L || width == 0 || art.isEmpty()) return
        val now = SystemClock.uptimeMillis()
        val ms = now - startedAt
        if (lastAt > 0L && ms > 300) {
            frames++
            if (now - lastAt > 50) late++
            if (leaveAt == 0L && heavy(frames, late)) {
                heavyUntil = SystemClock.elapsedRealtime() + REST_MS
                leave()
            }
        }
        lastAt = now
        if (leaveAt == 0L && ms >= RUN_MS) leaveAt = ms
        val a = strength(ms, leaveAt, leaveMs)
        if (leaveAt > 0L && ms >= leaveAt + leaveMs) {
            // Not inside the drawing pass.
            post { end() }
            return
        }
        val s = width / W
        canvas.save()
        canvas.scale(s, s)
        val h = height / s
        val t = ms / 1000f
        when (kind) {
            Kind.FOG -> fog(canvas, t, a, h)
            Kind.STARS -> for (p in parts) {
                val r = 9f + 17f * p.z
                sprite(canvas, p, wrap(p.x + 15f * p.z * t, W, r), wrap(p.y - 9f * p.z * t, h, r), r,
                    a * (0.4f + 0.5f * (0.5f + 0.5f * sin(t * 1.1f + p.f))))
            }
            Kind.EMBERS -> for (p in parts) {
                val r = 7f + 13f * p.z
                val y = wrap(p.y - 72f * p.z * t, h, r)
                // They cool as they rise.
                val glow = (y / 420f).coerceIn(0f, 1f) * (0.7f + 0.3f * sin(t * 7f + p.f * 3f))
                sprite(canvas, p, wrap(p.x + 26f * p.z * t + 34f * sin(t * 1.3f + p.f), W, r + 34f), y, r, a * glow)
            }
            Kind.LIGHTS -> for (p in parts) {
                val r = 22f + 62f * p.z
                sprite(canvas, p, p.x + 46f * sin(t * 0.22f + p.f), p.y + 34f * sin(t * 0.17f + p.f * 2f), r,
                    a * (0.1f + 0.22f * (0.5f + 0.5f * sin(t * 0.7f + p.f))))
            }
        }
        canvas.restore()
        postInvalidateOnAnimation()
    }

    private fun sprite(c: Canvas, p: P, x: Float, y: Float, r: Float, a: Float) {
        val v = (a * 255).toInt().coerceIn(0, 255)
        if (v == 0) return
        paint.alpha = v
        at.set(x - r, y - r, x + r, y + r)
        c.drawBitmap(art[p.art], null, at, paint)
    }

    private fun fog(c: Canvas, t: Float, a: Float, h: Float) {
        for (l in FOG) {
            val w = 800f * l[0]
            var x = ((t * l[2]) % w + w) % w - w
            val y = l[1] - 60f + sin(t * 0.35f + l[0]) * 14f + (h - 900f)
            paint.alpha = (a * l[3] * 255).toInt().coerceIn(0, 255)
            while (x < W) {
                at.set(x, y, x + w, y + 170f * l[0])
                c.drawBitmap(art[0], null, at, paint)
                x += w
            }
        }
    }

    companion object {
        /** Everything is placed on a 1600-wide picture and scaled to the screen. */
        private const val W = 1600f
        internal const val FADE_MS = 1_500L
        internal const val RUN_MS = 12_000L
        /** After it proved heavy: not again for this long (measured anew after that). */
        private const val REST_MS = 3L * 24 * 60 * 60 * 1000
        /** Main thread only; for the whole app. */
        private var heavyUntil = 0L

        /** Layers of fog: scale, height, pixels a second, strength. */
        private val FOG = arrayOf(
            floatArrayOf(2.2f, 520f, 26f, 0.55f), floatArrayOf(2.9f, 590f, -17f, 0.5f), floatArrayOf(3.4f, 640f, 38f, 0.45f)
        )

        /** The air of a film: its first genre that has one; none for the others. */
        fun of(genres: List<String>): Kind? = genres.firstNotNullOfOrNull {
            when (it) {
                "Korku" -> Kind.FOG
                "Bilim-Kurgu" -> Kind.STARS
                "Savaş" -> Kind.EMBERS
                "Romantik" -> Kind.LIGHTS
                else -> null
            }
        }

        /** How strong it is [ms] after the start; [leaveAt] > 0: fading out since then over [leaveMs]. */
        internal fun strength(ms: Long, leaveAt: Long, leaveMs: Long): Float {
            fun up(t: Long) = (t / FADE_MS.toFloat()).coerceIn(0f, 1f)
            if (leaveAt <= 0L) return up(ms)
            return up(leaveAt) * (1f - (ms - leaveAt) / leaveMs.toFloat()).coerceIn(0f, 1f)
        }

        /** More than one frame in eight late, once there are enough to tell. */
        internal fun heavy(frames: Int, late: Int): Boolean = frames >= 40 && late * 8 > frames

        /** [v] kept on a picture [size] long, leaving and coming back [edge] outside it. */
        internal fun wrap(v: Float, size: Float, edge: Float): Float {
            val span = size + 2 * edge
            return ((v + edge) % span + span) % span - edge
        }

        private fun seed(k: Kind, arts: Int): List<P> {
            if (k == Kind.FOG || arts == 0) return emptyList()
            val n = when (k) { Kind.STARS -> 24; Kind.EMBERS -> 25; else -> 20 }
            val r = Random(System.nanoTime())
            return List(n) { i ->
                val z = when (k) {
                    Kind.STARS -> 0.4f + 1.3f * r.nextFloat()
                    Kind.EMBERS -> 0.4f + r.nextFloat()
                    else -> r.nextFloat()
                }
                P(r.nextFloat() * W, r.nextFloat() * 900f, z, r.nextFloat() * 6.28f, i % arts)
            }
        }

        private fun draw(k: Kind): List<Bitmap> = when (k) {
            Kind.FOG -> listOf(fogArt())
            Kind.STARS -> listOf(dot(intArrayOf(Color.WHITE, Color.argb(200, 0xDC, 0xEB, 0xFF), Color.argb(50, 0x9C, 0xC4, 0xFF), Color.argb(0, 0x9C, 0xC4, 0xFF)), floatArrayOf(0f, 0.12f, 0.4f, 1f)))
            Kind.EMBERS -> listOf(dot(intArrayOf(Color.rgb(0xFF, 0xF3, 0xC4), Color.argb(230, 0xFF, 0xB0, 0x4A), Color.argb(80, 0xFF, 0x6A, 0x1A), Color.argb(0, 0xFF, 0x6A, 0x1A)), floatArrayOf(0f, 0.18f, 0.45f, 1f)))
            Kind.LIGHTS -> listOf(Color.rgb(255, 205, 140), Color.rgb(255, 160, 150), Color.rgb(255, 226, 190)).map { c ->
                fun a(v: Int) = Color.argb(v, Color.red(c), Color.green(c), Color.blue(c))
                // A lens ring: flat inside, a little brighter at the rim, soft outside.
                dot(intArrayOf(a(150), a(165), a(255), a(0)), floatArrayOf(0f, 0.7f, 0.9f, 1f), 128)
            }
        }

        private fun dot(colors: IntArray, stops: FloatArray, size: Int = 64): Bitmap {
            val b = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
            val r = size / 2f
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            p.shader = RadialGradient(r, r, r, colors, stops, Shader.TileMode.CLAMP)
            Canvas(b).drawCircle(r, r, r, p)
            return b
        }

        /** Fog that joins itself left to right: 70 soft patches, half size (it is soft anyway). */
        private fun fogArt(): Bitmap {
            val b = Bitmap.createBitmap(400, 110, Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            c.scale(0.5f, 0.5f)
            val r = Random(7)
            val p = Paint(Paint.ANTI_ALIAS_FLAG)
            repeat(70) {
                val x = r.nextFloat() * 800f
                val q = 40f + r.nextFloat() * 65f
                // Whole patches only: one cut at the picture's edge would draw a line.
                val y = (70f + r.nextFloat() * 110f).coerceIn(q, 220f - q)
                val a = ((0.05f + r.nextFloat() * 0.09f) * 255).toInt()
                for (d in floatArrayOf(-800f, 0f, 800f)) {
                    p.shader = RadialGradient(x + d, y, q, Color.argb(a, 205, 222, 226), Color.argb(0, 205, 222, 226), Shader.TileMode.CLAMP)
                    c.drawCircle(x + d, y, q, p)
                }
            }
            return b
        }
    }
}
