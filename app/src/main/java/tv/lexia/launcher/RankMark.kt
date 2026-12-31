package tv.lexia.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.RectF
import android.graphics.Shader
import android.view.View

/**
 * A film's place in a "çok izlenen" row (31 Aralık; plain figures looked too simple to the owner): a large figure of
 * polished metal that stands half on the poster's lower corner and half under it, cut out of the poster by a rim of the
 * page's own ground. The first three are in LeXia's lime, the others in silver. Made once for each figure and kept: on
 * the TV it is one small picture.
 */
internal class RankMark(ctx: Context, private val ui: Ui, n: Int) : View(ctx) {
    private val pic = made(ui, n)
    private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
    /** How wide the figure itself is: the film's name begins after it. */
    private val wide = pic.width - 2 * room(ui)

    init { setTag(R.id.lexia_mark, "rank") }

    override fun onMeasure(w: Int, h: Int) = setMeasuredDimension(wide, ui.u(FOOT))

    /** Its foot is [FOOT] under the poster; the rest of it stands up over the poster, past this view's own edge. */
    override fun onDraw(canvas: Canvas) = canvas.drawBitmap(pic, -room(ui).toFloat(), (height - pic.height + room(ui)).toFloat(), paint)

    companion object {
        /** Under the poster's edge (design units); the name's two lines are as high. */
        const val FOOT = 58
        /** How far it reaches over the poster's foot from the left: what stands there begins after it. */
        fun over(n: Int) = if (n <= 0) 0 else if (n < 10) 98 else 168
        private const val SIZE = 158f
        private const val RIM = 14f
        private val LIME = intArrayOf(Color.parseColor("#F4FFC9"), Color.parseColor("#D2FC58"), Color.parseColor("#9CCB2B"), Color.parseColor("#CDF556"), Color.parseColor("#6F9A17"))
        private val SILVER = intArrayOf(Color.parseColor("#FFFFFF"), Color.parseColor("#E4E8EF"), Color.parseColor("#A3ABB9"), Color.parseColor("#DFE4EC"), Color.parseColor("#737B89"))
        /** Where the light falls on it: a bright head, a soft shadow at its waist, light again, a dark foot. */
        private val FALL = floatArrayOf(0f, 0.3f, 0.56f, 0.64f, 1f)

        private val kept = HashMap<String, Bitmap>()

        /** Around the figure, for its rim and its shadow. */
        private fun room(ui: Ui) = ui.u(26)

        private fun made(ui: Ui, n: Int): Bitmap = kept.getOrPut("$n@${ui.u(1000)}") { draw(ui, n) }

        private fun draw(ui: Ui, n: Int): Bitmap {
            val text = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                typeface = ui.text("", 20, C.TEXT, 800).typeface
                textSize = ui.uf(SIZE)
                letterSpacing = -0.09f
                fontFeatureSettings = "lnum"
            }
            val path = Path()
            text.getTextPath("$n", 0, "$n".length, 0f, 0f, path)
            // The letter's own parts lie over each other: made one, else their seams show in the edge.
            path.op(Path(), Path.Op.UNION)
            val box = RectF()
            path.computeBounds(box, true)
            val room = room(ui).toFloat()
            path.offset(room - box.left, room - box.top)
            box.offsetTo(room, room)
            val b = Bitmap.createBitmap(Math.ceil((box.width() + 2 * room).toDouble()).toInt(), Math.ceil((box.height() + 2 * room).toDouble()).toInt(), Bitmap.Config.ARGB_8888)
            val c = Canvas(b)
            // Cut out of the poster: the page's ground around it, with a soft shadow into the picture.
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeJoin = Paint.Join.ROUND
                strokeWidth = ui.uf(RIM)
                color = C.BG
                setShadowLayer(ui.uf(14), 0f, 0f, Color.argb(190, 0, 0, 0))
            })
            // The metal.
            c.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = LinearGradient(0f, box.top, box.width() * 0.22f, box.bottom, if (n <= 3) LIME else SILVER, FALL, Shader.TileMode.CLAMP)
            })
            // Its edge catches the light from above and loses it below; only inside the figure.
            val edge = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ARGB_8888)
            Canvas(edge).apply {
                drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                    style = Paint.Style.STROKE
                    strokeWidth = ui.uf(5)
                    shader = LinearGradient(0f, box.top, 0f, box.bottom,
                        intArrayOf(Color.WHITE, Color.argb(150, 255, 255, 255), Color.argb(30, 255, 255, 255), Color.argb(110, 0, 0, 0)),
                        floatArrayOf(0f, 0.35f, 0.6f, 1f), Shader.TileMode.CLAMP)
                })
                // (A whole picture as the mask: a path would leave what is outside it as it was.)
                val mask = Bitmap.createBitmap(b.width, b.height, Bitmap.Config.ALPHA_8)
                Canvas(mask).drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG))
                drawBitmap(mask, 0f, 0f, Paint().apply { xfermode = PorterDuffXfermode(PorterDuff.Mode.DST_IN) })
                mask.recycle()
            }
            c.drawBitmap(edge, 0f, 0f, null)
            edge.recycle()
            return b
        }
    }
}
