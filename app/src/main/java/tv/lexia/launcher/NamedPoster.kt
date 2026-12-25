package tv.lexia.launcher

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint

/**
 * A poster for a film that has none (25 Aralık: an empty grey card stood in the row): its own scene, darker below, with
 * its name in the cinema letter; without a scene the name alone on a soft dark light. One small picture, made once off
 * the main thread; nothing more to draw than for any other poster.
 */
internal object NamedPoster {
    /** [width] wide and a poster's height. [scene]: the film's own picture, when there is one. */
    fun make(name: String, scene: Bitmap?, width: Int, font: Typeface): Bitmap {
        val w = width.coerceIn(120, 342)
        val h = w * 3 / 2
        val b = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        val c = Canvas(b)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.DITHER_FLAG)
        if (scene != null) {
            // Its middle, as wide as a poster is.
            val part = minOf(scene.width, scene.height * 2 / 3)
            val left = (scene.width - part) / 2
            c.drawBitmap(scene, Rect(left, 0, left + part, scene.height), Rect(0, 0, w, h), paint)
        }
        paint.shader = if (scene != null) LinearGradient(
            0f, h * 0.2f, 0f, h.toFloat(), intArrayOf(Color.TRANSPARENT, Color.argb(165, 0, 0, 0), Color.argb(225, 0, 0, 0)), floatArrayOf(0f, 0.5f, 1f), Shader.TileMode.CLAMP
        ) else LinearGradient(0f, 0f, 0f, h.toFloat(), Color.rgb(52, 54, 61), Color.rgb(20, 21, 24), Shader.TileMode.CLAMP)
        c.drawRect(0f, 0f, w.toFloat(), h.toFloat(), paint)
        val words = layout(name.trim(), (w * 0.84f).toInt(), w * 0.15f, h * 0.42f, font)
        // The marks (what was watched, "TR Dublaj") lie at a poster's foot: the name ends above them.
        c.translate((w - words.width) / 2f, (if (scene != null) h * 0.82f else h * 0.62f) - words.height * (if (scene != null) 1f else 0.5f))
        words.draw(c)
        return b
    }

    /** [text] as large as [size], or smaller until its longest word stands whole and all of it is no taller than [tall]. */
    private fun layout(text: String, wide: Int, size: Float, tall: Float, font: Typeface): StaticLayout {
        val p = TextPaint(Paint.ANTI_ALIAS_FLAG)
        p.typeface = font
        p.color = Color.rgb(247, 247, 247)
        val words = text.split(Regex("\\s+"))
        var s = size
        while (true) {
            p.textSize = s
            val l = StaticLayout.Builder.obtain(text, 0, text.length, p, wide).setAlignment(Layout.Alignment.ALIGN_CENTER)
                .setLineSpacing(0f, 0.92f).setIncludePad(false).setBreakStrategy(Layout.BREAK_STRATEGY_BALANCED).build()
            if (s <= size * 0.5f || l.height <= tall && words.all { p.measureText(it) <= wide }) return l
            s *= 0.92f
        }
    }
}
