package tv.lexia.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.view.KeyEvent

/**
 * The headphones (or the speaker) the sound went to are gone: Android sends it to the TV's own speakers. The film stops
 * by itself; a trailer went on aloud in the middle of the night (27 Aralık). The trailer page pauses; the trailers behind
 * the pages and in the screensaver go on without sound, the next ones too, until a key says somebody is there. Main thread.
 */
internal object Unplugged {
    /** Trailers that start by themselves have no sound now. */
    var quiet = false
        private set
    private val ears = LinkedHashSet<() -> Unit>()

    fun init(app: Context) {
        try {
            val f = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            val r = object : BroadcastReceiver() {
                override fun onReceive(c: Context, i: Intent) = gone()
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) app.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(r, f)
        } catch (_: Throwable) {
        }
    }

    fun follow(ear: () -> Unit) { ears += ear }
    fun unfollow(ear: () -> Unit) { ears -= ear }

    internal fun gone() {
        quiet = true
        ears.toList().forEach { it() }
    }

    /** Every key on LeXia's pages ([Sound]). */
    fun key(e: KeyEvent) {
        if (quiet && e.action == KeyEvent.ACTION_DOWN) quiet = false
    }
}
