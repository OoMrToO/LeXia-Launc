package com.nuvio.tv

import android.app.Activity
import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlin.math.abs

/**
 * What only a 4K film gets (22 Aralık; the user: "1080'ler için gerekmiyor"): more pieces at once in
 * less memory, Wi-Fi at full power, and the TV's own 4K mode. Every other film plays as before.
 */
object LeXiaFourK {
    private const val TAG = "LeXiaFourK"
    private const val MARKS = "lexia_nuvio"
    private const val SCREEN_OFF = "screen_4k_off"

    /** Connections and the piece each fetches: 4 of 8 MB hold less memory than the usual 2 of 16 MB. */
    const val LINES = 4
    const val PIECE_KB = 8 * 1024
    const val USUAL_LINES = 2
    const val USUAL_PIECE_KB = 16 * 1024

    /** A film as wide or as tall as 4K ones are (a 3840×1600 cinema picture too). */
    fun isFourK(width: Int, height: Int): Boolean = width >= 3200 || height >= 1700

    /** Sets the player's connections for the film about to open. Reads and writes files: not on the main thread. */
    @Synchronized
    fun fitLines(context: Context, fourK: Boolean) {
        LeXiaNuvio.setLines(context, if (fourK) LINES else USUAL_LINES, if (fourK) PIECE_KB else USUAL_PIECE_KB)
    }

    class Mode(val id: Int, val width: Int, val height: Int, val rate: Float)

    /**
     * The TV's 4K mode with the very refresh rate it has now (the player has just fitted that to the
     * film); null when the screen is in 4K already, or has no such mode.
     */
    fun screenMode(modes: List<Mode>, now: Mode): Mode? {
        if (minOf(now.width, now.height) >= 2000) return null
        return modes.filter { minOf(it.width, it.height) >= 2000 && abs(it.rate - now.rate) < 0.015f }
            .minByOrNull { it.width.toLong() * it.height }
    }

    /**
     * Puts the screen in 4K for this film. The window asks for it, so it ends with the player. Should
     * the TV draw its pages in 4K too (they would come out half their size), the old mode comes back
     * and this TV is not asked again.
     */
    suspend fun screen(activity: Activity) {
        if (Build.VERSION.SDK_INT < 23) return
        val marks = withContext(Dispatchers.IO) {
            activity.applicationContext.getSharedPreferences(MARKS, Context.MODE_PRIVATE).also { it.getBoolean(SCREEN_OFF, false) }
        }
        if (marks.getBoolean(SCREEN_OFF, false)) return
        try {
            val display = activity.window?.decorView?.display ?: return
            val before = display.mode
            fun of(m: android.view.Display.Mode) = Mode(m.modeId, m.physicalWidth, m.physicalHeight, m.refreshRate)
            val next = screenMode(display.supportedModes.map { of(it) }, of(before)) ?: return
            val pageWidth = activity.resources.configuration.screenWidthDp
            ask(activity, next.id)
            var turns = 0
            while (display.mode.modeId != next.id && turns++ < 50) delay(100)
            // The page's new size, if it has one, comes just after the mode.
            repeat(10) {
                delay(100)
                if (activity.resources.configuration.screenWidthDp > pageWidth * 1.2f) {
                    ask(activity, before.modeId)
                    marks.edit().putBoolean(SCREEN_OFF, true).apply()
                    return
                }
            }
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w(TAG, "4K mode: ${e.message}")
        }
    }

    private fun ask(activity: Activity, modeId: Int) {
        val window = activity.window ?: return
        window.attributes = window.attributes.apply { preferredDisplayModeId = modeId }
    }

    /**
     * Wi-Fi without its power saving while a 4K film is on the screen. Not on Android 14 and later:
     * there the same request means "low latency", which may cost speed.
     */
    class Wifi(context: Context) {
        @Suppress("DEPRECATION")
        private val lock: WifiManager.WifiLock? = if (Build.VERSION.SDK_INT >= 34) null else try {
            (context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager)
                ?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "lexia:4k")?.apply { setReferenceCounted(false) }
        } catch (_: Exception) {
            null
        }

        fun hold(on: Boolean) {
            try {
                val l = lock ?: return
                if (on) l.acquire() else if (l.isHeld) l.release()
            } catch (e: Exception) {
                Log.w(TAG, "Wi-Fi: ${e.message}")
            }
        }
    }
}
