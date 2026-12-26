package com.nuvio.tv

import android.content.Context
import android.os.Handler
import android.os.Looper
import androidx.annotation.OptIn
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.media3.common.util.UnstableApi
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.ui.screens.player.LeXiaPanels
import com.nuvio.tv.ui.screens.player.PlayerEvent
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController
import com.nuvio.tv.ui.screens.player.applyCenterMixLevel
import com.nuvio.tv.ui.screens.player.reinitializeCurrentStream
import com.nuvio.tv.ui.screens.player.releasePlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

/**
 * The settings of Ayarlar › SİNEMA SESİ while a film plays (25 Aralık, the owner: "ayarlara gitmek
 * zorunda kalmasak"): the player's "Ses ayarları" changes them here. Each is heard at once with the
 * film going on, and is the same setting Ayarlar shows, so the next films have it too.
 *
 * The work on the sound changes hands inside the sound's own way to the speaker ([refresh]). The
 * player's way of telling it (its tracks chosen anew) seeks to where the film is, and the film stops
 * to load. Only a film whose sound went to the TV untouched (5.1, Dolby) has to be taken up again at
 * the same place, once: nothing can work on that sound until it is decoded here ([LeXiaSoundPath]).
 */
@OptIn(UnstableApi::class)
object LeXiaSoundNow {
    /** The app's own settings file and its two switches in it (`Prefs`). */
    private const val FILE = "launcher"
    private const val SPEAKER = "playSpeakerMode"
    private const val CHARACTER = "playSoundCharacter"

    var speaker by mutableStateOf(false)
        private set
    var character by mutableStateOf(false)
        private set
    /** "Diyalog netleştirme": 0, 3 or 6 dB. */
    var dialogue by mutableIntStateOf(0)
        private set
    /** Where films are heard, and whether the viewer said so ([LeXiaSoundPath.saysSpeaker]). */
    var place by mutableStateOf(LeXiaSoundPath.Place.SPEAKERS)
        private set
    var saysSpeaker by mutableStateOf(false)
        private set
    /** "Farkı dinle": the film is heard as it was mixed, the settings stay as they are. */
    var plain by mutableStateOf(false)
        private set
    /** The character of the film playing ("wide", "dialogue" or "": as mixed), whether the setting is on or not. */
    var film = ""
        private set

    private val player get() = LeXiaPanels.player
    /** How often a setting was changed here: what was read before a change does not undo it. */
    private var changes = 0
    /** The film's address its sound was taken up again for: never twice for one. */
    private var again: String? = null

    /** The files are written one after another, never on the screen's thread. */
    private val files = Executors.newSingleThreadExecutor { Thread(it, "lexia-sound").apply { isDaemon = true } }
    private val screen = Handler(Looper.getMainLooper())

    private fun switches(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** A film begins; [own]: its character ([LeXiaPlayerActivity.EXTRA_SOUND]). */
    fun begin(context: Context, own: String?) {
        film = own?.takeIf { it == "wide" || it == "dialogue" }.orEmpty()
        val s = switches(context)
        speaker = s.getBoolean(SPEAKER, false)
        character = s.getBoolean(CHARACTER, false)
        dialogue = step(LeXiaSoundPath.dialogueDb)
        LeXiaSoundCharacter.mode = if (character) film else ""
        LeXiaSoundCharacter.louderDb = 0
        LeXiaSoundCharacter.asMixed = false
        plain = false
        place = LeXiaSoundPath.place
        again = null
    }

    /** As Ayarlar has them: 0, 3 or 6. */
    private fun step(db: Int) = if (db >= 6) 6 else if (db >= 3) 3 else 0

    /** What was written elsewhere since. Reads a file: never on the screen's thread. */
    fun read(context: Context) {
        val before = changes
        val db = step(LeXiaNuvio.dialogueBoost(context.applicationContext))
        val says = LeXiaSoundPath.saysSpeaker(context)
        screen.post { if (changes == before) { dialogue = db; saysSpeaker = says; place = LeXiaSoundPath.place } }
    }

    /** "Sinema sesi": the three below it together; true all on, false none, null some of them. */
    val cinema: Boolean? get() = when {
        speaker && character && dialogue > 0 -> true
        !speaker && !character && dialogue == 0 -> false
        else -> null
    }

    fun cinema(context: Context, on: Boolean) = change(context, on, on, if (on) dialogue.coerceAtLeast(3) else 0)
    fun speaker(context: Context, on: Boolean) = change(context, on, character, dialogue)
    fun character(context: Context, on: Boolean) = change(context, speaker, on, dialogue)
    fun dialogue(context: Context, db: Int) = change(context, speaker, character, db)

    /** "Ses çıkışı": the TV's own speakers whatever the TV tells ([on]), or as it tells. */
    fun speakerOut(context: Context, on: Boolean) {
        if (on == saysSpeaker) return
        saysSpeaker = on
        changes++
        plain(false)
        save(context) { app -> LeXiaSoundPath.saySpeaker(app, on) }
    }

    /** "Farkı dinle", for a moment: at once, both ways, and never kept. */
    fun plain(on: Boolean) {
        if (on == plain) return
        plain = on
        LeXiaSoundCharacter.asMixed = on
        player?.applyCenterMixLevel(if (on) 0 else LeXiaSoundPath.centreDb)
    }

    /** Something here is on for the film playing. */
    fun any(night: NightMode, louder: Int): Boolean =
        speaker || (character && film.isNotEmpty()) || dialogue > 0 || night != NightMode.OFF || louder > 0

    private fun change(context: Context, toSpeaker: Boolean, toCharacter: Boolean, toDialogue: Int) {
        if (toSpeaker == speaker && toCharacter == character && toDialogue == dialogue) return
        val db = toDialogue.takeIf { it != dialogue }
        speaker = toSpeaker; character = toCharacter; dialogue = toDialogue
        changes++
        plain(false)
        switches(context).edit().putBoolean(SPEAKER, toSpeaker).putBoolean(CHARACTER, toCharacter).apply()
        save(context) { app -> if (db != null) LeXiaNuvio.setDialogueBoost(app, db) }
    }

    fun night(context: Context, mode: NightMode, onEvent: (PlayerEvent) -> Unit) {
        val c = player
        plain(false)
        val turns = c != null && c.nightModeAudioProcessor.isNightModeEnabled() != (mode != NightMode.OFF)
        c?.nightModeAudioProcessor?.setMode(mode)
        // The player finds it done already and does not choose its tracks anew.
        onEvent(PlayerEvent.OnSetNightMode(mode))
        if (turns) save(context) { app -> LeXiaNuvio.setNightMode(app, mode.settingValue) }
    }

    fun louder(context: Context, db: Int, onEvent: (PlayerEvent) -> Unit) {
        val c = player
        plain(false)
        val was = c?.gainAudioProcessor?.isGainEnabled()
        LeXiaSoundCharacter.louderDb = db
        c?.gainAudioProcessor?.setGainDb(db)
        onEvent(PlayerEvent.OnSetAudioAmplificationDb(db))
        if (c != null && was != c.gainAudioProcessor.isGainEnabled()) save(context) { }
    }

    /** [write] and the sound's way fitted to it, then heard. */
    private fun save(context: Context, write: (Context) -> Unit) {
        val app = context.applicationContext
        val loud = (player?._uiState?.value?.audioAmplificationDb ?: 0) > 0
        files.execute {
            val own = runCatching { write(app); LeXiaSoundPath.fit(app, character, speaker, loud) }.getOrDefault(LeXiaSoundPath.Fitted.AS_IT_WAS)
            screen.post { hear(own) }
        }
    }

    private fun hear(own: LeXiaSoundPath.Fitted) {
        LeXiaSoundCharacter.mode = if (character) film else ""
        place = LeXiaSoundPath.place
        val c = player ?: return
        c.applyCenterMixLevel(if (plain) 0 else LeXiaSoundPath.centreDb)
        refresh(c)
        if (untouched(c, own)) takeUpAgain(c)
    }

    /** What works on the sound is counted anew at the next piece of it: no seek, nothing lost. */
    private fun refresh(c: PlayerRuntimeController) {
        val exo = c._exoPlayer ?: return
        val sink = c.playbackSpeedAwareAudioSink ?: return
        val skips = exo.skipSilenceEnabled
        Handler(exo.playbackLooper).post { runCatching { sink.setSkipSilenceEnabled(skips) } }
    }

    /** The sound should be worked on here, but this film's goes past it to the TV as it is. */
    private fun untouched(c: PlayerRuntimeController, own: LeXiaSoundPath.Fitted): Boolean {
        if (own == LeXiaSoundPath.Fitted.AS_IT_WAS || c._exoPlayer == null || again == c.currentStreamUrl) return false
        val st = c._uiState.value
        val sound = st.audioTracks.getOrNull(st.selectedAudioTrackIndex) ?: return false
        if ((sound.channelCount ?: 2) > 2) return c.ffmpegAudioRenderer?.isCenterMixActive() != true
        return own == LeXiaSoundPath.Fitted.TAKEN_NOW && DOLBY.any { sound.codec.orEmpty().contains(it, ignoreCase = true) }
    }

    private val DOLBY = listOf("ac-3", "ac3", "ac-4", "dolby", "dts", "truehd", "atmos")

    /** The film goes on where it is, its picture away for a moment and nothing else over it: the viewer is in the panel. */
    private fun takeUpAgain(c: PlayerRuntimeController) {
        val exo = c._exoPlayer ?: return
        again = c.currentStreamUrl
        c.scope.launch {
            // The player has seen the new way of the sound: it puts its loading page back with every setting it sees.
            withTimeoutOrNull(1_000) { while (c.currentPlayerSettingsForReport.decoderPriority != 2) delay(20) }
            if (c._exoPlayer !== exo) return@launch
            val covers = c._uiState.value.loadingOverlayEnabled
            val at = exo.currentPosition.coerceAtLeast(0L)
            val paused = c.userPausedManually
            c._uiState.update { it.copy(loadingOverlayEnabled = false) }
            c.releasePlayer(flushPlaybackState = false)
            if (at > 0L) c._uiState.update { it.copy(pendingSeekPosition = at) }
            c.reinitializeCurrentStream(startPaused = paused)
            try {
                withTimeoutOrNull(20_000) { c._uiState.first { c._exoPlayer.let { p -> p != null && p !== exo } && !it.isBuffering || it.error != null } }
            } finally {
                c._uiState.update { it.copy(loadingOverlayEnabled = covers) }
            }
        }
    }
}
