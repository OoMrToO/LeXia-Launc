// LeXia: not Nuvio code. Makes the player's "Görüntü" fits show on TVs that ignore a scaled video surface.
package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.os.SystemClock
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import java.lang.ref.WeakReference
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean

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
        Fixer().attach(activity.window.decorView)
    }

    /**
     * The fit chosen changes nothing for this film (a 16:9 film already fills the screen: Sığdır,
     * Kırp, Genişlet and the two "sığdır" are the same picture). The Görüntü note says so.
     */
    val sameAsBefore = androidx.compose.runtime.mutableStateOf(false)

    /**
     * TV, 16 Aralık: on the Grundig the film went black on a zoom ("çizimle"): the film moved to our
     * picture and no frame came. When that happens the film is woken once on the new picture (its
     * video is let go and taken back, so the decoder starts fresh on it); if still no frame comes,
     * the usual picture comes back at once and, for this run of the app, zooms are not drawn this
     * way again: the Görüntü note says the other player (it zooms by itself) can show them.
     */
    @Volatile
    var textureFails = false
        private set
    val unsupported = androidx.compose.runtime.mutableStateOf(false)

    /** How a fit is shown by size alone: the picture's window is [aspect] wide for its height, its edges cut to fill it ([cut]) or not. */
    internal class Window(val aspect: Float, val cut: Boolean)

    /**
     * TV, 25 Aralık (a 2.2:1 film with bars above and below, no fit changing it): this TV follows neither a scaled
     * video window nor our own drawn picture, but every TV follows the window's plain size: that is how a 16:9 film
     * fills it. So a film with bars gets a window as large as the fit leaves on the screen, never past its edges,
     * and the TV is asked to cut the film to it. One that does not cut stretches it a little: no bars either way.
     * Null when size cannot show the fit: the film already has the window's shape (a zoom into a 16:9 file).
     */
    internal fun window(mode: AspectMode, viewW: Int, viewH: Int, video: Float): Window? {
        if (mode == AspectMode.ORIGINAL || viewW <= 0 || viewH <= 0 || video <= 0f) return null
        val view = viewW.toFloat() / viewH
        if (abs(video / view - 1f) < 0.02f) return null
        val scale = resolveAspectScale(mode, view, video)
        if (abs(scale.scaleX - 1f) < 0.01f && abs(scale.scaleY - 1f) < 0.01f) return null
        val wide = video > view
        val w = (if (wide) 1f else video / view) * scale.scaleX
        val h = (if (wide) view / video else 1f) * scale.scaleY
        return Window(view * w.coerceAtMost(1f) / h.coerceAtMost(1f), cut = mode != AspectMode.STRETCH)
    }

    /** How long the new picture may stay without a frame, before the wake-up and after it. */
    const val FIRST_FRAME_MS = 1_500L
    const val AFTER_WAKE_MS = 2_500L

    private class Fixer {
        companion object {
            private const val CHECK_INTERVAL_MS = 250L
            private const val MPV_POLL_MS = 500L
            // One daemon worker for all player instances; never strand one thread per playback.
            private val MPV_EXECUTOR = Executors.newSingleThreadExecutor { task ->
                Thread(task, "LeXia-picture-fit").apply { isDaemon = true }
            }
        }

        private var rootRef = WeakReference<View>(null)
        private val tick = object : Runnable {
            override fun run() {
                val root = rootRef.get() ?: return
                if (!root.isAttachedToWindow) return
                runCatching { check(root) }
                root.postDelayed(this, CHECK_INTERVAL_MS)
            }
        }
        private val attachListener = object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(view: View) {
                view.removeCallbacks(tick)
                view.post(tick)
            }

            override fun onViewDetachedFromWindow(view: View) {
                view.removeCallbacks(tick)
                val frame = texture?.parent as? AspectRatioFrameLayout
                if (frame != null) giveBack(frame, textureExo.get())
            }
        }

        fun attach(root: View) {
            rootRef = WeakReference(root)
            root.addOnAttachStateChangeListener(attachListener)
            if (root.isAttachedToWindow) root.post(tick)
        }

        private var player = WeakReference<PlayerView>(null)
        private var lastSearch = 0L
        /** What was last done: mode, sizes. Nothing changes while it stays the same. */
        private var applied = ""
        /**
         * Our own picture for a fit that changes the film (TV, 14 Aralık: "hiçbir ayar çalışmıyor").
         * The player's usual picture (a SurfaceView) goes to the TV's own video layer, which follows
         * neither a scale nor a size past the screen. A TextureView is drawn with the page, so the
         * frame's zoom and crop show on every TV. Used only while such a fit is chosen; Sığdır gives
         * the usual picture back (it is lighter, and keeps HDR).
         */
        private var texture: android.view.TextureView? = null
        private var textureExo = WeakReference<androidx.media3.exoplayer.ExoPlayer>(null)
        private var usual = WeakReference<View>(null)

        fun check(root: View) {
            mpvCheck(root)
            val view = player.get()?.takeIf { it.isAttachedToWindow } ?: run {
                val now = SystemClock.uptimeMillis()
                if (now - lastSearch < 500) return
                lastSearch = now
                (find(root) ?: return).also { player = WeakReference(it); applied = ""; texture = null; textureExo = WeakReference(null) }
            }
            val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
            val mode = view.getTag(R.id.player_view_aspect_mode_tag) as? AspectMode ?: return
            val w = frame.width
            val h = frame.height
            if (w <= 0 || h <= 0 || view.width <= 0 || view.height <= 0) return
            val video = readExoVideoAspectRatio(view)
            val exo = view.player as? androidx.media3.exoplayer.ExoPlayer
            // A new player (another source) or a new frame: our old picture is let go; the new player
            // is already on the usual picture.
            texture?.takeIf { it.parent !== frame || textureExo.get() !== exo }?.let { stale ->
                (stale.parent as? ViewGroup)?.removeView(stale)
                usual.get()?.visibility = View.VISIBLE
                texture = null
                textureExo = WeakReference(null)
                usual = WeakReference(null)
            }
            val ours = texture?.takeIf { it.parent === frame && textureExo.get() === exo && exo != null }
            if (sized(view, frame, exo, mode, video)) return
            val scale = resolveAspectScale(mode, view.width.toFloat() / view.height, video)
            val changes = abs(scale.scaleX - 1f) > 0.01f || abs(scale.scaleY - 1f) > 0.01f
            // Tunnelled play (the frame filled by the TV itself) has no picture of its own to move.
            val need = mode != AspectMode.ORIGINAL && video != null && video > 0f && changes && exo != null &&
                view.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT && !textureFails
            val key = "$mode|$w|$h|${view.width}x${view.height}|$video|${System.identityHashCode(exo)}|$need|" +
                "${System.identityHashCode(ours)}|${frame.scaleX}|${frame.scaleY}"
            if (key == applied) return
            sameAsBefore.value = mode != AspectMode.ORIGINAL && video != null && video > 0f && !changes
            unsupported.value = textureFails && mode != AspectMode.ORIGINAL && changes

            if (need) {
                val tv = ours ?: useTexture(frame, exo!!) ?: return
                // Nuvio's own zoom of the frame, now seen: the picture moves with the page.
                frame.scaleX = scale.scaleX
                frame.scaleY = scale.scaleY
                view.clipChildren = true
                status = "${modeName(mode)} · ${(w * scale.scaleX).roundToInt()}×${(h * scale.scaleY).roundToInt()} / " +
                    "ekran ${view.width}×${view.height} · çizimle"
                if (tv.parent !== frame) return
            } else {
                giveBack(frame, exo)
                if (unsupported.value) {
                    // Nuvio's own zoom of the frame stays as it set it (some TVs show it); nothing more.
                    status = "${modeName(mode)} · bu TV çizimle göstermedi, olağan görüntü · ${w}×$h"
                    applied = key
                    return
                }
                status = "${modeName(mode)}${if (video == null) " · film ölçüsü bekleniyor" else ""}" +
                    (if (sameAsBefore.value) " · film zaten ekranı dolduruyor" else "") + " · ${w}×$h"
            }
            applied = "$mode|$w|$h|${view.width}x${view.height}|$video|${System.identityHashCode(exo)}|$need|" +
                "${System.identityHashCode(texture?.takeIf { it.parent === frame })}|${frame.scaleX}|${frame.scaleY}"
        }

        /** The player whose window was given a fit's size ([window]). */
        private var shaped = WeakReference<androidx.media3.exoplayer.ExoPlayer>(null)

        /** The fit shown by the window's own size; false when it is not one of those (the window is then as the player made it). */
        private fun sized(view: PlayerView, frame: AspectRatioFrameLayout, exo: androidx.media3.exoplayer.ExoPlayer?, mode: AspectMode, video: Float?): Boolean {
            val fit = if (exo == null || video == null || view.resizeMode != AspectRatioFrameLayout.RESIZE_MODE_FIT) null
                else window(mode, view.width, view.height, video)
            if (fit == null || exo == null) {
                val was = shaped.get() ?: return false
                shaped = WeakReference(null)
                applied = ""
                if (was === exo) {
                    was.videoScalingMode = androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT
                    video?.let { frame.setAspectRatio(it) }
                }
                return false
            }
            giveBack(frame, exo)
            shaped = WeakReference(exo)
            // The player's own zoom of the window, set again at every layout: this TV ignores it, and it is in the size now.
            if (frame.scaleX != 1f || frame.scaleY != 1f) {
                frame.scaleX = 1f
                frame.scaleY = 1f
                placeSubtitles(view, frame, exo)
            }
            frame.translationX = 0f
            frame.translationY = 0f
            val how = if (fit.cut) androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING
                else androidx.media3.common.C.VIDEO_SCALING_MODE_SCALE_TO_FIT
            if (exo.videoScalingMode != how) exo.videoScalingMode = how
            // Nothing happens while it stays the same; the player puts the film's own shape back with a new picture size.
            frame.setAspectRatio(fit.aspect)
            sameAsBefore.value = false
            unsupported.value = false
            status = "${modeName(mode)} · ${frame.width}×${frame.height} / ekran ${view.width}×${view.height}" + if (fit.cut) " · kırpılıyor" else ""
            applied = ""
            return true
        }

        /** Styled (ASS) subtitles stand on the picture as it is now; the player placed them on its own zoomed one. */
        private fun placeSubtitles(view: PlayerView, frame: AspectRatioFrameLayout, exo: androidx.media3.exoplayer.ExoPlayer) {
            val over = view.findViewById<FrameLayout>(R.id.libass_overlay_container_gl) ?: return
            val handler = exo.getAssHandlerCompat() ?: return
            val at = transformedChildBoundsInParent(frame)?.let { libassOverlayMargins(over.width, over.height, it) } ?: return
            handler.setMargins(at.top, at.bottom, at.left, at.right)
            (0 until over.childCount).map { over.getChildAt(it) }
                .filterIsInstance<com.nuvio.tv.libass.media.widget.AssSubtitleSurfaceView>().firstOrNull()?.invalidateSubtitles()
        }

        /** The film moves to our picture, laid where the usual one is; the usual one is hidden. */
        private fun useTexture(frame: AspectRatioFrameLayout, exo: androidx.media3.exoplayer.ExoPlayer): android.view.TextureView? {
            val old = findSurface(frame)
            val tv = android.view.TextureView(frame.context)
            val at = old?.let { frame.indexOfChild(it) }?.takeIf { it >= 0 }?.plus(1) ?: 0
            frame.addView(tv, at, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER))
            return runCatching {
                firstFrame = false
                exo.addListener(frameListener)
                exo.setVideoTextureView(tv)
                old?.visibility = View.INVISIBLE
                texture = tv
                textureExo = WeakReference(exo)
                usual = WeakReference(old)
                watch(frame, tv, exo, woken = false, FIRST_FRAME_MS)
                tv
            }.getOrElse {
                runCatching { exo.removeListener(frameListener) }
                frame.removeView(tv)
                null
            }
        }

        /** A frame reached our picture since the switch (the player says so). */
        @Volatile private var firstFrame = false
        private val frameListener = object : androidx.media3.common.Player.Listener {
            override fun onRenderedFirstFrame() { firstFrame = true }
        }

        /**
         * After [ms], has a frame come? Only judged while the film plays (a paused film sends none).
         * No frame: first the wake-up (video let go and taken back), then the usual picture.
         */
        private fun watch(frame: AspectRatioFrameLayout, tv: android.view.TextureView, exo: androidx.media3.exoplayer.ExoPlayer, woken: Boolean, ms: Long) {
            frame.postDelayed({
                if (texture !== tv || textureExo.get() !== exo || firstFrame) return@postDelayed
                if (!exo.isPlaying) { watch(frame, tv, exo, woken, ms); return@postDelayed }
                if (!woken) {
                    status = "$status · görüntü uyandırılıyor"
                    val before = exo.trackSelectionParameters
                    runCatching {
                        exo.trackSelectionParameters = before.buildUpon()
                            .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, true).build()
                    }
                    frame.postDelayed({
                        runCatching {
                            exo.trackSelectionParameters = exo.trackSelectionParameters.buildUpon()
                                .setTrackTypeDisabled(androidx.media3.common.C.TRACK_TYPE_VIDEO, false).build()
                        }
                    }, 250L)
                    watch(frame, tv, exo, woken = true, AFTER_WAKE_MS)
                } else {
                    // Still black: the usual picture back now, and not tried again in this run.
                    textureFails = true
                    applied = ""
                    giveBack(frame, exo)
                    frame.invalidate()
                }
            }, ms)
        }

        /** Back to the usual picture (Sığdır, or a fit that changes nothing). */
        private fun giveBack(frame: AspectRatioFrameLayout, exo: androidx.media3.exoplayer.ExoPlayer?) {
            val tv = texture ?: return
            texture = null
            val old = usual.get()
            usual = WeakReference(null)
            old?.visibility = View.VISIBLE
            val owner = textureExo.get()
            textureExo = WeakReference(null)
            runCatching { owner?.removeListener(frameListener) }
            if (owner != null && owner === exo) runCatching {
                when (old) {
                    is android.view.SurfaceView -> exo.setVideoSurfaceView(old)
                    is android.view.TextureView -> exo.setVideoTextureView(old)
                    else -> exo.clearVideoTextureView(tv)
                }
            }
            (tv.parent as? ViewGroup)?.removeView(tv)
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

        // The other player (mpv): its fits were a scale of its view too, which these TVs ignore
        // (TV, 10 Aralık: "dizide ekran ayarı yapamıyorum", Görüntü seçiliyor ama değişmiyor). Here
        // mpv draws the fit itself (zoom, crop, stretch inside its own picture) and the view stays
        // at scale 1.
        private var mpvView = WeakReference<NuvioMpvSurfaceView>(null)
        private var mpvSearch = 0L
        private var mpvAskedAt = 0L
        @Volatile private var mpvApplied = ""
        private val mpvBusy = AtomicBoolean(false)
        private fun mpvCheck(root: View) {
            val v = mpvView.get()?.takeIf { it.isAttachedToWindow } ?: run {
                val now = SystemClock.uptimeMillis()
                if (now - mpvSearch < 1_000) return
                mpvSearch = now
                (findMpv(root) ?: return).also { mpvView = WeakReference(it); mpvApplied = "" }
            }
            if (v.width <= 0 || v.height <= 0) return
            if (v.scaleX != 1f || v.scaleY != 1f) { v.scaleX = 1f; v.scaleY = 1f }
            // libmpv property calls may wait for its playback lock. Keep both reads and writes
            // off the UI thread; a single worker also prevents stale requests piling up.
            val now = SystemClock.uptimeMillis()
            if (now - mpvAskedAt < MPV_POLL_MS || !mpvBusy.compareAndSet(false, true)) return
            mpvAskedAt = now
            val mode = v.lexiaAspectMode
            val parent = (v.parent as? View)?.takeIf { it.width > 0 && it.height > 0 }
            val viewAspect = (parent ?: v).let { it.width.toFloat() / it.height }
            try {
                MPV_EXECUTOR.execute {
                    try {
                        if (!v.isAttachedToWindow) return@execute
                        val video = runCatching {
                            v.mpv.getPropertyDouble("video-params/aspect")?.toFloat()
                        }.getOrNull()?.takeIf { it > 0f }
                        val key = "$mode|$video|$viewAspect"
                        var ok = true
                        if (key != mpvApplied) {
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
                            ok = runCatching {
                                v.mpv.setPropertyString("keepaspect", if (keep) "yes" else "no")
                                v.mpv.setPropertyDouble("panscan", panscan)
                                v.mpv.setPropertyDouble("video-zoom", zoom)
                            }.isSuccess
                            // Needing the film's shape and not knowing it yet: ask again on the next poll.
                            val needsVideo = mode == AspectMode.VERTICAL_STRETCH || mode == AspectMode.HORIZONTAL_STRETCH
                            if (ok && (!needsVideo || video != null)) mpvApplied = key
                        }
                        rootRef.get()?.post {
                            if (mpvView.get() === v && v.isAttachedToWindow) {
                                status = "${modeName(mode)} · öteki oynatıcı${if (ok) "" else " · uygulanamadı"}"
                            }
                        }
                    } finally {
                        mpvBusy.set(false)
                    }
                }
            } catch (_: java.util.concurrent.RejectedExecutionException) {
                mpvBusy.set(false)
            }
        }

        private fun ln2(x: Double) = kotlin.math.ln(x) / kotlin.math.ln(2.0)

        private fun findMpv(view: View): NuvioMpvSurfaceView? {
            if (view is NuvioMpvSurfaceView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findMpv(view.getChildAt(i))?.let { return it }
            }
            return null
        }

        private fun find(view: View): PlayerView? {
            if (view is PlayerView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
            }
            return null
        }

        private fun findSurface(view: View): View? {
            if ((view is android.view.SurfaceView || view is android.view.TextureView) && view !== texture &&
                view !is com.nuvio.tv.libass.media.widget.AssSubtitleSurfaceView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findSurface(view.getChildAt(i))?.let { return it }
            }
            return null
        }
    }
}
