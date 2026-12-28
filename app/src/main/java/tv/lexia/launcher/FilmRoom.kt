package tv.lexia.launcher

import android.app.Activity
import android.os.Handler
import android.os.Looper

/**
 * A film on the screen: the pictures kept for the pages behind it are given back. Android does not ask for them, since
 * LeXia is in front, and they stood in memory beside the film until the TV ran out of it and closed LeXia (TV photo,
 * 28 Aralık: "Bellek yetmedi, 378 MB"). What a page behind still shows stays with it; the rest comes from the TV's own
 * disk again on the way back.
 */
internal object FilmRoom {
    /** Once the film's opening is over: nothing is let go while the page slides in, or for a source that does not open. */
    const val AFTER_MS = 4_000L
    private val handler = Handler(Looper.getMainLooper())

    fun opened(a: Activity) {
        handler.removeCallbacksAndMessages(null)
        val page = java.lang.ref.WeakReference(a)
        handler.postDelayed({
            val p = page.get() ?: return@postDelayed
            if (!p.isFinishing && !p.isDestroyed && Guard.page == p.javaClass.simpleName) Perf.trimTo(0f)
        }, AFTER_MS)
    }
}
