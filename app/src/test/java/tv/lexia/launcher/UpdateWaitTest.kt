package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    // ---------- 22 Aralık denetimi, B2: a full disk is not a dropped connection ----------

    private val full = java.io.IOException("write failed: ENOSPC (No space left on device)",
        android.system.ErrnoException("write", android.system.OsConstants.ENOSPC))

    @Test
    fun aFullDiskIsSaidAsSuch() {
        for (e in listOf(full, Updater.NoSpace(), java.io.IOException("Failed to allocate 100 because only 5 allocatable"),
            RuntimeException(full))) {
            assertEquals("TV'de yer yetersiz", Updater.why(e))
            assertEquals("Güncelleme kurulamadı: TV'de yer yetersiz. Yer açıp “Tekrar dene”ye bas.", Updater.failedText(e))
        }
        assertEquals("Güncelleme indirilemedi: Bağlantı koptu. Birkaç dakika sonra “Tekrar dene”ye bas.",
            Updater.failedText(java.io.IOException("reset")))
        assertNull(Updater.failedText(Updater.NotHome()))
    }

    private val asked = java.util.concurrent.atomic.AtomicInteger()

    private fun <T> serving(work: (String) -> T): T {
        val apk = ByteArray(Updater.MIN_APK_BYTES.toInt() + 10).also { "PK\u0003\u0004".toByteArray().copyInto(it) }
        val server = okhttp3.mockwebserver.MockWebServer()
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): okhttp3.mockwebserver.MockResponse {
                asked.incrementAndGet()
                return okhttp3.mockwebserver.MockResponse().setBody(okio.Buffer().write(apk))
            }
        }
        server.start()
        return try { work(server.url("/apk/app.apk").toString()) } finally { server.shutdown() }
    }

    @Test
    fun whatCannotFitIsNotDownloadedNorAskedElsewhere() = serving { url ->
        val target = java.io.File.createTempFile("update", ".apk")
        val e = org.junit.Assert.assertThrows(java.io.IOException::class.java) {
            Updater.downloadFrom(listOf(url, url, url), target, free = { 1000L }) { }
        }
        assertEquals("TV'de yer yetersiz", Updater.why(e))
        assertEquals(1, asked.get())
        assertFalse(target.exists())
    }

    @Test
    fun enoughOrUnknownRoomDownloadsAsBefore() = serving { url ->
        val target = java.io.File.createTempFile("update", ".apk")
        for (room in listOf(0L, Updater.MIN_APK_BYTES + 10)) {
            assertTrue(Updater.looksLikeApk(Updater.downloadFrom(listOf(url), target, free = { room }) { }))
        }
        assertTrue(target.delete())
    }

    // ---------- D1: the page that started an update is let go when it closes ----------

    private fun set(name: String, value: Any?) = Updater::class.java.getDeclaredField(name).apply { isAccessible = true }.set(Updater, value)

    private fun until(what: String, ok: () -> Boolean) {
        val end = System.currentTimeMillis() + 20_000
        while (!ok()) {
            assertTrue("timed out: $what", System.currentTimeMillis() < end)
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            Thread.sleep(20)
        }
    }

    /** What an update started by a page says; the lambda alone holds [marker], as it holds a page. */
    private fun begin(a: android.app.Activity, said: MutableList<String>): java.lang.ref.WeakReference<Any> {
        val marker = Any()
        Updater.install(a, auto = true) { said.add(it + marker.hashCode().toString().take(0)) }
        return java.lang.ref.WeakReference(marker)
    }

    @Test
    fun aWaitingUpdateLetsItsClosedPageGoAndStillInstalls() = serving { url ->
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val page = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val said = java.util.Collections.synchronizedList(ArrayList<String>())
        set("url", url)
        try {
            val held = begin(page.get(), said)
            until("the wait") { Updater.readyForHome && Updater.READY_TEXT in said }
            System.gc()
            assertTrue("the open page still hears it", held.get() != null)

            page.pause().stop().destroy()
            until("the closed page is let go") { System.gc(); held.get() == null }
            assertTrue("the update itself goes on", Updater.busy && Updater.readyForHome)
            assertEquals(Updater.READY_TEXT, Updater.status)

            // "Şimdi kur" in Ayarlar still reaches it; the closed page hears no more.
            val heard = said.size
            assertTrue(Updater.installWaiting())
            until("the end") { !Updater.busy }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("Kuruluyor…", Updater.status)
            assertEquals(heard, said.size)
        } finally {
            Updater.installWaiting()
            set("url", null)
            set("status", "")
        }
    }

    @Test
    fun anOpenPageHearsTheUpdateToItsEnd() = serving { url ->
        val app = org.robolectric.RuntimeEnvironment.getApplication()
        org.robolectric.Shadows.shadowOf(app.packageManager).setCanRequestPackageInstalls(true)
        val page = org.robolectric.Robolectric.buildActivity(android.app.Activity::class.java).setup()
        val said = java.util.Collections.synchronizedList(ArrayList<String>())
        set("url", url)
        try {
            Updater.install(page.get()) { said.add(it) }
            until("the end") { !Updater.busy }
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idle()
            assertEquals("İndiriliyor…", said.first())
            assertEquals("Kuruluyor…", said.last())
        } finally {
            set("url", null)
            set("status", "")
        }
    }
}
