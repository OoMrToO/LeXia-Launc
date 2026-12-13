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

    /** What the last fit did, for "Teknik bilgi": the fit, the picture's size, cut or not. */
    @Volatile
    var status: String = ""
        private set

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
            mpvCheck(root)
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
            if (w <= 0 || h <= 0 || view.width <= 0 || view.height <= 0) return
            val video = readExoVideoAspectRatio(view)
            val exo = view.player as? androidx.media3.exoplayer.ExoPlayer
            // The surface itself is in the key: a new one (another source) starts full again, and the
            // film's shape too (a zoom asked before the film's size was known was never given).
            val key = "$mode|$w|$h|${view.width}x${view.height}|${frame.scaleX}|${frame.scaleY}|$video|" +
                "${System.identityHashCode(surface)}|${surface.layoutParams?.width}x${surface.layoutParams?.height}"
            if (key == applied) return

            if (mode == AspectMode.ORIGINAL || video == null || video <= 0f) {
                // Nuvio's own fit: the picture fills its frame again.
                resized?.get()?.takeIf { it === surface }?.let { setSize(it, ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT) }
                resized = null
                scaling(exo, cropping = false)
                status = "${modeName(mode)}${if (video == null) " · film ölçüsü bekleniyor" else ""} · ${w}×$h"
                applied = key(mode, view, frame, surface, video)
                return
            }

            // Nuvio's scale for this fit, from the frame (the film fitted in the player) …
            val scale = resolveAspectScale(mode, view.width.toFloat() / view.height, video)
            val sx = frame.scaleX.takeIf { abs(it - 1f) > 0.001f } ?: scale.scaleX
            val sy = frame.scaleY.takeIf { abs(it - 1f) > 0.001f } ?: scale.scaleY
            listOf(frame, surface).forEach {
                it.scaleX = 1f; it.scaleY = 1f
                it.translationX = 0f; it.translationY = 0f
            }
            frame.clipChildren = false
            frame.clipToPadding = false
            view.clipChildren = true
            val tw = (w * sx).roundToInt().coerceAtLeast(1)
            val th = (h * sy).roundToInt().coerceAtLeast(1)
            // … given to the picture as its real size. Past the screen's edges many TVs' video layer
            // squeezes the whole picture back into what is on screen (TV, 13 Aralık: "hâlâ
            // çalışmıyor"). So the picture is kept on the screen, and the film fills it and is cut by
            // the decoder (it keeps its shape: the same picture as the zoom, without leaving the
            // screen). Genişlet fills it without cutting. Only a zoom wider and taller than the
            // screen (a 16:9 film zoomed) still has to reach past the edges.
            val over = tw > view.width + 1 && th > view.height + 1
            if (over) {
                setSize(surface, tw, th)
                scaling(exo, cropping = false)
            } else {
                setSize(surface, minOf(tw, view.width), minOf(th, view.height))
                scaling(exo, cropping = mode != AspectMode.STRETCH)
            }
            resized = WeakReference(surface)
            val lp = surface.layoutParams
            status = "${modeName(mode)} · ${lp?.width}×${lp?.height} / ekran ${view.width}×${view.height}" +
                (if (over) " · taşıyor" else if (mode != AspectMode.STRETCH) " · kırpılıyor" else "") +
                (if (exo == null) " · çözücü yok" else "")
            applied = key(mode, view, frame, surface, video)
        }

        private fun modeName(mode: AspectMode) = when (mode) {
            AspectMode.ORIGINAL -> "Sığdır"
            AspectMode.FULL_SCREEN -> "Kırp"
            AspectMode.STRETCH -> "Genişlet"
            AspectMode.SLIGHT_ZOOM -> "Hafif yakınlaştırma"
            AspectMode.CINEMA_ZOOM -> "Sinema yakınlaştırma"
            AspectMode.VERTICAL_STRETCH -> "Yüksekliğe sığdır"
            AspectMode.HORIZONTAL_STRETCH -> "Genişliğe sığdır"
        }

        private fun key(mode: AspectMode, view: View, frame: View, surface: View, video: Float?) =
            "$mode|${frame.width}|${frame.height}|${view.width}x${view.height}|${frame.scaleX}|${frame.scaleY}|$video|" +
                "${System.identityHashCode(surface)}|${surface.layoutParams?.width}x${surface.layoutParams?.height}"

        /** The decoder fills the picture and cuts what is past it ([cropping]), or fits it whole. */
        private fun scaling(exo: androidx.media3.exoplayer.ExoPlayer?, cropping: Boolean) {
            exo ?: return
            val want = if (cropping) androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                else androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            runCatching { if (exo.videoScalingMode != want) exo.videoScalingMode = want }
        }

        // The other player (mpv): its fits were a scale of its view too, which these TVs ignore
        // (TV, 10 Aralık: "dizide ekran ayarı yapamıyorum", Görüntü seçiliyor ama değişmiyor). Here
        // mpv draws the fit itself (zoom, crop, stretch inside its own picture) and the view stays
        // at scale 1.
        private var mpvView = WeakReference<NuvioMpvSurfaceView>(null)
        private var mpvSearch = 0L
        private var mpvApplied = ""
        private var modeField: java.lang.reflect.Field? = null

        private fun mpvCheck(root: View) {
            val v = mpvView.get()?.takeIf { it.isAttachedToWindow } ?: run {
                val now = SystemClock.uptimeMillis()
                if (now - mpvSearch < 1_000) return
                mpvSearch = now
                (findMpv(root) ?: return).also { mpvView = WeakReference(it); mpvApplied = "" }
            }
            if (v.width <= 0 || v.height <= 0) return
            val mode = mpvMode(v) ?: return
            val video = runCatching {
                v.mpv.getPropertyDouble("video-params/aspect")?.toFloat()
            }.getOrNull()?.takeIf { it > 0f }
            val viewAspect = ((v.parent as? View)?.takeIf { it.width > 0 && it.height > 0 } ?: v).let { it.width.toFloat() / it.height }
            if (v.scaleX != 1f || v.scaleY != 1f) { v.scaleX = 1f; v.scaleY = 1f }
            val key = "$mode|$video|$viewAspect"
            if (key == mpvApplied) return
            val wide = video != null && video > viewAspect
            val narrow = video != null && video < viewAspect
            // panscan 1 fills the screen by cutting the film's edges; video-zoom is log2 of the zoom.
            val (panscan, zoom, keep) = when (mode) {
                AspectMode.ORIGINAL -> Triple(0.0, 0.0, true)
                AspectMode.FULL_SCREEN -> Triple(1.0, 0.0, true)
                AspectMode.STRETCH -> Triple(0.0, 0.0, false)
                AspectMode.SLIGHT_ZOOM -> Triple(0.0, ln2(1.15), true)
                AspectMode.CINEMA_ZOOM -> Triple(0.0, ln2(1.33), true)
                AspectMode.VERTICAL_STRETCH -> Triple(if (wide) 1.0 else 0.0, 0.0, true)
                AspectMode.HORIZONTAL_STRETCH -> Triple(if (narrow) 1.0 else 0.0, 0.0, true)
            }
            val ok = runCatching {
                v.mpv.setPropertyString("keepaspect", if (keep) "yes" else "no")
                v.mpv.setPropertyDouble("panscan", panscan)
                v.mpv.setPropertyDouble("video-zoom", zoom)
            }.isSuccess
            // Needing the film's shape and not knowing it yet: asked again on a later frame.
            val needsVideo = mode == AspectMode.VERTICAL_STRETCH || mode == AspectMode.HORIZONTAL_STRETCH
            if (ok && (!needsVideo || video != null)) mpvApplied = key
            status = "${modeName(mode)} · öteki oynatıcı${if (ok) "" else " · uygulanamadı"}"
        }

        private fun ln2(x: Double) = kotlin.math.ln(x) / kotlin.math.ln(2.0)

        private fun mpvMode(v: NuvioMpvSurfaceView): AspectMode? = try {
            val f = modeField ?: NuvioMpvSurfaceView::class.java.getDeclaredField("currentAspectMode")
                .apply { isAccessible = true }.also { modeField = it }
            f.get(v) as? AspectMode
        } catch (_: Exception) {
            null
        }

        private fun findMpv(view: View): NuvioMpvSurfaceView? {
            if (view is NuvioMpvSurfaceView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findMpv(view.getChildAt(i))?.let { return it }
            }
            return null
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
            if ((view is android.view.SurfaceView || view is android.view.TextureView) &&
                view !is com.nuvio.tv.libass.media.widget.AssSubtitleSurfaceView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findSurface(view.getChildAt(i))?.let { return it }
            }
            return null
        }
    }
}
