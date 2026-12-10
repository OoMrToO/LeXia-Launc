package tv.lexia.launcher

import android.app.Activity
import android.view.View
import android.view.ViewTreeObserver

/**
 * Kumanda boşta kalmasın (10 Aralık, TV: a finished film left "Yarım kalanlar", its card went with
 * the remote on it, and nothing on the screen could be chosen any more). When the focused view is
 * taken off the screen (a row rebuilt, a card removed, a panel closed under it), Android hands the
 * focus to whatever comes first in the window, often a hidden edge. Here, on every LeXia page, the
 * focus goes instead to the shown view nearest to where it was. A page that moves the focus itself
 * meanwhile is left alone.
 */
internal object FocusGuard {

    fun install(a: Activity) {
        if (a.javaClass.name.startsWith("com.nuvio")) return
        val root = a.window?.decorView ?: return
        if (root.getTag(R.id.focus_guard) != null) return
        root.setTag(R.id.focus_guard, true)
        val at = IntArray(2)
        // Where the focus last was (its centre on the screen), kept before its view goes.
        var lastX = -1
        var lastY = -1
        root.viewTreeObserver.addOnGlobalFocusChangeListener(ViewTreeObserver.OnGlobalFocusChangeListener { old, new ->
            val lost = old != null && (!old.isAttachedToWindow || !old.isShown)
            if (!lost || lastX < 0 || a.isFinishing) {
                new?.let { centre(it, at); lastX = at[0]; lastY = at[1] }
                return@OnGlobalFocusChangeListener
            }
            val fromX = lastX
            val fromY = lastY
            root.post {
                // Moved on by the page itself since: nothing to mend.
                if (a.isFinishing || a.currentFocus !== new) return@post
                val best = nearest(root, fromX, fromY, at) ?: return@post
                if (best !== new) best.requestFocus()
            }
        })
    }

    private fun centre(v: View, at: IntArray) {
        v.getLocationOnScreen(at)
        at[0] += v.width / 2
        at[1] += v.height / 2
    }

    private fun nearest(root: View, x: Int, y: Int, at: IntArray): View? {
        var best: View? = null
        var bestD = Long.MAX_VALUE
        for (v in root.getFocusables(View.FOCUS_FORWARD)) {
            if (!v.isShown || v.width == 0 || v.height == 0 || v.alpha < 0.05f) continue
            centre(v, at)
            val dx = (at[0] - x).toLong()
            val dy = (at[1] - y).toLong()
            // Rows lie across the screen: a card in the same row is nearer than one above or below.
            val d = dx * dx + 4 * dy * dy
            if (d < bestD) { bestD = d; best = v }
        }
        return best
    }
}
