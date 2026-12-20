package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * 20 Aralık denetimi: a self-started update that waited 12 hours for the home screen said
 * "Bağlantı koptu" although nothing was cut off; and with no update waiting, Ayarlar' "install now"
 * does nothing.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class UpdateWaitTest {
    @Test
    fun waitingForTheHomeScreenIsNoDownloadError() {
        assertNull(Updater.why(Updater.NotHome()))
    }

    @Test
    fun realFailuresStillSayWhy() {
        assertEquals("Bağlantı koptu", Updater.why(java.io.IOException("reset")))
        assertEquals("Sunucu yanlış dosya verdi", Updater.why(java.io.IOException("not an APK")))
        assertEquals("İnternet bağlantısı yok", Updater.why(java.net.UnknownHostException()))
        assertEquals("Bağlantı çok yavaş", Updater.why(java.net.SocketTimeoutException()))
        assertEquals("Sunucu şu an yanıt vermiyor", Updater.why(Updater.ServerError(503)))
    }

    @Test
    fun nothingWaitingNothingToInstall() {
        assertFalse(Updater.readyForHome)
        assertFalse(Updater.installWaiting())
    }
}
