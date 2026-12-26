package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Ayarlar says when the backup does not go through (26 Aralık: it said "Yedekleniyor" as long as there was a code). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupStateTest {
    private val app get() = ApplicationProvider.getApplicationContext<Application>()
    private val day = 86_400_000L
    private val kept get() = app.getSharedPreferences("lexia_backup", 0)

    @Before @After fun wipe() { kept.edit().clear().commit() }

    private fun on() { kept.edit().putString("code", "LX-7K4P-92QM").commit() }

    @Test fun offIsOff() = assertEquals("Yedek yok", Backup.state(app))

    @Test fun aCodeAloneIsNotABackup() {
        on()
        assertEquals("Henüz yedeklenmedi", Backup.state(app))
    }

    @Test fun aRefusedBackupIsSaidAfterAWhile() {
        on()
        assertTrue(Backup.send(app) { true })
        val sent = Backup.lastAt(app)
        assertFalse(Backup.send(app) { false })
        assertEquals("the last good one stands", sent, Backup.lastAt(app))
        assertEquals("Yedekleniyor", Backup.state(app, sent + day))
        // An unchanged list goes once a week: that is not late.
        assertEquals("Yedekleniyor", Backup.state(app, sent + 8 * day))
        assertEquals("12 gündür yedeklenmedi", Backup.state(app, sent + 12 * day + 3_600_000L))
    }

    @Test fun aBackupWithoutTheWatchedSaysSo() {
        on()
        var asked = 0
        // The place refuses the whole copy and takes the smaller one.
        assertTrue(Backup.send(app) { ++asked == 2 })
        assertEquals("İzlediklerin yedeklenemedi", Backup.state(app))
        assertTrue(Backup.send(app) { true })
        assertEquals("Yedekleniyor", Backup.state(app))
    }
}
