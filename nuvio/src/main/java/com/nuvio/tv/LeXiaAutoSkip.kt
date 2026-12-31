// LeXia's own (not Nuvio code): "Girişi kendisi atlasın".
package com.nuvio.tv

import android.content.Context
import org.json.JSONArray

/**
 * A series whose beginning the viewer skips every time (27 Aralık, kullanıcı "tüm öneriler"): after
 * "Girişi atla" was pressed in [ENOUGH] of its episodes, the next ones pass over it by themselves. Going back
 * into a beginning that was passed over ends it for that series; it takes as many presses to begin again.
 */
object LeXiaAutoSkip {
    const val ENOUGH = 3
    private const val FILE = "learned_intro"

    /** "Girişi atla" was pressed just now; the player's own page takes it ([take]). */
    @Volatile private var pressed = false

    fun press(type: String?) {
        if (isIntro(type)) pressed = true
    }

    fun take(): Boolean = pressed.also { pressed = false }

    fun isIntro(type: String?): Boolean = type?.trim()?.lowercase(java.util.Locale.ROOT) in setOf("op", "opening", "mixed-op", "intro")

    private fun prefs(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun episodes(context: Context, series: String): List<String> = try {
        val a = JSONArray(prefs(context).getString("auto:$series", "[]"))
        (0 until a.length()).map { a.optString(it) }
    } catch (_: Exception) {
        emptyList()
    }

    /** Pressed in [episode] ("2:5"); the same episode counts once. Returns the episodes so far. */
    fun learn(context: Context, series: String, episode: String): List<String> {
        val list = with(episodes(context, series), episode)
        prefs(context).edit().putString("auto:$series", JSONArray(list).toString()).apply()
        return list
    }

    fun with(old: List<String>, episode: String): List<String> = (old - episode + episode).takeLast(ENOUGH)

    fun forget(context: Context, series: String) {
        prefs(context).edit().remove("auto:$series").remove("told:$series").apply()
    }

    /** True the first time only: what happened is said with how to undo it. */
    fun firstTime(context: Context, series: String): Boolean {
        val sp = prefs(context)
        if (sp.getBoolean("told:$series", false)) return false
        sp.edit().putBoolean("told:$series", true).apply()
        return true
    }

    /**
     * Tells, from the place read twice a second, that the viewer went back into the beginning that was
     * passed over: past its end first, then playing on inside it.
     */
    class Back {
        private var passed = false
        private var inside = -1L

        fun feed(position: Long, start: Long, end: Long): Boolean {
            if (position >= end - 1_000L) {
                passed = true
                inside = -1L
                return false
            }
            // Its last seconds: a small step back from the first scene is not for the beginning's sake.
            if (!passed || position !in (start + 500L)..(end - 4_000L)) {
                inside = -1L
                return false
            }
            val on = inside >= 0 && position > inside
            inside = position
            return on
        }
    }
}
