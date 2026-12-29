package tv.lexia.launcher

import android.content.Context
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * TV hazırlığı (25 Aralık: "uygulamada ağırlık var, açılış, yükleniş, çoğu ekranda"). LeXia carries the
 * list of its code Android should compile before it runs (baseline-prof.txt), but an app that is not
 * from Play gets that done only when the TV has stood idle for long, and every update starts from
 * nothing again: with an update a day LeXia always ran uncompiled, slowly, on every page.
 *
 * Handed over in the install itself (a small ".dm" file beside the APK, as Play and "adb
 * install-multiple" do), the list is compiled while the update installs. build.yml puts the two
 * forms of it (Android 9–11, Android 12 on) beside the APK. It is only ever a help: without the
 * file, or on a TV that refuses it, the update installs as before.
 */
internal object SpeedHints {
    /** Told with the install's result: the update went in with the list. */
    const val EXTRA = "lexia.speedHints"
    private const val MAX_BYTES = 4L shl 20

    /** The list's file for this Android; null where Android takes none. */
    internal fun fileFor(sdk: Int): String? = when {
        sdk >= 31 -> "/apk/app-31.dm"
        sdk >= 28 -> "/apk/app-28.dm"
        else -> null
    }

    /** The list for the newest build in [target]; null when there is none (the update goes on without it). */
    fun fetch(ctx: Context, target: File): File? {
        val file = fileFor(Build.VERSION.SDK_INT) ?: return null
        if (Prefs(ctx).hintsRefused == BuildConfig.BUILD_NO) return null
        return Net.hosts().firstNotNullOfOrNull { fetchFrom(it + file, target) }
    }

    internal fun fetchFrom(address: String, target: File): File? {
        var c: HttpURLConnection? = null
        try {
            c = URL(address).openConnection() as HttpURLConnection
            c.connectTimeout = 8_000
            c.readTimeout = 10_000
            c.setRequestProperty("User-Agent", "LeXia")
            if (c.responseCode != HttpURLConnection.HTTP_OK || c.contentLengthLong > MAX_BYTES) return null
            // (The length said is not always there: what comes is measured too.)
            val all = c.inputStream.use { input -> target.outputStream().use { out -> copy(input, out) } }
            if (all && whole(target)) return target
        } catch (_: Exception) {
        } finally {
            c?.disconnect()
        }
        target.delete()
        return null
    }

    /** All of [input] into [out]; false once it passes [MAX_BYTES]. */
    private fun copy(input: java.io.InputStream, out: java.io.OutputStream): Boolean {
        val part = ByteArray(16 * 1024)
        var all = 0L
        while (true) {
            val n = input.read(part)
            if (n < 0) return true
            all += n
            if (all > MAX_BYTES) return false
            out.write(part, 0, n)
        }
    }

    /** A whole zip with the list in it, not a host's error page or a file cut short. */
    internal fun whole(file: File): Boolean = try {
        java.util.zip.ZipFile(file).use { z -> (z.getEntry("primary.prof")?.size ?: 0L) > 0L }
    } catch (_: Exception) {
        false
    }

    /** Not the viewer's "vazgeç", a full disk or a wrong key: those are not about the list. */
    internal fun toBlame(status: Int): Boolean =
        status == PackageInstaller.STATUS_FAILURE || status == PackageInstaller.STATUS_FAILURE_INVALID

    /** This build's next try goes without the list; the build after it tries again. */
    fun refused(ctx: Context) {
        Prefs(ctx).hintsRefused = BuildConfig.BUILD_NO
    }

    // ---------- Ayarlar › Hız ve bakım › Açılış süreleri ----------

    @Volatile private var said = ""

    /** Whether the TV has compiled LeXia's list, for the settings page; "" until [look] has asked. */
    fun state(): String = said

    /** Asks Android once a page needs it (in the background: it waits for the TV's own answer). */
    fun look() {
        Perf.later("speed-hints") {
            val s = androidx.profileinstaller.ProfileVerifier.getCompilationStatusAsync().get(20, java.util.concurrent.TimeUnit.SECONDS)
            said = say(s.isCompiledWithProfile, s.hasProfileEnqueuedForCompilation())
        }
    }

    internal fun say(compiled: Boolean, waiting: Boolean): String = when {
        compiled -> "Tamam"
        waiting -> "Bekliyor"
        else -> "TV bildirmiyor"
    }
}
