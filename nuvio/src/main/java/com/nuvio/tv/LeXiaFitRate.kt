// LeXia's own (not Nuvio code): a film opened with a "Görüntü" fit does not turn the screen twice.
package com.nuvio.tv

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.stringPreferencesKey
import com.nuvio.tv.data.local.FrameRateMatchingMode
import com.nuvio.tv.data.local.InternalPlayerEngine
import com.nuvio.tv.data.local.ProfileDataStoreFactory
import com.nuvio.tv.ui.screens.player.AspectMode
import com.nuvio.tv.ui.screens.player.LeXiaPictureFit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext

/**
 * "Sinema akıcılığı" turned the screen to the film's rate while it loaded, and the fit it opened with turned it back a
 * moment into the film ([com.nuvio.tv.ui.screens.player.LeXiaFitScreen]): dark twice for nothing (27 Aralık). The
 * player here reads "Sinema akıcılığı" as off when the film about to open will be zoomed; the setting itself stays as
 * it is. A title known to fill the screen without bars is not zoomed by "Kırp" and the like: it keeps its own rate.
 */
object LeXiaFitRate {
    private const val FILE = "film_shape"
    private const val SETTINGS = "player_settings"
    private val RATE = stringPreferencesKey("frame_rate_matching_mode")
    private val ENGINE = stringPreferencesKey("internal_player_engine")

    private fun shapes(context: Context) = context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** Whether [mode] zooms [title] ("tt…"), as far as is known before it plays. Reads a file. */
    fun zooms(context: Context, title: String, mode: AspectMode): Boolean =
        mode != AspectMode.ORIGINAL && !(LeXiaPictureFit.shaped(mode) && title.isNotEmpty() && shapes(context).getBoolean(title, false))

    /** The film's shape was seen: [full], it has no bars and fills the screen as it is. Writes a file. */
    fun learn(context: Context, title: String, full: Boolean) {
        if (title.isEmpty()) return
        val s = shapes(context)
        if (s.getBoolean(title, false) == full) return
        if (full) s.edit().putBoolean(title, true).apply() else s.edit().remove(title).apply()
    }

    /** [zooms] for the player's own reading: nothing is waited for unless a fit is on, the file is read off its thread. */
    internal suspend fun opensZoomed(context: Context, title: String, mode: AspectMode): Boolean =
        mode != AspectMode.ORIGINAL && withContext(Dispatchers.IO) { zooms(context, title, mode) }

    /**
     * The settings as the player of one title reads them; what it writes goes where it always did. The sound's settings
     * come this way too and are heard at once: nothing slow here.
     */
    internal fun stores(real: ProfileDataStoreFactory, zooms: suspend () -> Boolean): ProfileDataStoreFactory = object : ProfileDataStoreFactory(null) {
        override fun get(profileId: Int, featureName: String): DataStore<Preferences> =
            real.get(profileId, featureName).let { if (featureName == SETTINGS) Read(it, zooms) else it }
    }

    private class Read(private val real: DataStore<Preferences>, zooms: suspend () -> Boolean) : DataStore<Preferences> by real {
        override val data: Flow<Preferences> = real.data.map { p ->
            // The other player (mpv) draws its fits itself, at any rate.
            if (p[ENGINE] == InternalPlayerEngine.MVP_PLAYER.name || p[RATE].let { it == null || it == FrameRateMatchingMode.OFF.name } || !zooms()) p
            else p.toMutablePreferences().apply { this[RATE] = FrameRateMatchingMode.OFF.name }
        }
    }
}
