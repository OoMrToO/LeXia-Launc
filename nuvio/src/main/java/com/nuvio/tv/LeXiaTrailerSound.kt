package com.nuvio.tv

import android.content.Context
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.util.UnstableApi
import com.nuvio.tv.data.local.NightMode
import com.nuvio.tv.ui.screens.player.GainAudioProcessor
import com.nuvio.tv.ui.screens.player.NightModeAudioProcessor

/**
 * A trailer sounds as a film does here (kullanıcı, 29 Aralık): the same settings ("TV hoparlörü modu", "Filme göre ses",
 * "Salon hissi", "Diyalog netleştirme", "Gece sesi", "Sesi yükselt") and the same work ([LeXiaSoundCharacter.chain]).
 * And every trailer is as loud as the next: one that came quieter is lifted by [begin]'s `lift` through [LeXiaLoudness],
 * which squeezes what is loud already instead of cutting it.
 */
@UnstableApi
object LeXiaTrailerSound {
    internal class Settings(
        val here: Boolean, val worked: Boolean, val speaker: Boolean, val character: Boolean, val hall: Boolean, val voiceDb: Int,
        val night: NightMode, val louder: Int
    )

    @Volatile internal var settings: Settings? = null

    /**
     * Only asked whether they are on ([LeXiaLoudness]); the film player has its own two. This one always is: a trailer
     * made ready behind another one that plays is not told its own lift before its turn.
     */
    private val louder = GainAudioProcessor().apply { setGainDb(1) }
    private val night = NightModeAudioProcessor()

    /** Trailers are heard from the TV's own speakers: their stereo sound is taken, 5.1 handed on untouched would pass all this by. */
    val here: Boolean get() = settings?.here != false

    /** As the settings are now. Reads files: never on the main thread. */
    fun read(context: Context, speaker: Boolean, character: Boolean, hall: Boolean) {
        val app = context.applicationContext
        val dialogue = LeXiaNuvio.dialogueBoost(app)
        val nightNow = NightMode.fromSettingValue(LeXiaNuvio.nightMode(app))
        val kept = LeXiaNuvio.keptLouder(app)
        val here = LeXiaSoundPath.here(app)
        LeXiaTvVolume.read(app)
        val worked = LeXiaSoundPath.wanted(here, LeXiaNuvio.opticalPassthrough(app), nightNow != NightMode.OFF, dialogue, character || hall, speaker, kept > 0)
        settings = Settings(here, worked, speaker, character, hall, LeXiaSoundPath.voiceDb(dialogue, speaker), nightNow, kept)
    }

    /** What works on a trailer player's sound. */
    fun chain(): Array<AudioProcessor> = LeXiaSoundCharacter.chain(louder, night)

    /** A trailer is about to be made ready: before its player hears of it. [film]: its character, "" as mixed. */
    fun ready(film: String) {
        val s = settings
        val on = s?.worked == true
        LeXiaSoundCharacter.asMixed = false
        LeXiaSoundCharacter.stereoSource = true
        LeXiaSoundCharacter.ownMix = on
        LeXiaSoundCharacter.speaker = on && s!!.speaker
        LeXiaSoundCharacter.voiceDb = if (on) s!!.voiceDb else 0
        LeXiaSoundCharacter.mode = if (on && s!!.character) film else ""
        LeXiaSoundCharacter.hall = if (on && s!!.hall) film else ""
        night.setMode(if (on) s!!.night else NightMode.OFF)
    }

    /** It plays now. */
    fun begin(film: String, lift: Int) {
        ready(film)
        LeXiaSoundCharacter.louderDb = ((settings?.takeIf { it.worked }?.louder ?: 0) + lift).coerceIn(0, 10)
    }
}
