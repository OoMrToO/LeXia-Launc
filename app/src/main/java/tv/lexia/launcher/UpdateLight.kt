package tv.lexia.launcher

import android.graphics.Bitmap
import android.graphics.BlurMaskFilter
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.Typeface
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Makinist ışığı (kullanıcı, 25 Aralık: "daha sinematik bişey lazım bize"): a projector's lens, the shafts of
 * light out of it and the level streak of a cinema lens, for "Güncelleme geldi". They are drawn once, away
 * from the screen, and kept as pictures: on the TV only the pictures move. [k] pixels to a unit of [TALL].
 */
internal class UpdateLight(val k: Float, wide: Float, words: List<Triple<String, Float, Float>>, bold: Typeface?, plain: Typeface?) {
    /** The barrel with its lit glass, [LENS] across. */
    val lens = draw(LENS, LENS) { barrel(it, LENS / 2) }
    /** The glow round it. */
    val bloom = draw(BLOOM, BLOOM) { c ->
        soft(c, BLOOM / 2, BLOOM / 2, BLOOM / 2, Color.rgb(255, 196, 110), 120)
        soft(c, BLOOM / 2, BLOOM / 2, BLOOM * 0.27f, WARM, 130)
    }
    /** The light through the whole glass, from the lens to its far end. */
    val beam = draw(wide, TALL) { shafts(it, wide) }
    val streak = draw(STREAK, 22f, ::level)
    /** The words as they are before the picture is brought into focus: each at its size and baseline. */
    val blurred = draw(wide, TALL) { c ->
        for ((i, w) in words.withIndex()) c.drawText(w.first, TEXT_AT, w.third, paint(Color.rgb(255, 244, 222)).apply {
            typeface = if (i == 0) bold else plain
            textSize = w.second
            maskFilter = BlurMaskFilter(3.4f * k, BlurMaskFilter.Blur.NORMAL)
        })
    }

    private fun draw(w: Float, h: Float, how: (Canvas) -> Unit): Bitmap {
        val b = Bitmap.createBitmap((w * k).toInt().coerceAtLeast(1), (h * k).toInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
        how(Canvas(b).apply { scale(k, k) })
        return b
    }

    private fun soft(c: Canvas, x: Float, y: Float, r: Float, colour: Int, strength: Int) = c.drawCircle(x, y, r, paint().apply {
        shader = RadialGradient(x, y, r, intArrayOf(seen(colour, strength), seen(colour, strength * 2 / 5), seen(colour, strength / 9), seen(colour, 0)),
            floatArrayOf(0f, 0.3f, 0.62f, 1f), Shader.TileMode.CLAMP)
        xfermode = ADD
    })

    private fun barrel(c: Canvas, at: Float) {
        val r = 31f
        c.drawCircle(at, at, r, paint().apply { shader = SweepGradient(at, at, METAL, null) })
        // The grip round the barrel.
        val grip = paint(Color.argb(90, 0, 0, 0)).apply { strokeWidth = 0.9f }
        for (i in 0 until 60) {
            val t = i * PI.toFloat() / 30
            c.drawLine(at + cos(t) * (r - 3.4f), at + sin(t) * (r - 3.4f), at + cos(t) * (r - 0.6f), at + sin(t) * (r - 0.6f), grip)
        }
        c.drawCircle(at, at, r - 4.2f, paint().apply { style = Paint.Style.STROKE; strokeWidth = 1.7f; shader = SweepGradient(at, at, BRASS, null) })
        c.drawCircle(at, at, r - 5.4f, paint().apply {
            shader = RadialGradient(at, at, r - 5.4f, intArrayOf(0xFF050507.toInt(), 0xFF0A0A0D.toInt(), 0xFF2C2D33.toInt()), floatArrayOf(0f, 0.86f, 1f), Shader.TileMode.CLAMP)
        })
        val glass = 21.5f
        c.save()
        c.clipPath(Path().apply { addCircle(at, at, glass, Path.Direction.CW) })
        c.drawCircle(at, at, glass, paint().apply { shader = RadialGradient(at, at, glass, DEEP, floatArrayOf(0f, 0.5f, 0.8f, 1f), Shader.TileMode.CLAMP) })
        // The coating's colours, the lamp behind the glass, and its hot middle.
        soft(c, at - 9, at - 11, 17f, Color.rgb(70, 150, 255), 150)
        soft(c, at + 11, at + 11, 16f, Color.rgb(220, 70, 190), 130)
        soft(c, at + 4, at - 13, 11f, Color.rgb(70, 230, 190), 90)
        soft(c, at, at, 25f, Color.rgb(255, 170, 70), 235)
        soft(c, at, at, 15f, HOT, 255)
        c.drawCircle(at, at, 4.6f, paint(HOT).apply { maskFilter = BlurMaskFilter(2.4f * k, BlurMaskFilter.Blur.NORMAL) })
        val rim = Path().apply {
            addCircle(at, at, glass - 1.5f, Path.Direction.CW)
            op(Path().apply { addCircle(at + 4.5f, at + 6f, glass + 0.5f, Path.Direction.CW) }, Path.Op.DIFFERENCE)
        }
        c.drawPath(rim, paint().apply { shader = LinearGradient(at - 14, at - 18, at + 4, at + 2, Color.argb(190, 214, 232, 255), Color.argb(0, 214, 232, 255), Shader.TileMode.CLAMP) })
        c.restore()
        c.drawOval(RectF(at - 11.5f, at - 14.5f, at - 4.5f, at - 10.5f), paint(Color.argb(205, 255, 255, 255)).apply { maskFilter = BlurMaskFilter(0.9f * k, BlurMaskFilter.Blur.NORMAL) })
        c.drawCircle(at + 9.5f, at + 11.5f, 1.5f, paint(Color.argb(150, 255, 220, 250)))
    }

    private fun shafts(c: Canvas, wide: Float) {
        val m = TALL / 2
        val end = wide + 40
        fun shaft(up: Float, down: Float, strength: Float, blur: Float) {
            val way = Path().apply { moveTo(m + 6, m + up * 7); lineTo(end, m + up * 60); lineTo(end, m + down * 60); lineTo(m + 6, m + down * 7); close() }
            c.drawPath(way, paint().apply {
                shader = LinearGradient(m, 0f, end, 0f, intArrayOf(seen(WARM, (235 * strength).toInt()), seen(WARM, (100 * strength).toInt()), seen(GOLD, (26 * strength).toInt()), seen(GOLD, 0)),
                    floatArrayOf(0f, 0.3f, 0.75f, 1f), Shader.TileMode.CLAMP)
                maskFilter = BlurMaskFilter(blur * k, BlurMaskFilter.Blur.NORMAL)
                xfermode = ADD
            })
        }
        shaft(-1f, 1f, 0.42f, 9f)
        shaft(-0.86f, -0.5f, 0.5f, 3.2f)
        shaft(-0.3f, 0.05f, 0.62f, 3.6f)
        shaft(0.24f, 0.42f, 0.5f, 2.6f)
        shaft(0.62f, 0.92f, 0.44f, 3.4f)
        // The dust in it: the same specks each time.
        val luck = java.util.Random(11)
        for (i in 0..46) {
            val far = luck.nextFloat()
            val x = m + 40 + (end - m - 46) * far
            val y = m + (luck.nextFloat() - 0.5f) * (24 + 60 * far)
            val size = 0.35f + luck.nextFloat() * 0.9f
            c.drawCircle(x, y, size, paint(seen(HOT, (170 * (1.05f - far) * luck.nextFloat()).toInt())))
        }
    }

    private fun level(c: Canvas) {
        val m = 11f
        val from = STREAK * 0.25f
        for ((h, strength, colour) in listOf(Triple(5f, 0.4f, Color.rgb(120, 170, 255)), Triple(1.5f, 1f, Color.rgb(255, 240, 214)))) c.drawOval(RectF(0f, m - h, STREAK, m + h), paint().apply {
            shader = RadialGradient(from + STREAK * 0.09f, m, STREAK * 0.7f, intArrayOf(seen(colour, (230 * strength).toInt()), seen(colour, (70 * strength).toInt()), seen(colour, 0)), floatArrayOf(0f, 0.32f, 1f), Shader.TileMode.CLAMP)
            maskFilter = BlurMaskFilter(h * 0.55f * k, BlurMaskFilter.Blur.NORMAL)
            xfermode = ADD
        })
    }

    companion object {
        /** The glass is this tall; the lens sits in its round end. Everything here is measured in these units. */
        const val TALL = 76f
        const val LENS = 64f
        const val BLOOM = 184f
        /** The streak's length; a quarter of it goes the other way from the lens. */
        const val STREAK = 400f
        /** Where the words begin. */
        const val TEXT_AT = 84f

        val WARM = Color.rgb(255, 226, 172)
        private val HOT = Color.rgb(255, 250, 238)
        private val GOLD = Color.rgb(226, 178, 98)
        private val ADD = PorterDuffXfermode(PorterDuff.Mode.SCREEN)
        private val METAL = intArrayOf(0xFF1B1C20.toInt(), 0xFF6D7078.toInt(), 0xFF24262B.toInt(), 0xFF0F1013.toInt(), 0xFF4B4E55.toInt(), 0xFFA7ABB4.toInt(), 0xFF2A2C31.toInt(), 0xFF111216.toInt(), 0xFF1B1C20.toInt())
        private val BRASS = intArrayOf(0xFFFFE9B8.toInt(), 0xFF9A6A2C.toInt(), 0xFFF3CF8A.toInt(), 0xFF7A5020.toInt(), 0xFFFFE9B8.toInt())
        private val DEEP = intArrayOf(0xFF3A2412.toInt(), 0xFF2A1636.toInt(), 0xFF0D1A3C.toInt(), 0xFF05060C.toInt())

        private fun paint(c: Int = Color.BLACK) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = c }
        private fun seen(c: Int, a: Int) = Color.argb(a.coerceIn(0, 255), Color.red(c), Color.green(c), Color.blue(c))
    }
}
