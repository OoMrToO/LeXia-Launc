package tv.lexia.launcher

import android.os.SystemClock
import android.view.View
import android.widget.ImageView

/**
 * A film's logo or its name in letters, never one and then the other in a blink: the name keeps its
 * place unseen while the logo is on its way ([wait]), at most [WAIT_MS]; then the logo comes softly
 * ([came]), or the name shows ([name]). Main thread only.
 */
internal object LogoName {
    /** How long a logo is waited for before the name is written instead. */
    const val WAIT_MS = 600L
    /** A logo that was ready in memory or on disk is simply there, without a fade. */
    private const val INSTANT_MS = 60L

    private class Late(val title: View, val logo: View) : Runnable {
        val since = SystemClock.uptimeMillis()
        override fun run() = name(title, logo)
    }

    private fun forget(title: View): Late? {
        val late = title.getTag(R.id.lexia_logo_wait) as? Late ?: return null
        title.removeCallbacks(late)
        title.setTag(R.id.lexia_logo_wait, null)
        return late
    }

    /** The logo is asked for now. */
    fun wait(title: View, logo: View) {
        forget(title)
        logo.visibility = View.GONE
        title.visibility = View.INVISIBLE
        val late = Late(title, logo)
        title.setTag(R.id.lexia_logo_wait, late)
        title.postDelayed(late, WAIT_MS)
    }

    /** The logo is in its view. */
    fun came(title: View, logo: ImageView) {
        val late = forget(title)
        title.visibility = View.GONE
        logo.visibility = View.VISIBLE
        // Still rising into place with the page's lines (alpha below 1): that is its way in.
        val ready = late != null && SystemClock.uptimeMillis() - late.since < INSTANT_MS
        if (Fx.lite || ready || logo.alpha < 1f) return
        logo.alpha = 0f
        logo.animate().alpha(1f).setStartDelay(0).setDuration(D.MED).start()
    }

    /** No logo: the name. */
    fun name(title: View, logo: View) {
        forget(title)
        logo.visibility = View.GONE
        title.visibility = View.VISIBLE
    }
}
