package com.nuvio.tv

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.os.Build
import com.nuvio.tv.ui.screens.player.LeXiaPanels
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.PlayerUiState
import com.nuvio.tv.ui.screens.player.SubtitlePin
import com.nuvio.tv.ui.screens.player.canAttachAddonSubtitleViaSidecar
import com.nuvio.tv.ui.screens.player.disableSubtitles
import com.nuvio.tv.ui.screens.player.isTurkish
import com.nuvio.tv.ui.screens.player.lexiaSubtitleNow
import com.nuvio.tv.ui.screens.player.selectAddonSubtitle
import com.nuvio.tv.ui.screens.player.selectSubtitleTrack
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The TV's sound turned off while a film plays: its Türkçe subtitle comes by itself, and goes with the sound's
 * return (26 Aralık, the owner's wish). Not a choice of the viewer's: nothing of it is kept for the next time,
 * and a subtitle that is on already, or one chosen meanwhile, is left alone.
 */
internal class LeXiaMuteSubtitle(private val c: PlayerRuntimeController, private val forced: Regex) {
    /** What was put on here, as [lexiaSubtitleNow] calls it; null: nothing. */
    private var given: String? = null
    /** The player has it on by now (its other engine takes a moment). */
    private var seen = false
    /** What was on before: nothing, or the film's own subtitle for its few foreign scenes. */
    private var before = OFF
    private var pin: SubtitlePin? = null
    private var file = ""
    private var times = 0
    /** The viewer chose something in this silence: the rest of it is theirs. */
    private var theirs = false

    fun follow(silent: Boolean, st: PlayerUiState) {
        if (st.currentStreamUrl.orEmpty() != file) {
            // Another file: its subtitles are its own, and nothing of ours is on.
            file = st.currentStreamUrl.orEmpty()
            forget()
        }
        val now = lexiaSubtitleNow(st)
        val ours = given
        if (ours != null) {
            if (now == ours) seen = true
            if (!silent) {
                val back = before
                forget()
                if (now == ours) restore(back)
                return
            }
            if (now == ours || !seen) return
            // Something else is on, or it was taken off.
            if (LeXiaPanels.subtitlePin !== pin) theirs = true
            given = null
            on = false
        }
        if (!silent) { theirs = false; times = 0; return }
        if (theirs || times >= MOST || st.serverSubtitleTracks.isNotEmpty()) return
        val shown = st.subtitleTracks.getOrNull(st.selectedSubtitleTrackIndex)
        if (now != OFF && (st.selectedAddonSubtitle != null || shown == null || !few(shown.isForced, shown.name))) return
        val own = st.subtitleTracks.firstOrNull { isTurkish(it.language) && !few(it.isForced, it.name) }
        // (One that makes the film load again is not worth it.)
        val added = if (own == null) st.addonSubtitles.firstOrNull { isTurkish(it.lang) && c.canAttachAddonSubtitleViaSidecar(it) } else null
        if (own == null && added == null) return
        before = now
        pin = LeXiaPanels.subtitlePin
        seen = false
        times++
        given = if (own != null) "t:${own.index}" else "a:${added!!.id}|${added.url}"
        on = true
        if (own != null) c.selectSubtitleTrack(own.index) else c.selectAddonSubtitle(added!!)
    }

    private fun restore(what: String) {
        val index = what.removePrefix("t:").toIntOrNull()
        if (index != null) c.selectSubtitleTrack(index) else c.disableSubtitles()
    }

    /** Only for the scenes in another language. */
    private fun few(isForced: Boolean, name: String) = isForced || forced.containsMatchIn(name)

    fun forget() {
        given = null
        seen = false
        before = OFF
        pin = null
        times = 0
        theirs = false
        on = false
    }

    companion object {
        private const val OFF = "off"
        /** The player's own choice may come after it and take it off: so often it is put on again in one silence. */
        private const val MOST = 3

        /** A subtitle is on because the TV is silent: the one pinned in the panel waits. */
        var on = false
            private set
    }
}

/** Whether the TV's sound is off: muted, or turned all the way down. */
class LeXiaSilence(context: Context, private val scope: CoroutineScope) {
    private val app = context.applicationContext
    val now = MutableStateFlow(false)
    private var looking: Job? = null
    /** Some TVs say 0 whatever is heard (the volume is the sound system's): 0 counts once there was more. */
    @Volatile private var moves = false

    /** Android itself said once that the sound was off: this TV tells. */
    @Volatile private var tells = false
    /** What the TV said last. */
    private var said = false
    /** Presses of the mute key it has not answered yet. */
    private var presses = 0
    /** A TV that tells nobody (its sound system is muted): the key alone says so. */
    private var assumed = false

    /** Before the TV gets the remote's [event]: mute, and the volume keys (some TVs tell nobody that their volume changed). */
    fun key(event: android.view.KeyEvent) {
        val down = event.action == android.view.KeyEvent.ACTION_DOWN
        when (event.keyCode) {
            android.view.KeyEvent.KEYCODE_VOLUME_MUTE -> if (down && event.repeatCount == 0) presses++
            android.view.KeyEvent.KEYCODE_VOLUME_UP, android.view.KeyEvent.KEYCODE_VOLUME_DOWN -> if (down) { assumed = false; presses = 0 }
            else -> return
        }
        look()
    }

    private val told = object : BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            val of = i.getIntExtra("android.media.EXTRA_VOLUME_STREAM_TYPE", AudioManager.STREAM_MUSIC)
            if (of != AudioManager.STREAM_MUSIC) return
            // Turned off before it was ever asked, as the film began: the TV itself says there was more.
            if (LEVELS.any { i.getIntExtra(it, 0) > 0 }) moves = true
            look()
        }
    }

    fun watch() {
        val f = IntentFilter("android.media.STREAM_MUTE_CHANGED_ACTION").apply { addAction("android.media.VOLUME_CHANGED_ACTION") }
        runCatching { if (Build.VERSION.SDK_INT >= 33) app.registerReceiver(told, f, Context.RECEIVER_EXPORTED) else app.registerReceiver(told, f) }
        look()
    }

    fun unwatch() {
        looking?.cancel()
        assumed = false
        presses = 0
        runCatching { app.unregisterReceiver(told) }
    }

    /** Asks the TV, once its volume has come to rest. */
    fun look() {
        looking?.cancel()
        looking = scope.launch {
            delay(if (presses > 0) KEY_MS else REST_MS)
            val off = withContext(Dispatchers.IO) { off() }
            if (tells) assumed = false
            else if (presses % 2 == 1 && off == said) assumed = !assumed
            presses = 0
            said = off
            now.value = off || assumed
        }
    }

    private fun off(): Boolean = runCatching {
        val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val none = am.getStreamVolume(AudioManager.STREAM_MUSIC) == 0
        if (!none) moves = true
        LeXiaTvVolume.read(app)
        val mute = am.isStreamMute(AudioManager.STREAM_MUSIC)
        if (mute) tells = true
        mute || none && moves
    }.getOrDefault(false)

    private companion object {
        const val REST_MS = 300L
        /** After the mute key: time for the TV to say so itself. */
        const val KEY_MS = 700L
        /** The volume before and now, as the TV tells them with a change. */
        val LEVELS = listOf("android.media.EXTRA_PREV_VOLUME_STREAM_VALUE", "android.media.EXTRA_VOLUME_STREAM_VALUE")
    }
}
