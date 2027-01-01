// LeXia: not Nuvio code. The player's "Görüntü" fits: chosen in one step, and what they did, for the player's words.
package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.view.SurfaceView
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
 * In the film player the fits are done the player's own way ([applyExoAspectMode]: the video's frame is scaled).
 * Four tries of LeXia's to do it another way (a real size, a crop in the decoder, a picture drawn with the page)
 * stood in its way: on the owner's TV the original app's fits work, and ours turned the screen black and gave up
 * (26 Aralık). What was left between the two is put right in [choose] and [LeXiaFitScreen].
 *
 * The one thing added is how much: a film with its black bars drawn into a 16:9 picture filled the screen for the
 * player, so "Kırp" and "Genişlet" did nothing in most films (27 Aralık). While such a fit is on, the bars are
 * read off the picture ([LeXiaBars]) and the same frame is scaled by what the film itself needs. In the other
 * player (mpv) the fit is mpv's own, set here ([Watch.mpvCheck]).
 */
object LeXiaPictureFit {
    @Volatile private var said = ""
    /** In a test: what the film shows (480 by 270 dots) in place of the TV's picture. */
    var shows: ((SurfaceView) -> IntArray?)? = null
    private var page = WeakReference<View>(null)

    /** What the last fit did, for "Bilgi": the fit, how large the picture is now, the screen's refresh rate. */
    val status: String
        get() {
            val hz = if (Build.VERSION.SDK_INT < 23) null else runCatching { page.get()?.display?.mode?.refreshRate }.getOrNull()
            return said + if (said.isEmpty() || hz == null) "" else " · ${String.format(Locale.US, "%.0f", hz)} Hz"
        }

    /** The fit chosen changes nothing for this film (a 16:9 film already fills the screen). The Görüntü note says so. */
    val sameAsBefore = androidx.compose.runtime.mutableStateOf(false)

    /** The film's black bars are being read: the fit chosen comes in a moment. The Görüntü note says so. */
    val measuring = androidx.compose.runtime.mutableStateOf(false)

    /** The film is known to have no black bars at all. */
    val full = androidx.compose.runtime.mutableStateOf(false)

    /** Told once the film's shape is known (and again when it turns out another): whether it fills the screen as it is. */
    @Volatile var onShape: ((full: Boolean) -> Unit)? = null

    /** "Diğer" is open: the film's bars are read, for the list of fits to know which of them change this film. */
    @Volatile internal var listOpen = false

    @Volatile private var able: Set<AspectMode> = AspectMode.entries.toSet() - TWINS

    /** The fits worth a line for this film: those that show something the ones before them do not, and [chosen]. */
    fun fits(chosen: AspectMode): List<AspectMode> = able.let { a -> AspectMode.entries.filter { it in a || it == chosen } }

    /** The film player's picture is zoomed or stretched now; null while the film's own shape is not known. */
    val zoomed = MutableStateFlow<Boolean?>(null)

    fun attach(activity: Activity) {
        val root = activity.window.decorView
        page = WeakReference(root)
        said = ""
        sameAsBefore.value = false
        measuring.value = false
        full.value = false
        listOpen = false
        able = AspectMode.entries.toSet() - TWINS
        zoomed.value = null
        val watch = Watch(root)
        root.viewTreeObserver.addOnPreDrawListener(ViewTreeObserver.OnPreDrawListener {
            runCatching { watch.check() }
            true
        })
        root.addOnAttachStateChangeListener(object : View.OnAttachStateChangeListener {
            override fun onViewAttachedToWindow(v: View) = Unit
            override fun onViewDetachedFromWindow(v: View) = watch.close()
        })
    }

    /** One of these is always "Kırp" and the other "Sığdır", but for a film with bars on all four sides. */
    private val TWINS: Set<AspectMode> get() = setOf(AspectMode.VERTICAL_STRETCH, AspectMode.HORIZONTAL_STRETCH)

    /** The fits that depend on the film's shape. */
    internal fun shaped(mode: AspectMode) = when (mode) {
        AspectMode.FULL_SCREEN, AspectMode.STRETCH, AspectMode.VERTICAL_STRETCH, AspectMode.HORIZONTAL_STRETCH -> true
        AspectMode.ORIGINAL, AspectMode.SLIGHT_ZOOM, AspectMode.CINEMA_ZOOM -> false
    }

    /** Those of the fits [scaled] each its own way; the two zooms always, whatever they happen to equal. */
    private fun different(scaled: (AspectMode) -> AspectScale): Set<AspectMode> {
        val seen = ArrayList<AspectScale>()
        return AspectMode.entries.filterTo(LinkedHashSet()) { m ->
            val s = scaled(m)
            val new = !shaped(m) || seen.none { abs(it.scaleX - s.scaleX) < 0.01f && abs(it.scaleY - s.scaleY) < 0.01f }
            if (m == AspectMode.ORIGINAL || shaped(m)) seen += s
            new
        }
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
            if (sameAsBefore.value || measuring.value) delay(3_000)
            c._uiState.update { it.copy(showAspectRatioIndicator = false) }
        }
    }

    /** The film's own shape in what [LeXiaEye] sees, for as long as one file plays. */
    private class Film(val what: Any?) {
        val shape = LeXiaShape()
        var refused = 0
        var empty = 0
        var lit = false
        /** Looks at the playing film that told nothing, one after another: a very dark film, or a TV that darkens what it hands out. */
        var dim = 0
        var told: Boolean? = null
        /** When the shape was first known. */
        var knownAt = 0L

        /** Some TVs do not let the film's picture be seen at all. */
        val unseen: Boolean get() = !lit && (refused >= 8 || empty >= 20) || shape.inside == null && dim >= 60
    }

    private class Watch(private val root: View) {
        private var player = WeakReference<PlayerView>(null)
        private var lastSearch = 0L
        private var seen = ""
        private val eye = LeXiaEye()
        private var film = Film(null)
        /** The shape in use; a new file keeps the one before it until its own is known. */
        private var inside: LeXiaInside? = null
        private var looking = false
        private val again = Runnable { looking = false; runCatching { check(); look() } }

        fun check() {
            mpvCheck()
            if (mpvView.get()?.isAttachedToWindow == true) return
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
            val what = view.player?.currentMediaItem
            if (what != film.what) film = Film(what)
            if (video != null && !looking && (shaped(mode) || listOpen)) look()
            val key = "$mode|${frame.width}x${frame.height}|${frame.scaleX}|${frame.scaleY}|${view.width}x${view.height}|$video|$inside|${film.unseen}|${film.shape.inside}"
            if (key == seen) return
            seen = key
            if (video == null) {
                // A new film: what it needs is not known yet, the screen stays as it is.
                sameAsBefore.value = false
                measuring.value = false
                said = "${modeName(mode)} · film ölçüsü bekleniyor"
                return
            }
            val own = film.shape.inside ?: if (film.unseen) LeXiaBars.usual(video) ?: LeXiaInside.WHOLE else null
            if (own != null) inside = own
            val use = inside ?: LeXiaInside.WHOLE
            // The player's own numbers; others only where the film's own bars ask for them.
            fun scaled(m: AspectMode) = if (use.whole) resolveAspectScale(m, view.width.toFloat() / view.height, video)
                else LeXiaBars.fit(m, view.width.toFloat(), view.height.toFloat(), frame.width.toFloat(), frame.height.toFloat(), use)
            val scale = scaled(mode)
            if (abs(frame.scaleX - scale.scaleX) > 0.001f || abs(frame.scaleY - scale.scaleY) > 0.001f) {
                frame.scaleX = scale.scaleX
                frame.scaleY = scale.scaleY
            }
            val changes = abs(scale.scaleX - 1f) > 0.01f || abs(scale.scaleY - 1f) > 0.01f
            tell(mode, changes, own, if (own == null) null else different(::scaled))
            zoomed.value = changes
            said = "${modeName(mode)} · ${(frame.width * scale.scaleX).roundToInt()}×${(frame.height * scale.scaleY).roundToInt()}" +
                " / ekran ${view.width}×${view.height}" + bars(own)
        }

        /** The words beside the fit's name, and the list of fits; [ways]: those that show this film differently, null: not known yet. */
        private fun tell(mode: AspectMode, changes: Boolean, own: LeXiaInside?, ways: Set<AspectMode>?) {
            measuring.value = shaped(mode) && !changes && own == null
            sameAsBefore.value = shaped(mode) && !changes && own != null
            full.value = ways != null && !film.unseen && ways.none(::shaped)
            able = ways ?: (AspectMode.entries.toSet() - TWINS)
            if (ways != null && !film.unseen && film.told != full.value) {
                film.told = full.value
                onShape?.invoke(full.value)
            }
        }

        private fun bars(own: LeXiaInside?) = when {
            film.unseen -> " · bant ölçülemedi"
            own == null || own.whole -> ""
            else -> " · gömülü bant %${((1f - own.wide * own.tall) * 100).roundToInt()}"
        }

        /**
         * One look at the film, and the next one after it: often until its shape is known, then now and then while the
         * fit needs it. None while the page is behind another or the fit needs none.
         */
        private fun look() {
            if (looking || !root.isAttachedToWindow || root.windowVisibility != View.VISIBLE) return
            val mpv = mpvView.get()?.takeIf { it.isAttachedToWindow }
            val at: SurfaceView
            val frame: Float
            // Before the film's first pictures there is nothing to see: that is not the TV hiding them.
            var plays = true
            if (mpv != null) {
                // mpv's surface shows the fit too: only the plain picture tells the film's shape. A fit that changes
                // nothing so far leaves it plain: the film may have begun with a sign that fills the screen.
                if (!mpvPlain || SystemClock.uptimeMillis() - mpvDrawnAt < 300) {
                    if (mpvWaits) later(150)
                    return
                }
                if (film.shape.inside != null && runCatching { mpv.mpv.getPropertyString("pause") }.getOrNull() == "yes") return later(1_000)
                at = mpv
                frame = mpv.width.toFloat() / mpv.height
            } else {
                val view = player.get()?.takeIf { it.isAttachedToWindow } ?: return
                val mode = view.getTag(R.id.player_view_aspect_mode_tag) as? AspectMode ?: return
                if (!shaped(mode) && !listOpen) return
                at = view.videoSurfaceView as? SurfaceView ?: return
                frame = readExoVideoAspectRatio(view)?.takeIf { it > 0f } ?: return
                plays = view.player?.isPlaying == true
                // A film standing still shows nothing new.
                if (film.shape.inside != null && !plays) return later(1_000)
            }
            val of = film
            eye.look(at) { s ->
                if (of !== film) return@look
                val now = SystemClock.uptimeMillis()
                if (s.given && !s.empty) of.lit = true else if (plays) { if (s.empty) of.empty++ else of.refused++ }
                if (s.inside != null) of.dim = 0 else if (plays && s.given && !s.empty) of.dim++
                val new = s.inside != null && of.shape.saw(now, s.inside, frame)
                if (new && of.knownAt == 0L) of.knownAt = now
                if (new || of.unseen) runCatching { check() }
            }
            val known = of.shape.inside != null
            later(when {
                of.unseen -> 2_000L
                !known || of.shape.doubted -> 300L
                SystemClock.uptimeMillis() - of.knownAt < 30_000L -> 1_000L
                else -> 5_000L
            })
        }

        private fun later(ms: Long) {
            looking = true
            root.postDelayed(again, ms)
        }

        fun close() {
            root.removeCallbacks(again)
            looking = true
            eye.close()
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
        /** The fit mpv shows now, since when, and whether the one chosen waits for the film's shape. */
        private var mpvDrawn: AspectMode? = null
        private var mpvDrawnAt = 0L
        private var mpvPlain = false
        private var mpvWaits = false

        private fun mpvCheck() {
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
            val what = runCatching { v.mpv.getPropertyString("path") }.getOrNull()
            if (what != film.what) { film = Film(what); inside = null }
            // Bars are looked for in 16:9 files; any other shape mpv knows by itself.
            val hidden = video != null && abs(video / viewAspect - 1f) < 0.03f
            val own = if (!hidden) LeXiaInside.WHOLE else film.shape.inside ?: if (film.unseen) LeXiaBars.usual(video!!) else null
            mpvWaits = own == null && shaped(mode)
            if (hidden && !looking && (mpvWaits || listOpen || mpvPlain && shaped(mode))) look()
            val draw = if (mpvWaits) AspectMode.ORIGINAL else mode
            val key = "$mode|$draw|$video|$viewAspect|$own"
            if (key == mpvApplied) return
            val wide = video != null && video > viewAspect
            val narrow = video != null && video < viewAspect
            val bars = own?.takeIf { hidden && !it.whole }
            fun scaled(m: AspectMode) = when {
                bars != null -> LeXiaBars.fit(m, viewAspect, 1f, viewAspect, 1f, bars)
                else -> resolveAspectScale(m, viewAspect, video)
            }
            val scale = if (bars != null && shaped(draw)) scaled(draw) else AspectScale(1f, 1f)
            // panscan 1 fills the screen by cutting the film's edges; video-zoom is log2 of the zoom.
            val (panscan, zoom, keep) = if (bars != null && shaped(draw)) Triple(0.0, 0.0, true) else when (draw) {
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
                v.mpv.setPropertyDouble("video-scale-x", scale.scaleX.toDouble())
                v.mpv.setPropertyDouble("video-scale-y", scale.scaleY.toDouble())
            }.isSuccess
            // Needing the film's shape and not knowing it yet: asked again on a later frame.
            if (ok && (!shaped(mode) || video != null)) mpvApplied = key
            val plain = draw == AspectMode.ORIGINAL || hidden && shaped(draw) && abs(scale.scaleX - 1f) < 0.01f && abs(scale.scaleY - 1f) < 0.01f
            if (ok && (draw != mpvDrawn || plain != mpvPlain)) { mpvDrawn = draw; mpvPlain = plain; mpvDrawnAt = now }
            val changes = scaled(mode).let { abs(it.scaleX - 1f) > 0.01f || abs(it.scaleY - 1f) > 0.01f }
            tell(mode, changes, if (video == null) null else own, if (own == null || video == null) null else different(::scaled))
            said = "${modeName(mode)} · öteki oynatıcı${if (ok) "" else " · uygulanamadı"}" + bars(own)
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
