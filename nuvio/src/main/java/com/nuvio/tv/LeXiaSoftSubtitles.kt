// LeXia's own (not Nuvio code): soft subtitles in the player.
package com.nuvio.tv

import android.view.View
import android.view.ViewGroup
import android.view.ViewTreeObserver
import androidx.media3.common.text.Cue
import androidx.media3.ui.SubtitleView
import java.lang.reflect.Field

/**
 * Yumuşak altyazı (cila, 10 Aralık, kullanıcı seçti): a subtitle line does not snap on and off; it
 * comes up in 0,15 s and, when its time is over, fades out as softly. A line followed at once by
 * the next one changes in place (a fade there would make reading harder).
 *
 * The player puts lines on its subtitle view from several places (the film's own subtitles, an
 * add-on's, restyled ones), so what the view shows is watched instead: before each frame is drawn,
 * the lines its drawing layer holds are compared with the last ones. Reading that layer's list
 * needs its field; if it is not there (another Media3), nothing is done and subtitles stay as before.
 */
internal class LeXiaSoftSubtitles {
    private var view: SubtitleView? = null
    private var observer: ViewTreeObserver? = null
    private var field: Field? = null
    private var fieldOf: Class<*>? = null
    private var lastKey = ""
    private var lastCues: List<Cue> = emptyList()
    private var holding = false
    private var heldKey = ""

    private val listener = ViewTreeObserver.OnPreDrawListener { check(); true }

    /** Finds the player's subtitle view under [root] and follows it; again when the player makes a new one. */
    fun follow(root: View) {
        val found = find(root)
        if (found === view) return
        stop()
        view = found ?: return
        lastKey = ""
        holding = false
        observer = found.viewTreeObserver.also { if (it.isAlive) it.addOnPreDrawListener(listener) }
    }

    fun stop() {
        observer?.takeIf { it.isAlive }?.removeOnPreDrawListener(listener)
        observer = null
        view?.let { it.animate().cancel(); it.alpha = 1f }
        view = null
    }

    private fun check() {
        val sv = view ?: return
        val cues = current(sv) ?: return
        val key = keyOf(cues)
        if (holding) {
            if (key == heldKey) return
            // Something new came while the old line was fading: it is shown at once.
            holding = false
            sv.animate().cancel()
            if (key.isEmpty()) { sv.alpha = 1f; lastKey = ""; lastCues = emptyList(); return }
            sv.alpha = 0f
            sv.animate().alpha(1f).setDuration(FADE_IN_MS).start()
            lastKey = key
            lastCues = ArrayList(cues)
            return
        }
        if (key == lastKey) return
        when {
            lastKey.isEmpty() -> {
                // A line comes after a silence: up softly.
                sv.animate().cancel()
                sv.alpha = 0f
                sv.animate().alpha(1f).setDuration(FADE_IN_MS).start()
            }
            key.isEmpty() -> {
                // The line's time is over: it stays a moment and fades out.
                val old = lastCues
                holding = true
                heldKey = lastKey
                sv.setCues(old)
                sv.animate().cancel()
                sv.animate().alpha(0f).setDuration(FADE_OUT_MS).withEndAction {
                    if (!holding || view !== sv) return@withEndAction
                    holding = false
                    lastKey = ""
                    lastCues = emptyList()
                    sv.setCues(emptyList())
                    sv.alpha = 1f
                }.start()
                return
            }
        }
        lastKey = key
        lastCues = if (cues.isEmpty()) emptyList() else ArrayList(cues)
    }

    /** The lines the subtitle view's drawing layer holds now; null when they cannot be read. */
    @Suppress("UNCHECKED_CAST")
    private fun current(sv: SubtitleView): List<Cue>? {
        val out = sv.getChildAt(0) ?: return emptyList()
        return try {
            if (fieldOf !== out.javaClass) {
                fieldOf = out.javaClass
                field = out.javaClass.declaredFields.firstOrNull { it.name == "cues" && List::class.java.isAssignableFrom(it.type) }
                    ?.apply { isAccessible = true }
            }
            val f = field ?: return null
            (f.get(out) as? List<Cue>) ?: emptyList()
        } catch (_: Exception) {
            null
        }
    }

    private fun keyOf(cues: List<Cue>): String =
        if (cues.isEmpty()) "" else cues.joinToString("\u0001") { "${it.text}|${it.bitmap?.let { b -> System.identityHashCode(b) } ?: 0}" }

    private fun find(v: View): SubtitleView? {
        if (v is SubtitleView) return v
        if (v is ViewGroup) for (i in 0 until v.childCount) find(v.getChildAt(i))?.let { return it }
        return null
    }

    private companion object {
        const val FADE_IN_MS = 150L
        const val FADE_OUT_MS = 180L
    }
}
