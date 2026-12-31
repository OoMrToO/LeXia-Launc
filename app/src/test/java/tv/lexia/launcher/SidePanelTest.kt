package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The home screen's side panel: "Uyku zamanlayıcı" goes on step by step with OK. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SidePanelTest {
    @After fun off() { Sleep.cancel(); Sleep.afterPlayback = false }

    @Test fun theTimerGoesRound() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        val said = List(5) { Sleep.text(true).substringBefore("  ·").also { Sleep.next(app) } }
        assertEquals(listOf("Kapalı", "30 dk kaldı", "60 dk kaldı", "Film ya da bölüm bitince", "Kapalı"), said)
    }

    /** One set longer in Ayarlar (1,5 saat) is not made longer still: the next step is the film's end. */
    @Test fun aLongerOneGoesOn() {
        Sleep.start(ApplicationProvider.getApplicationContext(), 90)
        Sleep.next(ApplicationProvider.getApplicationContext())
        assertEquals("Film ya da bölüm bitince", Sleep.text(true))
        assertEquals(0, Sleep.minutesLeft)
    }
}
