package tv.lexia.launcher

import android.app.Activity
import android.graphics.Bitmap
import android.graphics.Color
import android.view.View
import android.widget.ImageView
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.max

/**
 * The platforms' real logos for LeXia's dark cards (31 Aralık, kullanıcı: "platformların gerçek resmini koy"), in their
 * own colours. The parts drawn black for a white page ("tv+", "tabii", "Disney+") turn white; the coloured ones stay.
 */
internal object PlatformMark {
    private const val WIDE = 300
    private val made = ConcurrentHashMap<String, Bitmap>()
    private val worker = Workers.single()

    /** [name]'s logo into [view]; [came] once it is there. Nothing for a platform without one: its name stays written. */
    fun into(a: Activity, name: String, view: ImageView, came: () -> Unit) {
        val path = HomeLook.platformLogo(name)?.first ?: return
        fun put(b: Bitmap) {
            view.setImageBitmap(b)
            view.visibility = View.VISIBLE
            came()
        }
        made[path]?.let { return put(it) }
        val own = keepsAll(name)
        worker.execute {
            val b = made[path] ?: try {
                Net.bitmap("https://image.tmdb.org/t/p/w300$path", WIDE, false) { !a.isDestroyed }?.let { if (own) it else light(it) }
            } catch (_: Exception) { null } ?: return@execute
            made[path] = b
            a.runOnUiThread { if (!a.isFinishing && !a.isDestroyed) put(b) }
        }
    }

    /** These are light already; TOD's dark fold belongs to it. */
    private fun keepsAll(name: String) = name.lowercase(java.util.Locale.ROOT).let { "netflix" in it || "exxen" in it || it == "tod" }

    /** [b] with what is nearly black in it white. */
    internal fun light(b: Bitmap): Bitmap {
        val w = b.width
        val px = IntArray(w * b.height)
        b.getPixels(px, 0, w, 0, 0, w, b.height)
        for (i in px.indices) {
            val c = px[i]
            if (Color.alpha(c) == 0) continue
            val most = max(Color.red(c), max(Color.green(c), Color.blue(c)))
            // Black to dark grey: all white; up to a real colour: a little less with each step.
            val t = ((DARK + SOFT - most).toFloat() / SOFT).coerceIn(0f, 1f)
            if (t > 0f) px[i] = Fx.blend(c or (0xFF shl 24), Color.WHITE, t) and 0xFFFFFF or (Color.alpha(c) shl 24)
        }
        return Bitmap.createBitmap(px, w, b.height, Bitmap.Config.ARGB_8888)
    }

    private const val DARK = 70
    private const val SOFT = 40
}
