package tv.lexia.launcher

import android.graphics.Color
import android.graphics.Paint
import android.text.Spannable
import android.text.SpannableString
import android.text.TextPaint
import android.text.style.CharacterStyle
import android.text.style.UpdateAppearance
import android.view.View
import androidx.media3.common.text.Cue
import androidx.media3.ui.CaptionStyleCompat
import androidx.media3.ui.SubtitleView

/**
 * How a trailer's subtitles look, wherever one plays (trailer page, home screen, screensaver): white, with a thin dark
 * edge and a soft shadow round it, so that they are read over snow as over a night (26 Aralık: the shadow alone, thrown
 * to one side, left them lost on a bright picture); the same size everywhere. They come and go softly.
 */
internal object TrailerCaptions {
    private const val IN_MS = 150L
    private const val OUT_MS = 180L

    fun style(v: SubtitleView, ui: Ui) {
        // The lines are LeXia's own ([TrailerWords]); what they carry is [Soft].
        v.setApplyEmbeddedStyles(true)
        v.setApplyEmbeddedFontSizes(false)
        v.setStyle(
            CaptionStyleCompat(
                Color.WHITE, Color.TRANSPARENT, Color.TRANSPARENT,
                CaptionStyleCompat.EDGE_TYPE_OUTLINE, Color.argb(200, 0, 0, 0), ui.font(600)
            )
        )
        v.setFractionalTextSize(SubtitleView.DEFAULT_TEXT_SIZE_FRACTION * 0.8f)
        v.tag = false
    }

    /** [cues] in [v], up softly after a silence and away as softly; a line right after another takes its place at once. */
    fun show(v: SubtitleView, cues: List<Cue>, ui: Ui) {
        val lines = v.getChildAt(0)
        val before = v.tag == true
        v.tag = cues.isNotEmpty()
        val still = lines == null || Fx.lite || !v.isShown
        if (cues.isEmpty()) {
            // Already on its way out, or nothing there.
            if (!before && !still) return
            lines?.animate()?.cancel()
            if (still) { v.setCues(null); lines?.alpha = 1f; return }
            lines.animate().alpha(0f).setDuration(OUT_MS).withEndAction { v.setCues(null); lines.alpha = 1f }.start()
            return
        }
        lines?.animate()?.cancel()
        v.setCues(cues.map { c -> c.text?.let { c.buildUpon().setText(soft(it, ui)).build() } ?: c })
        if (still || before) lines?.alpha = 1f
        else {
            lines.alpha = 0f
            lines.animate().alpha(1f).setDuration(IN_MS).start()
        }
    }

    private fun soft(text: CharSequence, ui: Ui) = SpannableString(text).apply {
        setSpan(Soft(ui.uf(11), ui.uf(2)), 0, length, Spannable.SPAN_INCLUSIVE_INCLUSIVE)
    }

    /** The shadow round the edge; under the edge only, it would be drawn twice with the letters. */
    private class Soft(private val round: Float, private val down: Float) : CharacterStyle(), UpdateAppearance {
        override fun updateDrawState(p: TextPaint) {
            if (p.style == Paint.Style.FILL_AND_STROKE) p.setShadowLayer(round, 0f, down, Color.argb(190, 0, 0, 0))
        }
    }

    /**
     * [foot] px over the screen's foot; over the words the trailer's own picture has there, [lift] of its height
     * ([TrailerPrompter.lift]).
     */
    fun place(v: SubtitleView, foot: Float, lift: Float) {
        val h = (v.parent as? View)?.height ?: return
        if (h > 0) v.setBottomPaddingFraction(maxOf(lift, foot / h))
    }
}
