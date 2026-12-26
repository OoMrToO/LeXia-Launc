// LeXia: not Nuvio code. The player's "Görüntü" fits: chosen in one step, and what they did, for the player's words.
package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import com.nuvio.tv.R
import java.lang.ref.WeakReference
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * In the film player the fits are the player's own ([applyExoAspectMode]: the video's frame is scaled) and
 * nothing here touches the picture. Four tries of LeXia's to do it another way (a real size, a crop in the
 * decoder, a picture drawn with the page) stood in its way: on the owner's TV the original app's fits work,
 * and ours turned the screen black and gave up (26 Aralık). What was left between the two is put right in
 * [choose] and [LeXiaFitScreen]. In the other player (mpv) the fit is mpv's own, set here ([Watch.mpvCheck]).
 */
object LeXiaPictureFit {
    @Volatile private var said = ""
    private var page = WeakReference<View>(null)

    /** What the last fit did, for "Bilgi": the fit, how large the picture is now, the screen's refresh rate. */
    val status: String
        get() {
            val hz = if (Build.VERSION.SDK_INT < 23) null else runCatching { page.get()?.display?.mode?.refreshRate }.getOrNull()
            return said + if (said.isEmpty() || hz == null) "" else " · ${String.format(Locale.US, "%.0f", hz)} Hz"
        }

    /** The fit chosen changes nothing for this film (a 16:9 film already fills the screen). The Görüntü note says so. */
    val sameAsBefore = androidx.compose.runtime.mutableStateOf(false)

    /** The film player's picture is zoomed or stretched now; null while the film's own shape is not known. */
    val zoomed = MutableStateFlow<Boolean?>(null)

    fun attach(activity: Activity) {
        val root = activity.window.decorView
        page = WeakReference(root)
        said = ""
        sameAsBefore.value = false
        zoomed.value = null
        val watch = Watch()
        root.viewTreeObserver.addOnPreDrawListener(ViewTreeObserver.OnPreDrawListener {
            runCatching { watch.check(root) }
            true
        })
    }

    /**
     * The fit chosen from the list, at once. The player only knows "the next one": stepped to the chosen one, the
     * picture went through every fit between, each was kept, and the kept ones came back one after another.
     */
    internal fun choose(c: PlayerRuntimeController, mode: AspectMode) {
        val label = aspectModeLabel(mode, c.context::getString)
        c._uiState.update { it.copy(aspectMode = mode, showAspectRatioIndicator = true, aspectRatioIndicatorText = label) }
        c.scope.launch { c.deviceLocalPlayerPreferences.setAspectMode(mode) }
        c.hideAspectRatioIndicatorJob?.cancel()
        c.hideAspectRatioIndicatorJob = c.scope.launch {
            delay(1_500)
            // With a note beside it there is more to read.
            if (sameAsBefore.value) delay(3_000)
            c._uiState.update { it.copy(showAspectRatioIndicator = false) }
        }
    }

    private class Watch {
        private var player = WeakReference<PlayerView>(null)
        private var lastSearch = 0L
        private var seen = ""

        fun check(root: View) {
            mpvCheck(root)
            val view = player.get()?.takeIf { it.isAttachedToWindow } ?: run {
                val now = SystemClock.uptimeMillis()
                if (now - lastSearch < 500) return
                lastSearch = now
                (find(root) ?: return).also { player = WeakReference(it); seen = "" }
            }
            val frame = view.findViewById<AspectRatioFrameLayout>(androidx.media3.ui.R.id.exo_content_frame) ?: return
            val mode = view.getTag(R.id.player_view_aspect_mode_tag) as? AspectMode ?: return
            if (frame.width <= 0 || frame.height <= 0 || view.width <= 0 || view.height <= 0) return
            val video = readExoVideoAspectRatio(view)?.takeIf { it > 0f }
            val key = "$mode|${frame.width}x${frame.height}|${frame.scaleX}|${frame.scaleY}|${view.width}x${view.height}|$video"
            if (key == seen) return
            seen = key
            if (video == null) {
                // A new film: what it needs is not known yet, the screen stays as it is.
                sameAsBefore.value = false
                said = "${modeName(mode)} · film ölçüsü bekleniyor"
                return
            }
            val scale = resolveAspectScale(mode, view.width.toFloat() / view.height, video)
            val changes = abs(scale.scaleX - 1f) > 0.01f || abs(scale.scaleY - 1f) > 0.01f
            sameAsBefore.value = mode != AspectMode.ORIGINAL && !changes
            zoomed.value = changes
            said = "${modeName(mode)} · ${(frame.width * frame.scaleX).roundToInt()}×${(frame.height * frame.scaleY).roundToInt()}" +
                " / ekran ${view.width}×${view.height}"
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
        private var mpvApplied = ""
        private var mpvAskedAt = 0L
        private var modeField: java.lang.reflect.Field? = null

        private fun mpvCheck(root: View) {
            val v = mpvView.get()?.takeIf { it.isAttachedToWindow } ?: run {
                val now = SystemClock.uptimeMillis()
                if (now - mpvSearch < 1_000) return
                mpvSearch = now
                (findMpv(root) ?: return).also { mpvView = WeakReference(it); mpvApplied = "" }
            }
            if (v.width <= 0 || v.height <= 0) return
            // It draws the fit itself, whatever the screen's refresh rate.
            zoomed.value = false
            if (v.scaleX != 1f || v.scaleY != 1f) { v.scaleX = 1f; v.scaleY = 1f }
            // Not on every frame: asking the other player for the film's shape waits on its own
            // lock, and the page draws up to 60 times a second while the bar moves.
            val now = SystemClock.uptimeMillis()
            if (now - mpvAskedAt < 300) return
            mpvAskedAt = now
            val mode = mpvMode(v) ?: return
            val video = runCatching {
                v.mpv.getPropertyDouble("video-params/aspect")?.toFloat()
            }.getOrNull()?.takeIf { it > 0f }
            val viewAspect = ((v.parent as? View)?.takeIf { it.width > 0 && it.height > 0 } ?: v).let { it.width.toFloat() / it.height }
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
            said = "${modeName(mode)} · öteki oynatıcı${if (ok) "" else " · uygulanamadı"}"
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

        private fun find(view: View): PlayerView? {
            if (view is PlayerView) return view
            if (view is ViewGroup) {
                for (i in 0 until view.childCount) find(view.getChildAt(i))?.let { return it }
            }
            return null
        }
    }
}
