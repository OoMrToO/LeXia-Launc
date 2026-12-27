package tv.lexia.launcher

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.view.KeyEvent

/**
 * Fragman sesi "Ses tuşuyla" on the screensaver (home screen's and any page's): the volume keys
 * bring the trailer's own sound in and take it away without touching the TV's volume. A silent
 * trailer: up brings its sound in (the TV's volume stays). A trailer heard: down takes its sound
 * away (the TV's volume stays). Otherwise the keys change the TV's volume as always. Mute is the TV's alone: the
 * subtitles come with it ([TvSilence]) and the trailer is heard again with the TV. Nor is a key taken from a silent TV.
 */
internal class SaverSoundKeys(private val silent: () -> Boolean = { TvSilence.off }) {
    /** Turned up once: the next trailers of this screensaver come with sound too. */
    var heard = false
        private set

    fun reset() { heard = false }

    /** The key whose press was the trailer's: its repeats and its letting go are not the TV's. */
    private var eaten = -1

    /** True when the key was the trailer's (the TV's volume must not change). */
    fun onKey(event: KeyEvent, trailer: HeroTrailer?): Boolean {
        val code = event.keyCode
        if (code != KeyEvent.KEYCODE_VOLUME_UP && code != KeyEvent.KEYCODE_VOLUME_DOWN && code != KeyEvent.KEYCODE_VOLUME_MUTE) return false
        if (event.action == KeyEvent.ACTION_UP) {
            if (code != eaten) return false
            eaten = -1
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return false
        if (event.repeatCount > 0) return code == eaten
        eaten = -1
        val t = trailer ?: return false
        when (code) {
            KeyEvent.KEYCODE_VOLUME_UP -> if (t.soundReady && !t.heard) {
                heard = true
                t.setHeard(true)
                // The TV itself is silent: the key is its own too, or nothing would be heard.
                if (silent()) return false
                eaten = code
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (t.heard && !silent()) {
                heard = false
                t.setHeard(false)
                eaten = code
                return true
            }
        }
        return false
    }

    private var receiver: BroadcastReceiver? = null

    /**
     * For TVs that keep the volume keys to themselves (the page never sees them): the TV's own
     * volume moving is taken as the key. Up brings a silent trailer's sound in, down takes it away;
     * the TV's volume changes as it did. [trailer] is asked each time (null: none playing).
     */
    fun watch(context: Context, on: () -> Boolean, trailer: () -> HeroTrailer?) {
        if (receiver != null) return
        val r = object : BroadcastReceiver() {
            override fun onReceive(c: Context, i: Intent) {
                if (i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", -1) != android.media.AudioManager.STREAM_MUSIC) return
                val now = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_VALUE", -1)
                val before = i.getIntExtra("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", -1)
                if (now < 0 || before < 0 || now == before || !on()) return
                val t = trailer() ?: return
                if (now > before && t.soundReady && !t.heard) {
                    heard = true
                    t.setHeard(true)
                } else if (now < before && t.heard && !(now == 0 && before > 1)) {
                    // (Down to nothing at once is the mute key, not a step.)
                    heard = false
                    t.setHeard(false)
                }
            }
        }
        receiver = r
        try {
            val f = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
            if (android.os.Build.VERSION.SDK_INT >= 33) context.registerReceiver(r, f, Context.RECEIVER_EXPORTED) else context.registerReceiver(r, f)
        } catch (_: Exception) {
            receiver = null
        }
    }

    fun unwatch(context: Context) {
        val r = receiver ?: return
        receiver = null
        try { context.unregisterReceiver(r) } catch (_: Exception) {}
    }
}
