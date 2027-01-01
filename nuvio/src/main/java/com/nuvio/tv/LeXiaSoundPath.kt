package com.nuvio.tv

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build

/**
 * Makes "Gece sesi", "Diyalog netleştirme", "Filme göre ses" and "TV hoparlörü modu" heard on the TV's own speakers
 * (22 Aralık). They need the film's sound decoded in the player, with its channels as they are, up to 5.1,
 * for LeXia's own mix ([LeXiaSurround], 26 Aralık): Dolby handed to the TV as it is passes them all by.
 * Only on the TV's own speakers, and only while one of them is chosen; a sound system keeps its
 * untouched Dolby, and with all of them off the sound is played as before.
 */
object LeXiaSoundPath {
    private const val WAS = "sound_path_was"
    private const val BASS_WAS = "sound_bass_was"
    /** The app's own settings file, and in it where the viewer says films are heard ("": as the TV tells, "speaker"). */
    private const val FILE = "launcher"
    private const val OUT = "playSoundOut"

    /**
     * "Diyalog netleştirme" as the player holds it (dB): it writes this back into its settings with "Sonraki filmlerde
     * de yükselt", so it is told. Nothing is heard of it there: the voice channel is raised in [LeXiaSurround].
     */
    @Volatile var centreDb: Int = 0
        private set

    /** "Diyalog netleştirme" as it was last read (dB), whatever the TV plays through. */
    @Volatile var dialogueDb: Int = 0
        private set

    /** Where films are heard, as [fit] last found it: the TV's own speakers, a sound system or headphones, the optical cable. */
    enum class Place { SPEAKERS, OUTSIDE, OPTICAL }
    @Volatile var place: Place = Place.SPEAKERS
        private set

    /**
     * "Ses çıkışı › TV hoparlörü" (26 Aralık): some TVs name an HDMI output that nothing is on, and two of
     * the settings then did nothing without a word. The viewer knows better than the TV.
     */
    fun saysSpeaker(context: Context): Boolean = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(OUT, "") == "speaker"
    fun saySpeaker(context: Context, on: Boolean) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(OUT, if (on) "speaker" else "").apply()

    /** What [fit] found: the sound is the TV's own business, is worked on here already, or is taken from now on. */
    enum class Fitted { AS_IT_WAS, TAKEN, TAKEN_NOW }

    /** Whether the player should decode and mix the sound itself. [loud]: "Sesi yükselt" is on. */
    fun wanted(speakers: Boolean, optical: Boolean, night: Boolean, dialogueDb: Int, character: Boolean, speakerMode: Boolean, loud: Boolean = false): Boolean =
        speakers && !optical && (night || dialogueDb > 0 || character || speakerMode || loud)

    /** How much voices come up: as "Diyalog netleştirme" says, and a little with the speaker mode alone. */
    fun voiceDb(dialogueDb: Int, speakerMode: Boolean): Int = maxOf(dialogueDb.coerceIn(0, 6), if (speakerMode) 3 else 0)

    /**
     * Fits the player's sound path to the settings and to what the TV plays through now. Reads and
     * writes files: never on the main thread. The next film that opens uses it. [character]: "Filme göre ses" or "Salon hissi";
     * [speakerMode]: "TV hoparlörü modu"; [loud]: "Sesi yükselt" is on in the film playing (kept for the next
     * films, it is read here: Dolby went to the TV untouched and was no louder, 25 Aralık).
     */
    @Synchronized
    fun fit(context: Context, character: Boolean, speakerMode: Boolean, loud: Boolean = false): Fitted {
        val app = context.applicationContext
        val marks = app.getSharedPreferences("lexia_nuvio", Context.MODE_PRIVATE)
        val was = marks.getString(WAS, null)
        val dialogue = LeXiaNuvio.dialogueBoost(app)
        dialogueDb = dialogue
        val optical = LeXiaNuvio.opticalPassthrough(app)
        val here = saysSpeaker(app) || speakers(app)
        place = if (optical) Place.OPTICAL else if (here) Place.SPEAKERS else Place.OUTSIDE
        val want = wanted(
            here, optical,
            LeXiaNuvio.nightMode(app) != "off", dialogue, character, speakerMode, loud || LeXiaNuvio.keptLouder(app) > 0
        )
        centreDb = if (want) dialogue else 0
        LeXiaTvVolume.read(app)
        LeXiaSoundCharacter.ownMix = want
        LeXiaSoundCharacter.speaker = want && speakerMode
        LeXiaSoundCharacter.voiceDb = if (want) voiceDb(dialogue, speakerMode) else 0
        // Up to 26 Aralık the decoder mixed the bass channel in: what it was told then is taken back.
        marks.getString(BASS_WAS, null)?.let {
            LeXiaNuvio.setBassInMix(app, it)
            marks.edit().remove(BASS_WAS).commit()
        }
        if (want && !LeXiaNuvio.ownMix(app)) {
            // Kept before the change, so what was there always comes back.
            if (was == null) marks.edit().putString(WAS, LeXiaNuvio.soundPath(app)).commit()
            LeXiaNuvio.setOwnMix(app)
            return Fitted.TAKEN_NOW
        } else if (!want && was != null) {
            LeXiaNuvio.setSoundPath(app, was)
            marks.edit().remove(WAS).commit()
        }
        return if (want) Fitted.TAKEN else Fitted.AS_IT_WAS
    }

    /** Films are heard from the TV's own speakers, as the TV tells or the viewer says. Not on the main thread. */
    internal fun here(context: Context): Boolean = saysSpeaker(context) || speakers(context)

    /** True when films are heard from the TV's own speakers; false when not known. */
    private fun speakers(context: Context): Boolean = try {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val routed = if (Build.VERSION.SDK_INT >= 33) am.getAudioDevicesForAttributes(
            AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE).build()
        ).map { it.type } else emptyList()
        onSpeakers(routed, am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).map { it.type })
    } catch (_: Throwable) {
        false
    }

    /** [routed]: where films go now, when Android tells it (13+); else [all] the outputs that are there. */
    internal fun onSpeakers(routed: List<Int>, all: List<Int>): Boolean =
        if (routed.isNotEmpty()) routed.all { it == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
        else AudioDeviceInfo.TYPE_BUILTIN_SPEAKER in all && all.none { it in OUTSIDE }

    /** Sound systems and headphones (29: HDMI eARC, 26: BLE headset, 27: BLE speaker, by value for older TVs). */
    private val OUTSIDE = setOf(
        AudioDeviceInfo.TYPE_HDMI, AudioDeviceInfo.TYPE_HDMI_ARC, 29,
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP, 26, 27,
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET,
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET
    )
}
