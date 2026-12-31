package tv.lexia.launcher

import android.app.Activity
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
    /** On a list the remote rests this long on a film before its logo is asked for. */
    const val REST_MS = 160L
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

    /**
     * Where a film's logo stands (25 Aralık): at most [wide] × [tall], each about [weight] in area, so that a long one is not
     * a thread beside a square one (HomeLook.logoSize); [air] stays clear under it. In the design's own points.
     */
    enum class Place(val wide: Int, val tall: Int, val weight: Int, val air: Int) {
        /** The film's own opening. */
        OPENING(780, 250, 138_000, 14),
        /** The one film a page is about: the film of the day, the film's page, a duel won. */
        PAGE(780, 210, 122_000, 14),
        /** Over a list, with the remote: the rows of the home screen, Kütüphanem, Hafta sonu. */
        LIST(740, 164, 82_000, 10),
        /** Where there is room for one line of letters more or less. */
        LINE(640, 124, 47_000, 10),
        /** One line beside a page's rows: Arama, Afiş duvarı. */
        SLIM(480, 84, 26_000, 0),
        /** In the poster that opened: a square one had come out a stamp beside the long ones (31 Aralık). */
        OPENED(480, 118, 27_000, 0),
        /** On a card of its own picture: the bell's. */
        CARD(330, 92, 20_000, 4);

        /** The width it is asked for: one of two, so that every page finds the same picture in memory. */
        val asked: Int get() = if (wide > 500) 780 else 500
    }

    /**
     * [p]'s logo in [logo], in place of its name [title]; the name when it has none or it does not come. [after]: only once
     * the remote has rested on it so long (none is fetched for a film passed over). [on]: the page still tells of [p].
     * [done]: one or the other stands there now.
     */
    fun of(a: Activity, ui: Ui, p: Pick, title: View, logo: ImageView, place: Place, after: Long = 0L, on: () -> Boolean = { true }, done: () -> Unit = {}) {
        (logo.getTag(R.id.lexia_logo_ask) as? Runnable)?.let(logo::removeCallbacks)
        // The last film's, still on its way, is not wanted any more.
        logo.tag = null
        if (p.logo.isEmpty()) {
            logo.setImageDrawable(null)
            name(title, logo)
            return done()
        }
        val size = Img.logoSize(p.logo, ui.u(place.asked))
        wait(title, logo)
        val ask = Runnable {
            if (on()) Img.load(a, size, p.logo, ui.u(place.asked), logo, opaque = false, logo = true, urgent = true) { ok ->
                if (!on()) return@load
                val b = if (ok) Img.bitmapOf(logo) else null
                if (b == null) name(title, logo)
                else {
                    HomeLook.logo(logo, b, ui, place)
                    came(title, logo)
                }
                done()
            }
        }
        logo.setTag(R.id.lexia_logo_ask, ask)
        if (after <= 0 || Img.cached("https://image.tmdb.org/t/p/$size${p.logo}", ui.u(place.asked)) != null) ask.run() else logo.postDelayed(ask, after)
    }
}
