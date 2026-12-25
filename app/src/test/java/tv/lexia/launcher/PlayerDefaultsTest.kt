package tv.lexia.launcher

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.data.local.PlayerSettings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** LeXia's choices among the player's own settings, written once on every TV ([LeXiaNuvio.applyPlayerDefaults]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class PlayerDefaultsTest {
    private val app = ApplicationProvider.getApplicationContext<Application>()
    private val marks = app.getSharedPreferences("lexia_nuvio", Context.MODE_PRIVATE)
    private fun now() = LeXiaNuvio::class.java.getDeclaredMethod("playerSettings", Context::class.java)
        .apply { isAccessible = true }.invoke(LeXiaNuvio, app) as PlayerSettings

    /**
     * The player's own "watch this next" at the end of a film never shows in LeXia, but looked for one near every
     * end, up to eight seconds: Geri in that time closed the film even with "Ses ve Altyazı" open (24 Aralık).
     */
    @Test fun nothingIsLookedForAtTheEndOfAFilm() {
        LeXiaNuvio.applyPlayerDefaults(app)
        assertFalse("a new TV", now().postPlayRecommendationsEnabled)
    }

    @Test fun aTvThatHasTheOldSetGetsTheNewOneOnly() {
        LeXiaNuvio.applyPlayerDefaults(app)
        LeXiaNuvio.setNextEpisodeCard(app, 99)
        marks.edit().putInt("player_defaults", 7).commit()
        LeXiaNuvio.applyPlayerDefaults(app)
        assertFalse("a TV that was updated", now().postPlayRecommendationsEnabled)
        assertEquals("the viewer's own choice stays", 99, LeXiaNuvio.nextEpisodeCard(app))
    }
}
