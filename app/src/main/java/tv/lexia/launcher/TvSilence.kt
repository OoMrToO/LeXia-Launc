package tv.lexia.launcher

import android.content.Context
import android.os.Looper
import com.nuvio.tv.LeXiaSilence
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Whether the TV's sound is off, for every trailer (kullanıcı, 27 Aralık: on the screensaver the remote's mute key
 * brought no subtitles): one ear for all, as the film player's own ([LeXiaSilence]). The TV is listened to only while a
 * trailer's lines are followed, and a little longer, so it is not begun anew with each trailer. Main thread only.
 */
internal object TvSilence {
    private const val LINGER_MS = 60_000L
    private val scope = MainScope()
    private var silence: LeXiaSilence? = null
    private var app: Context? = null
    private var hearing: Job? = null
    private var going: Job? = null
    private val ears = LinkedHashSet<(Boolean) -> Unit>()

    /** The TV's sound is off now. */
    var off = false
        private set

    fun follow(ctx: Context, ear: (Boolean) -> Unit) {
        if (Looper.myLooper() != Looper.getMainLooper()) return
        going?.cancel()
        going = null
        val here = ctx.applicationContext
        if (app !== here) {
            hearing?.cancel()
            hearing = null
            silence?.unwatch()
            silence = null
            ears.clear()
            off = false
            app = here
        }
        ears += ear
        if (hearing == null) {
            val s = silence ?: LeXiaSilence(here, scope).also { silence = it }
            s.watch()
            hearing = scope.launch { s.now.collect { v -> off = v; ears.toList().forEach { it(v) } } }
        }
        ear(off)
    }

    fun unfollow(ear: (Boolean) -> Unit) {
        if (!ears.remove(ear) || ears.isNotEmpty()) return
        going?.cancel()
        going = scope.launch {
            delay(LINGER_MS)
            hearing?.cancel()
            hearing = null
            silence?.unwatch()
        }
    }

    /** Every key of LeXia's pages, before the page and the TV get it. */
    fun key(event: android.view.KeyEvent) {
        if (hearing != null) silence?.key(event)
    }
}
