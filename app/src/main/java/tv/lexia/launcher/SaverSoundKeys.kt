package tv.lexia.launcher

import android.view.KeyEvent

/**
 * Fragman sesi "Ses tuşuyla" on the screensaver (home screen's and any page's): the volume keys
 * bring the trailer's own sound in and take it away without touching the TV's volume. A silent
 * trailer: up brings its sound in (the TV's volume stays). A trailer heard: down takes its sound
 * away (the TV's volume stays). Otherwise the keys change the TV's volume as always; mute too.
 */
internal class SaverSoundKeys {
    /** Turned up once: the next trailers of this screensaver come with sound too. */
    var heard = false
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
                eaten = code
                return true
            }
            KeyEvent.KEYCODE_VOLUME_DOWN -> if (t.heard) {
                heard = false
                t.setHeard(false)
                eaten = code
                return true
            }
            // Mute is the TV's; the trailer is quiet with it.
            KeyEvent.KEYCODE_VOLUME_MUTE -> if (t.heard) {
                heard = false
                t.setHeard(false)
            }
        }
        return false
    }
}
