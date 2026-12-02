package tv.lexia.launcher

import android.app.Application
import android.content.Intent
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.WebView
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/**
 * The embedded YouTube player (the fallback) lies above the film's glow, never under it: the glow
 * over it washed the trailer out (TV photo, 2 Aralık).
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class TrailerWebLayerTest {
    private fun views(root: View): List<View> =
        listOf(root) + if (root is ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    @Test
    fun theEmbeddedPlayerIsAboveTheGlow() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        // LeXia's own player off: the trailer goes straight to the embedded one.
        Prefs(app).trailerNative = false
        val intent = Intent(app, TrailerActivity::class.java).putExtra("id", "AAAAAAAAAA1").putExtra("title", "Deneme")
        ActivityScenario.launch<TrailerActivity>(intent).use { scenario ->
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(3))
            scenario.onActivity { a ->
                val web = views(a.window.decorView).filterIsInstance<WebView>().firstOrNull()
                assertNotNull(web)
                val frame = web!!.parent as ViewGroup
                assertTrue(a.glow.parent === frame)
                assertTrue(frame.indexOfChild(web) > frame.indexOfChild(a.glow))
            }
        }
    }
}
