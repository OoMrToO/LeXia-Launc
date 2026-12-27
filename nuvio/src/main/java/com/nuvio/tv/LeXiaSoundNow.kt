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
import com.nuvio.tv.ui.screens.player.applyAudioAmplification
import com.nuvio.tv.ui.screens.player.applyCenterMixLevel
import com.nuvio.tv.ui.screens.player.applyEffectiveAudioDelay
import com.nuvio.tv.ui.screens.player.reinitializeCurrentStream
import com.nuvio.tv.ui.screens.player.releasePlayer
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.Executors

/**
 * The settings of Ayarlar › Ses ve altyazı › SES while a film plays (25 Aralık, the owner: "ayarlara gitmek
 * zorunda kalmasak"): the player's "Ses ayarları" changes them here. Each is heard at once with the
 * film going on, and stays with this film or series; Ayarlar has what the others sound like ([LeXiaTitleLook]).
 *
 * The work on the sound changes hands inside the sound's own way to the speaker ([refresh]). The
 * player's way of telling it (its tracks chosen anew) seeks to where the film is, and the film stops
 * to load. Only a film whose sound went to the TV untouched (5.1, Dolby) has to be taken up again at
 * the same place, once: nothing can work on that sound until it is decoded here ([LeXiaSoundPath]).
 */
@OptIn(UnstableApi::class)
object LeXiaSoundNow {
    /** The app's own settings file and its three switches in it (`Prefs`). */
    private const val FILE = "launcher"
    private const val SPEAKER = "playSpeakerMode"
    private const val CHARACTER = "playSoundCharacter"
    private const val HALL = "playHall"

    var speaker by mutableStateOf(false)
        private set
    var character by mutableStateOf(false)
        private set
    /** "Salon hissi" ([LeXiaHall]). */
    var hall by mutableStateOf(false)
        private set
    /** "Diyalog netleştirme": 0, 3 or 6 dB. */
    var dialogue by mutableIntStateOf(0)
        private set
    /** "Gece sesi" as it was chosen here; null: as the player has it. */
    var night by mutableStateOf<NightMode?>(null)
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
    /** The viewer's own settings, when they are none of [LeXiaSoundStyle.ALL]: trying a style does not lose them. */
    private var mine: LeXiaSoundStyle.Mix? = null
    /** Keeps "Ses gecikmesi" and "Sesi yükselt" with the film or series (address, ms, dB; null: unchanged); set by the page. */
    @Volatile var keep: ((String, Int?, Int?) -> Unit)? = null
    private var lateToKeep: Int? = null
    private var louderToKeep: Int? = null
    private val keeping = Runnable { keepNow() }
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
        hall = s.getBoolean(HALL, speaker && character)
        dialogue = step(LeXiaSoundPath.dialogueDb)
        LeXiaSoundCharacter.mode = if (character) film else ""
        LeXiaSoundCharacter.hall = if (hall) film else ""
        LeXiaSoundCharacter.louderDb = 0
        LeXiaSoundCharacter.asMixed = false
        plain = false
        place = LeXiaSoundPath.place
        again = null
        mine = null
        night = null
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

    private fun mix(night: NightMode) = LeXiaSoundStyle.Mix(speaker, character, hall, dialogue, night.settingValue)

    /** "Ses tarzı" now: one of [LeXiaSoundStyle.ALL], -1 for the viewer's own settings. */
    fun style(night: NightMode): Int = LeXiaSoundStyle.of(mix(night))

    /** The next style ([by] 1) or the one before (-1), round and round; the viewer's own settings are among them. */
    fun style(context: Context, night: NightMode, by: Int) {
        val all = LeXiaSoundStyle.ALL.map { it.mix }
        val now = mix(night)
        if (now !in all) mine = now
        val choices = all + listOfNotNull(mine)
        val to = choices[Math.floorMod(choices.indexOf(now) + by, choices.size)]
        change(context, to.speaker, to.character, to.hall, to.dialogue)
        val mode = NightMode.fromSettingValue(to.night)
        if (mode != night) night(context, mode)
    }

    fun speaker(context: Context, on: Boolean) = change(context, on, character, hall, dialogue)
    fun character(context: Context, on: Boolean) = change(context, speaker, on, hall, dialogue)
    fun hall(context: Context, on: Boolean) = change(context, speaker, character, on, dialogue)
    fun dialogue(context: Context, db: Int) = change(context, speaker, character, hall, db)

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
        plain = on
        LeXiaSoundCharacter.asMixed = on
    }

    /** Something here is on for the film playing. */
    fun any(night: NightMode, louder: Int): Boolean =
        speaker || ((character || hall) && film.isNotEmpty()) || dialogue > 0 || night != NightMode.OFF || louder > 0

    private fun change(context: Context, toSpeaker: Boolean, toCharacter: Boolean, toHall: Boolean, toDialogue: Int) {
        if (toSpeaker == speaker && toCharacter == character && toHall == hall && toDialogue == dialogue) return
        val db = toDialogue.takeIf { it != dialogue }
        speaker = toSpeaker; character = toCharacter; hall = toHall; dialogue = toDialogue
        changes++
        plain(false)
        switches(context).edit().putBoolean(SPEAKER, toSpeaker).putBoolean(CHARACTER, toCharacter).putBoolean(HALL, toHall).apply()
        save(context) { app -> if (db != null) LeXiaNuvio.setDialogueBoost(app, db) }
    }

    /**
     * The player is not told: it hears of it from its settings, once they are written. Told at once, it took the
     * night it still read there, with another setting on its way to the file, for a change back, and chose its
     * tracks anew: the film stopped three times as "Ses tarzı" went by.
     */
    fun night(context: Context, mode: NightMode) {
        night = mode
        plain(false)
        val c = player
        save(context) { app ->
            c?.nightModeAudioProcessor?.setMode(mode)
            LeXiaNuvio.setNightMode(app, mode.settingValue)
        }
    }

    fun louder(context: Context, db: Int, onEvent: (PlayerEvent) -> Unit) {
        val c = player
        plain(false)
        val was = c?.gainAudioProcessor?.isGainEnabled()
        LeXiaSoundCharacter.louderDb = db
        c?.gainAudioProcessor?.setGainDb(db)
        onEvent(PlayerEvent.OnSetAudioAmplificationDb(db))
        louderToKeep = db
        keepSoon()
        if (c != null && was != c.gainAudioProcessor.isGainEnabled()) save(context) { }
    }

    /** "Sesi yükselt" as it was left in this film or series: from its first sound on. */
    internal fun startLouder(c: PlayerRuntimeController, db: Int) {
        LeXiaSoundCharacter.louderDb = db
        c.applyAudioAmplification(db)
        c.scope.launch {
            // The way of the sound may have been laid before it was told.
            withTimeoutOrNull(60_000) { c._uiState.first { it.isPlaying && !it.isBuffering } } ?: return@launch
            if (c.gainAudioProcessor.isGainEnabled()) refresh(c)
        }
    }

    /** "Ses gecikmesi" as it was left for the source that begins; what the source itself asks for is on top of it. */
    internal fun startDelay(c: PlayerRuntimeController, ms: Int) {
        if (c.audioDelayParts.deviceMs == ms) return
        c.audioDelayParts = c.audioDelayParts.withDevice(ms)
        c.applyEffectiveAudioDelay()
    }

    /** "Ses gecikmesi" (ms), all of it. */
    fun delay(ms: Int, onEvent: (PlayerEvent) -> Unit) {
        onEvent(PlayerEvent.OnSetAudioDelayMs(ms))
        lateToKeep = player?.audioDelayParts?.let { it.persistableDeviceMs ?: (ms - it.streamMs) } ?: ms
        keepSoon()
    }

    /** A held key changes it many times a second: it is written once it rests, or when the page goes. */
    private fun keepSoon() {
        screen.removeCallbacks(keeping)
        screen.postDelayed(keeping, 600)
    }

    fun keepNow() {
        screen.removeCallbacks(keeping)
        val late = lateToKeep
        val louder = louderToKeep
        lateToKeep = null
        louderToKeep = null
        val url = player?.currentStreamUrl
        if ((late != null || louder != null) && url != null) keep?.invoke(url, late, louder)
    }

    /** [write] and the sound's way fitted to it, then heard. */
    private fun save(context: Context, write: (Context) -> Unit) {
        val app = context.applicationContext
        val loud = (player?._uiState?.value?.audioAmplificationDb ?: 0) > 0
        files.execute {
            val own = runCatching { write(app); LeXiaSoundPath.fit(app, character || hall, speaker, loud) }.getOrDefault(LeXiaSoundPath.Fitted.AS_IT_WAS)
            screen.post { hear(own) }
        }
    }

    private fun hear(own: LeXiaSoundPath.Fitted) {
        LeXiaSoundCharacter.mode = if (character) film else ""
        LeXiaSoundCharacter.hall = if (hall) film else ""
        place = LeXiaSoundPath.place
        val c = player ?: return
        c.applyCenterMixLevel(LeXiaSoundPath.centreDb)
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
        // More than two channels (or one) are mixed here from their beginning on, or not at all.
        if ((sound.channelCount ?: 2) != 2) return LeXiaSoundCharacter.mixes == 0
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
