// LeXia: not Nuvio code. Makes the player's "Görüntü" fits show on TVs that ignore a scaled video surface.
package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import android.widget.FrameLayout
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Nuvio shows a fit (crop, stretch, zoom…) by scaling the video's frame (View.scaleX/scaleY).
 * Many TVs put the film on their own video layer, which follows the frame's size but not its
 * scale: the fit is ticked and the picture stays as it was. Here the same fit is given to the
 * picture (the video surface inside the frame) as its real size instead, and the scale goes back
 * to 1: every TV follows a size. The frame and Nuvio's resize mode are left as Nuvio set them.
 *
 * Nuvio's code is unchanged: the fit it applied is read from the player view's tag
 * ([R.id.player_view_aspect_mode_tag]) and its own [resolveAspectScale] gives the size.
 */
object LeXiaPictureFit {

    fun attach(activity: Activity) {
        val root = activity.window.decorView
        val fixer = Fixer()
        val listener = ViewTreeObserver.OnPreDrawListener {
            runCatching { fixer.check(root) }
            true
        }
        root.viewTreeObserver.addOnPreDrawListener(listener)
    }

    private class Fixer {
        private var player = WeakReference<PlayerView>(null)
        private var lastSearch = 0L
        /** What the frame was last given: mode, sizes. Nothing changes while it stays the same. */
        private var applied = ""
        private var resized: WeakReference<View>? = null

        fun check(root: View) {
            val view = player.get()?.takeIf { it.isAttachedToWindow } ?: run {
                val now = SystemClock.uptimeMillis()
                if (now - lastSearch < 500) return
                lastSearch = now
                (find(root) ?: return).also { player = WeakReference(it); applied = ""; resized = null }
            }
            val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
            val surface = findSurface(frame) ?: return
            val mode = view.getTag(R.id.player_view_aspect_mode_tag) as? AspectMode ?: return
            val w = frame.width
            val h = frame.height
            if (w <= 0 || h <= 0) return
            val key = "$mode|$w|$h|${view.width}x${view.height}|${frame.scaleX}|${frame.scaleY}"
            if (key == applied) return

            val video = readExoVideoAspectRatio(view)
            if (mode == AspectMode.ORIGINAL || video == null || video <= 0f || view.width <= 0 || view.height <= 0) {
                // Nuvio's own fit: the picture fills its frame again.
                resized?.get()?.takeIf { it === surface }?.let { setSize(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
                resized = null
                applied = key
                return
            }

            // Nuvio's scale for this fit, from the frame (the film fitted in the player) …
            val scale = resolveAspectScale(mode, view.width.toFloat() / view.height, video)
            val sx = frame.scaleX.takeIf { abs(it - 1f) > 0.001f } ?: scale.scaleX
            val sy = frame.scaleY.takeIf { abs(it - 1f) > 0.001f } ?: scale.scaleY
            // … given to the picture as its size instead, centred on the frame and cut at the screen.
            listOf(frame, surface).forEach {
                it.scaleX = 1f; it.scaleY = 1f
                it.translationX = 0f; it.translationY = 0f
            }
            frame.clipChildren = false
            frame.clipToPadding = false
            view.clipChildren = true
            setSize(surface, (w * sx).roundToInt().coerceAtLeast(1), (h * sy).roundToInt().coerceAtLeast(1))
            resized = WeakReference(surface)
            applied = "$mode|$w|$h|${view.width}x${view.height}|1.0|1.0"
        }

        private fun setSize(surface: View, width: Int, height: Int) {
            val lp = surface.layoutParams as? FrameLayout.LayoutParams ?: FrameLayout.LayoutParams(width, height)
            if (lp.width == width && lp.height == height && lp.gravity == Gravity.CENTER && surface.layoutParams === lp) return
            lp.width = width
            lp.height = height
            lp.gravity = Gravity.CENTER
            surface.layoutParams = lp
        }

        private fun find(view: View): PlayerView? {
            if (view is PlayerView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
            }
            return null
        }

        private fun findSurface(view: View): View? {
            if (view is android.view.SurfaceView || view is android.view.TextureView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findSurface(view.getChildAt(i))?.let { return it }
            }
            return null
        }
    }
}
