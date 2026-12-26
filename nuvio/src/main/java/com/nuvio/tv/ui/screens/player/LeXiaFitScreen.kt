// LeXia: not Nuvio code.
package com.nuvio.tv.ui.screens.player

import android.app.Activity
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest

/**
 * A zoomed or stretched film is shown at the TV's usual refresh rate; the film's own rate ("Sinema akıcılığı",
 * and the 4K mode) comes back with "Sığdır". The original app leaves the screen alone unless asked, LeXia turns it
 * to the film's rate for every film: the one thing left that makes our picture another than theirs, and some TVs
 * are known to forget a picture's place and size when the screen changes under it (26 Aralık; likely, not proven
 * on the owner's TV). A film that fills the screen as it is keeps its own rate whatever fit is chosen.
 */
internal class LeXiaFitScreen(private val activity: Activity) {
    /** The mode the screen was in before any film asked for another; -1: not known, nothing is done. */
    private val home = if (Build.VERSION.SDK_INT < 23) -1 else runCatching { mode() }.getOrDefault(-1)

    /** The mode taken from the film, to be given back; 0: none. */
    private var kept = 0
    private var seen = 0
    private var seenAt = 0L

    @Suppress("DEPRECATION")
    private fun mode(): Int = activity.windowManager.defaultDisplay.mode.modeId
    private var asked: Int
        get() = activity.window.attributes.preferredDisplayModeId
        set(id) { activity.window.attributes = activity.window.attributes.apply { preferredDisplayModeId = id } }

    /** [hold] keeps the film waiting while the screen turns (called again and again), [go] lets it play. */
    suspend fun follow(zoomed: Flow<Boolean?>, hold: () -> Unit, go: () -> Unit) {
        if (home < 0) return
        zoomed.collectLatest { now ->
            when (now) {
                // Again and again: the next episode asks for its own rate anew.
                true -> while (true) {
                    if (filmsOwn()) {
                        kept = asked
                        turn(0, home, hold, go)
                    }
                    delay(LOOK_EVERY_MS)
                }
                // Not at once: going through the list, the screen would go dark at every "Sığdır".
                false -> if (kept != 0) {
                    delay(BACK_AFTER_MS)
                    val film = kept
                    kept = 0
                    if (asked == 0) turn(film, film, hold, go)
                }
                null -> Unit
            }
        }
    }

    /** The screen was turned for the film, and is there (or never came there in a while: some TVs do not say). */
    private fun filmsOwn(): Boolean {
        val id = asked
        val now = SystemClock.uptimeMillis()
        if (id != seen) {
            seen = id
            seenAt = now
        }
        return id != 0 && id != home && now - seenAt > if (mode() == id) STEADY_MS else SETTLED_MS
    }

    private suspend fun turn(to: Int, until: Int, hold: () -> Unit, go: () -> Unit) {
        try {
            hold()
            asked = to
            var waited = 0L
            while (mode() != until && waited < LONGEST_MS) {
                delay(100)
                waited += 100
                hold()
            }
            // The picture is steady a moment after the TV says so.
            delay(400)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            Log.w("LeXiaFitScreen", "screen: ${e.message}")
        } finally {
            go()
        }
    }

    companion object {
        const val LOOK_EVERY_MS = 500L
        const val BACK_AFTER_MS = 3_000L
        /** Who asked for the film's rate looks a few times whether it holds, and the film waits for that. */
        const val STEADY_MS = 600L
        const val SETTLED_MS = 6_000L
        const val LONGEST_MS = 3_000L
    }
}
