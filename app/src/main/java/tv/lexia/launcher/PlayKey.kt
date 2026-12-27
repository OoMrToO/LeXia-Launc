package tv.lexia.launcher

import android.content.Context
import android.media.AudioManager
import android.view.KeyEvent

/** The remote's play key (▶, ⏯) where nothing plays yet: it means "İzle" (27 Aralık). */
internal object PlayKey {
    /** [e] is it and is LeXia's: with another app's music on behind, the key is that music's ([own]: LeXia's trailer is what is heard). */
    fun mine(ctx: Context, e: KeyEvent, own: Boolean): Boolean {
        if (e.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY && e.keyCode != KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE) return false
        return own || ctx.getSystemService(AudioManager::class.java)?.isMusicActive != true
    }

    fun pressed(e: KeyEvent) = e.action == KeyEvent.ACTION_DOWN && e.repeatCount == 0
}
