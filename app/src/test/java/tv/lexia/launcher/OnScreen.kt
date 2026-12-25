package tv.lexia.launcher

import android.graphics.Bitmap
import android.view.View

/**
 * [root], a shown window's decor view, as the TV's graphics chip draws it: layers, outlines and clips as there. `draw` on a
 * bitmap's canvas knows none of them.
 */
internal fun onScreen(root: View): Bitmap = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also {
    check(root.isHardwareAccelerated)
    draws.invoke(null, root, it)
}

private val draws = Class.forName("org.robolectric.shadows.HardwareRenderingScreenshot")
    .getDeclaredMethod("takeScreenshot", View::class.java, Bitmap::class.java).apply { isAccessible = true }
