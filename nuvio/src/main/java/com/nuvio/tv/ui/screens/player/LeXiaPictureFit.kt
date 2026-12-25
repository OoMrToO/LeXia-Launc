// LeXia: not Nuvio code. Makes the player's "Görüntü" fits show on TVs that ignore a scaled video surface.
package com.nuvio.tv.ui.screens.player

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
import java.util.WeakHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.ThreadPoolExecutor
import java.util.concurrent.TimeUnit

/**
 * Nuvio shows a fit (crop, stretch, zoom…) by scaling the video's frame (View.scaleX/scaleY).
 * Many TVs put the film on their own video layer, which follows the frame's size but not its
 * scale: the fit is ticked and the picture stays as it was. Here the same fit is given to the
 * picture (the video surface inside the frame) as its real size instead, and the scale goes back
 * to 1: every TV follows a size. The frame and Nuvio's resize mode are left as Nuvio set them.
 *
 * It works only when there is something to do: the player calls [sync] each time it applied a fit (one chosen,
 * a new film, another size), so nothing runs per frame and no timer does (25 Aralık).
 */
object LeXiaPictureFit {

    /** What the last fit did, for "Teknik bilgi": the fit, the picture's size, cut or not. */
    @Volatile
    var status: String = ""
        private set

    /** By the player's own view; only used on the main thread. */
    private val fixers = WeakHashMap<PlayerView, Fixer>()

    /** The player just applied [mode] to [view]: the picture is given the size it asks for, before it is drawn. */
    fun sync(view: PlayerView, mode: AspectMode) {
        runCatching { fixers.getOrPut(view) { Fixer(view) }.apply(mode) }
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

    private class Fixer(view: PlayerView) {
        // Weak: this is kept by its view and must not keep it.
        private val player = WeakReference(view)
        private var mode = AspectMode.ORIGINAL
        private var heard = WeakReference<androidx.media3.common.Player>(null)

        /**
         * The player view lays a film of another size out in the film's own shape. Heard after it, in the same
         * turn: the fit's shape is back before the page is drawn, and nothing blinks when a stream changes size.
         */
        private val sizes = object : androidx.media3.common.Player.Listener {
            override fun onVideoSizeChanged(videoSize: androidx.media3.common.VideoSize) {
                player.get()?.takeIf { it.isAttachedToWindow }?.let { applyExoAspectMode(it, mode) }
                runCatching { check() }
            }
        }

        init {
            view.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) = Unit
                override fun onViewDetachedFromWindow(v: View) = letGo()
            })
        }

        fun apply(mode: AspectMode) {
            this.mode = mode
            check()
        }

        private fun hear(now: androidx.media3.common.Player?) {
            val was = heard.get()
            if (was === now) return
            was?.removeListener(sizes)
            heard = WeakReference(now)
            now?.addListener(sizes)
        }

        /** The page went: nothing of ours stays on the player. */
        private fun letGo() {
            hear(null)
            val tv = texture
            if (tv != null) {
                val frame = tv.parent as? AspectRatioFrameLayout
                val owner = textureExo.get()
                if (frame != null && owner != null && player.get()?.player === owner) giveBack(frame, owner)
                else {
                    usual.get()?.visibility = View.VISIBLE
                    runCatching { owner?.removeListener(frameListener); owner?.clearVideoTextureView(tv) }
                    (tv.parent as? ViewGroup)?.removeView(tv)
                    texture = null
                    textureExo = WeakReference(null)
                    usual = WeakReference(null)
                }
            }
            applied = ""
        }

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

        private fun check() {
            val view = player.get()?.takeIf { it.isAttachedToWindow } ?: return
            hear(view.player)
            val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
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
                    runCatching { check() }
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

        private fun findSurface(view: View): View? {
            if ((view is android.view.SurfaceView || view is android.view.TextureView) && view !== texture &&
                view !is com.nuvio.tv.libass.media.widget.AssSubtitleSurfaceView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) findSurface(view.getChildAt(i))?.let { return it }
            }
            return null
        }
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

    /** panscan 1 fills the screen by cutting the film's edges; zoom is log2 of the zoom; keep: the film's own shape. */
    internal data class Mpv(val panscan: Double, val zoom: Double, val keep: Boolean)

    /** Null while the fit goes by the film's shape and that is not known yet. */
    internal fun mpvFit(mode: AspectMode, view: Float, video: Float?): Mpv? = when (mode) {
        AspectMode.ORIGINAL -> Mpv(0.0, 0.0, true)
        AspectMode.FULL_SCREEN -> Mpv(1.0, 0.0, true)
        AspectMode.STRETCH -> Mpv(0.0, 0.0, false)
        AspectMode.SLIGHT_ZOOM -> Mpv(0.0, ln2(1.15), true)
        AspectMode.CINEMA_ZOOM -> Mpv(0.0, ln2(1.33), true)
        AspectMode.VERTICAL_STRETCH -> video?.let { Mpv(if (it > view) 1.0 else 0.0, 0.0, true) }
        AspectMode.HORIZONTAL_STRETCH -> video?.let { Mpv(if (it < view) 1.0 else 0.0, 0.0, true) }
    }

    private fun ln2(x: Double) = kotlin.math.ln(x) / kotlin.math.ln(2.0)

    /** mpv is asked on one thread of its own, in order: an answer can wait for its lock. The thread ends when idle. */
    private val mpvLine = ThreadPoolExecutor(1, 1, 10, TimeUnit.SECONDS, LinkedBlockingQueue()) { task ->
        Thread(task, "LeXia-picture-fit").apply { isDaemon = true }
    }.apply { allowCoreThreadTimeOut(true) }
    private const val MPV_AGAIN_MS = 500L

    /** Held while mpv is asked: it is never taken down in the middle of a question ([mpvGone]). */
    private val mpvLock = Any()
    /** What is wanted now; an older wish, or one of a player taken down, is dropped. */
    @Volatile private var mpvWish: Any? = null

    /** The other player's [view] is to show [mode]; [ready]: its engine is up. Always true: the view itself is not scaled. */
    fun mpv(view: NuvioMpvSurfaceView, mode: AspectMode, ready: Boolean): Boolean {
        if (view.scaleX != 1f || view.scaleY != 1f) { view.scaleX = 1f; view.scaleY = 1f }
        if (!ready || view.width <= 0 || view.height <= 0) return true
        val wish = Any()
        mpvWish = wish
        ask(view, mode, view.width.toFloat() / view.height, wish)
        return true
    }

    private fun ask(view: NuvioMpvSurfaceView, mode: AspectMode, shape: Float, wish: Any) {
        mpvLine.execute {
            val done = synchronized(mpvLock) {
                if (mpvWish !== wish) return@execute
                runCatching {
                    // The film asked for, not the one before it still being put away.
                    val video = if (!aspectModeNeedsVideoAspect(mode) || !view.isPositionFromRequestedMedia()) null
                        else view.mpv.getPropertyDouble("video-params/aspect")?.toFloat()?.takeIf { it > 0f }
                    val fit = mpvFit(mode, shape, video) ?: return@runCatching false
                    view.mpv.setPropertyString("keepaspect", if (fit.keep) "yes" else "no")
                    view.mpv.setPropertyDouble("panscan", fit.panscan)
                    view.mpv.setPropertyDouble("video-zoom", fit.zoom)
                    true
                }
            }
            view.post {
                if (mpvWish !== wish) return@post
                if (done.getOrNull() == false) view.postDelayed({ if (mpvWish === wish) ask(view, mode, shape, wish) }, MPV_AGAIN_MS)
                sameAsBefore.value = false
                unsupported.value = false
                status = "${modeName(mode)} · öteki oynatıcı" + when (done.getOrNull()) {
                    true -> ""
                    false -> " · film ölçüsü bekleniyor"
                    null -> " · uygulanamadı"
                }
            }
        }
    }

    /** The other player's engine is about to be taken down: nothing is asked of it from here on. */
    fun mpvGone() = synchronized(mpvLock) { mpvWish = null }
}
