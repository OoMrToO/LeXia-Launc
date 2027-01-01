package com.nuvio.tv

import android.content.Context
import android.media.AudioManager

/**
 * How far the TV is turned down (1 Ocak), for "TV hoparlörü modu": [LeXiaSpeakerTone] then gives back the bass and the
 * finest tones the ear loses first. Read where the volume is asked anyway: as a film's sound is fitted, and whenever
 * the volume moved while it plays ([LeXiaSilence]).
 */
object LeXiaTvVolume {
    private const val FILE = "lexia_nuvio"
    private const val LAST = "tv_volume_last"
    private const val MOVES = "tv_volume_moves"
    /** Of the whole: from here up nothing, from there down all of it. */
    private const val USUAL = 0.30f
    private const val LOW = 0.08f

    private var told: Told? = null

    /** 0 (as usual) to 1 (very low). 0 as well when the TV is silent or does not tell. */
    internal fun quiet(volume: Int, most: Int): Float =
        if (volume <= 0 || most <= 0) 0f else ((USUAL - volume.toFloat() / most) / (USUAL - LOW)).coerceIn(0f, 1f)

    /** What the TV said so far. Some say one number whatever is heard: only one whose number [moves] is believed. */
    internal class Told(var last: Int = 0, var moves: Boolean = false) {
        fun heard(volume: Int, most: Int): Float {
            if (volume > 0) {
                if (last > 0 && volume != last) moves = true
                last = volume
            }
            return if (moves) quiet(volume, most) else 0f
        }
    }

    /** Asks the TV. Reads and writes a file: never on the main thread. */
    @Synchronized
    fun read(context: Context) {
        LeXiaSoundCharacter.quiet = try {
            val app = context.applicationContext
            val am = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
            if (am.isVolumeFixed) 0f else {
                val marks = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
                val t = told ?: Told(marks.getInt(LAST, 0), marks.getBoolean(MOVES, false)).also { told = it }
                val last = t.last
                val moves = t.moves
                val quiet = t.heard(am.getStreamVolume(AudioManager.STREAM_MUSIC), am.getStreamMaxVolume(AudioManager.STREAM_MUSIC))
                // (Once it is believed the last number is not asked again.)
                if (t.moves != moves || !moves && t.last != last) marks.edit().putInt(LAST, t.last).putBoolean(MOVES, t.moves).apply()
                quiet
            }
        } catch (_: Throwable) {
            0f
        }
    }
}
