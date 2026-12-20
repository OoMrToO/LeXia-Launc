package tv.lexia.launcher

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from LeXia's own site, installed with PackageInstaller
 * so no browser or file manager is involved.
 */
object Updater {
    val current: Int = BuildConfig.BUILD_NO.toIntOrNull() ?: 0

    /** Newest build found online, 0 if unknown. */
    @Volatile var latest = 0
        private set
    @Volatile private var url: String? = null
    @Volatile var busy = false
        private set

    /**
     * A self-started update is downloaded and waits for the home screen to be installed (it restarts
     * LeXia). Ayarlar shows it and can install it at once ([installWaiting]).
     */
    @Volatile var readyForHome = false
        private set
    @Volatile private var installNow = false

    /** The waiting update is installed now (the viewer asked); false when none waits. */
    fun installWaiting(): Boolean {
        if (!readyForHome) return false
        installNow = true
        return true
    }

    /** What the update is doing now ("İndiriliyor %40", "Hazır · ana ekranda kurulacak"); empty when idle. */
    @Volatile var status = ""
        private set

    /** A self-started update that waited 12 hours without the home screen: not a download error. */
    internal class NotHome : java.io.IOException("not home")

    /**
     * What a failed try tells the viewer; null for [NotHome] (nothing went wrong: it simply asks
     * again later, no "Bağlantı koptu" for an update that was never cut off).
     */
    internal fun why(e: Exception): String? = when (e) {
        is NotHome -> null
        is ServerError -> "Sunucu şu an yanıt vermiyor"
        is java.net.UnknownHostException -> "İnternet bağlantısı yok"
        is java.net.SocketTimeoutException -> "Bağlantı çok yavaş"
        is java.io.IOException -> if (e.message == "not an APK") "Sunucu yanlış dosya verdi" else "Bağlantı koptu"
        else -> "Kurulum hazırlanamadı"
    }

    /** Set when we sent the user to grant install permission; resumes on return. */
    var waitingForPermission = false

    val available: Boolean get() = latest > current && url != null

    /** Looks up the newest build. Calls back on the UI thread with true if one is newer. */
    fun check(activity: Activity, done: (Boolean?) -> Unit) {
        Thread {
            var best = 0
            var link: String? = null
            // A test TV looks at the newest build ("test.txt"), which may not be released to everyone yet.
            val tester = Prefs(activity).tester
            fun look() {
                if (tester) {
                    for (host in Net.hosts()) {
                        val n = Net.get(host + "/test.txt?t=" + System.currentTimeMillis())?.trim()?.toIntOrNull() ?: 0
                        Net.answered(host, n > 0)
                        if (n > 0) {
                            best = n
                            link = host + "/apk/test.apk"
                            return
                        }
                    }
                }
                for (host in Net.hosts()) {
                    val n = Net.get(host + "/version.txt?t=" + System.currentTimeMillis())?.trim()?.toIntOrNull() ?: 0
                    Net.answered(host, n > 0)
                    if (n > 0) {
                        best = n
                        link = host + "/apk/app.apk"
                        return
                    }
                }
            }
            look()
            // One more try a moment later, for a short network hiccup.
            if (best == 0) {
                Thread.sleep(2000L)
                look()
            }
            // The owner can hold every TV at a build while a new one is checked (admin page). The site
            // only serves the newest APK, so a held TV simply sees no update. The setup build always updates.
            // The owner's settings are read fresh with every check (every 30 minutes and on each start),
            // so a forced update or an update hold reaches TVs within half an hour, not with the film list.
            Remote.refresh(activity)
            val cap = Remote.hold
            if (cap > 0 && best > cap && current > 0 && !BuildConfig.SETUP && !Remote.mustUpdate() && !tester) best = current
            if (best > 0) {
                latest = best
                url = link
            }
            activity.runOnUiThread { done(if (best == 0) null else available) }
        }.start()
    }

    fun canInstall(ctx: Context): Boolean =
        Build.VERSION.SDK_INT < 26 || ctx.packageManager.canRequestPackageInstalls()

    /**
     * Explains how to let this app install updates. Some TVs (e.g. Grundig Google TV) send the
     * standard permission screen to a browser, so we show the path and open only the
     * main settings page, which every TV has.
     */
    fun askPermission(activity: Activity) {
        waitingForPermission = true
        Dialogs.message(
            activity, "Güncelleme izni gerekiyor",
            "LeXia'nın güncelleme kurabilmesi için bir kez izin vermen gerekiyor:\n\n" +
                "Ayarlar › Uygulamalar › Güvenlik ve kısıtlamalar › Bilinmeyen kaynaklar › LeXia Launcher'ı aç.\n\n" +
                "Sonra geri dön; güncelleme kendiliğinden başlar.",
            primary = "Ayarları aç", secondary = "Vazgeç",
            cancel = { waitingForPermission = false },
            onPrimary = { SystemSettings.open(activity, SystemSettings.Screen.ALL) }
        )
    }

    /**
     * Downloads and installs the newest build. [progress] gets status text on the UI thread.
     * Android then shows its own "Update this app?" dialog.
     */
    fun install(activity: Activity, auto: Boolean = false, progress: (String) -> Unit) {
        val link = url ?: return
        if (busy) return
        if (!canInstall(activity)) {
            askPermission(activity)
            return
        }
        waitingForPermission = false
        busy = true
        installNow = false
        val said: (String) -> Unit = { text -> status = text; progress(text) }
        said("İndiriliyor…")
        Thread {
            // A session made but not handed to Android is given up at once (it holds a 100 MB copy).
            var session = -1
            try {
                val apk = download(link, java.io.File(activity.cacheDir, "update.apk")) { pct -> activity.runOnUiThread { said("İndiriliyor %$pct") } }
                // An update that started by itself waits for the home screen: the install restarts LeXia,
                // which must not happen under a film started while it was downloading (at most 12 hours).
                if (auto) {
                    val until = System.currentTimeMillis() + 12 * 60 * 60 * 1000L
                    var homeSince = 0L
                    readyForHome = true
                    activity.runOnUiThread { said(READY_TEXT) }
                    try {
                        while (!installNow) {
                            val home = Glass.onHome && !com.nuvio.tv.LeXiaCinema.playing
                            homeSince = if (home) (if (homeSince == 0L) System.currentTimeMillis() else homeSince) else 0L
                            if (homeSince > 0 && System.currentTimeMillis() - homeSince >= 3_000L) break
                            if (System.currentTimeMillis() > until) throw NotHome()
                            Thread.sleep(1_000L)
                        }
                    } finally {
                        readyForHome = false
                    }
                    // No longer waiting: Ayarlar and the home screen stop saying "ana ekranda kurulacak".
                    status = "Kuruluyor…"
                    activity.runOnUiThread { said("Kuruluyor…") }
                }
                val installer = activity.packageManager.packageInstaller
                // Clear sessions left behind by earlier failed tries.
                for (old in installer.mySessions) {
                    try {
                        installer.abandonSession(old.sessionId)
                    } catch (e: Exception) {
                    }
                }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(activity.packageName)
                // Android 12+: an app that installed itself may update without the confirm dialog.
                if (Build.VERSION.SDK_INT >= 31) {
                    params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
                }
                val id = installer.createSession(params)
                session = id
                installer.openSession(id).use { s ->
                    s.openWrite("update.apk", 0, apk.length()).use { out ->
                        apk.inputStream().use { it.copyTo(out, 64 * 1024) }
                        s.fsync(out)
                    }
                    apk.delete()
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val intent = Intent(activity, InstallReceiver::class.java)
                    val pi = PendingIntent.getBroadcast(activity, id, intent, flags)
                    s.commit(pi.intentSender)
                }
                session = -1
                activity.runOnUiThread { said("Kuruluyor…") }
            } catch (e: Exception) {
                if (session >= 0) try {
                    activity.packageManager.packageInstaller.abandonSession(session)
                } catch (x: Exception) {
                }
                val why = why(e)
                activity.runOnUiThread {
                    said("Tekrar dene")
                    if (why != null) Glass.toast(activity, "Güncelleme indirilemedi: $why. Birkaç dakika sonra “Tekrar dene”ye bas.", long = true)
                }
            } finally {
                busy = false
                installNow = false
                // A failed or finished try leaves no 100 MB file behind.
                java.io.File(activity.cacheDir, "update.apk").delete()
            }
        }.start()
    }

    internal const val READY_TEXT = "Hazır · ana ekranda kurulacak"

    internal class ServerError(code: Int) : java.io.IOException("HTTP $code")

    /**
     * Downloads the APK fully into [target] (on disk: the APK is over 100 MB and a weak TV has too
     * little memory to hold it). Tries the given link, then the plain file on the other host and on
     * the site, then the link once more; a host sometimes answers 5xx for a while.
     */
    private fun download(link: String, target: java.io.File, percent: (Int) -> Unit): java.io.File {
        val file = if (link.endsWith("/apk/test.apk")) "/apk/test.apk" else "/apk/app.apk"
        val others = Net.hosts().map { it + file }.filter { it != link }
        return downloadFrom(listOf(link) + others + link, target, percent)
    }

    /** Wait before the last try (shorter in tests). */
    @Volatile internal var lastTryWaitMs = 3000L

    /** A real LeXia APK is far bigger; anything smaller is an error page or a cut file. */
    internal const val MIN_APK_BYTES = 1L shl 20

    /** Tries each address in turn; the first whole, real APK wins. */
    internal fun downloadFrom(tries: List<String>, target: java.io.File, percent: (Int) -> Unit): java.io.File {
        var last: Exception = java.io.IOException("download failed")
        for ((attempt, address) in tries.withIndex()) {
            if (attempt == tries.size - 1 && attempt > 0) Thread.sleep(lastTryWaitMs)
            var c: HttpURLConnection? = null
            try {
                c = URL(address).openConnection() as HttpURLConnection
                c.connectTimeout = 15000
                c.readTimeout = 30000
                // Only https: Java never follows a redirect from https to http, and a redirect to
                // another https host is fine because Android installs only an APK signed with
                // LeXia's own key over the installed one.
                c.instanceFollowRedirects = true
                c.setRequestProperty("User-Agent", "LeXia")
                val code = c.responseCode
                if (code != HttpURLConnection.HTTP_OK) throw ServerError(code)
                val total = c.contentLengthLong
                target.delete()
                var written = 0L
                java.io.FileOutputStream(target).buffered(256 * 1024).use { out -> c.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var shown = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        written = done
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct / 5 != shown) {
                                shown = pct / 5
                                percent(pct)
                            }
                        }
                    }
                } }
                if (total > 0 && written != total) throw java.io.IOException("short download")
                // A Wi-Fi sign-in page or a host's error page can come back as "200 OK": try the next host.
                if (!looksLikeApk(target)) throw java.io.IOException("not an APK")
                return target
            } catch (e: Exception) {
                last = e
                target.delete()
            } finally {
                c?.disconnect()
            }
        }
        throw last
    }

    /** At least [MIN_APK_BYTES] and starts like a zip file ("PK\u0003\u0004"), as every APK does. */
    internal fun looksLikeApk(file: java.io.File): Boolean {
        if (!file.isFile || file.length() < MIN_APK_BYTES) return false
        val head = ByteArray(4)
        val n = try { file.inputStream().use { it.read(head) } } catch (e: Exception) { -1 }
        return n == 4 && head[0] == 'P'.code.toByte() && head[1] == 'K'.code.toByte() &&
            head[2] == 3.toByte() && head[3] == 4.toByte()
    }

}
