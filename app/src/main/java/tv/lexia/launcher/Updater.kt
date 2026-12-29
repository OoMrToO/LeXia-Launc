package tv.lexia.launcher

import android.app.Activity
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import android.os.Handler
import android.os.Looper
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

    // Self-started tries of one build that ended with the old LeXia still here (no room, refused, "İptal").
    @Volatile private var triedBuild = 0
    @Volatile private var tries = 0
    @Volatile private var restsUntil = 0L

    /**
     * An update may begin by itself now. One that did not take was downloaded whole again at every return to the home
     * screen (29 Aralık); now it rests, longer each time. A newer build, or the owner's own press, does not wait.
     */
    fun mayBeginByItself(): Boolean = latest != triedBuild || android.os.SystemClock.elapsedRealtime() >= restsUntil

    private fun didNotTake(build: Int) {
        tries = if (build == triedBuild) tries + 1 else 1
        triedBuild = build
        restsUntil = android.os.SystemClock.elapsedRealtime() + restMs(tries)
    }

    /** A little under the half-hourly look at first (the line may only have dropped), then doubled up to half a day. */
    internal fun restMs(tries: Int): Long = (25 * 60_000L shl (tries - 1).coerceIn(0, 5)).coerceAtMost(12 * 3600_000L)

    /** What the update is doing now ("İndiriliyor %40", "Hazır · ana ekranda kurulacak"); empty when idle. */
    @Volatile var status = ""
        private set

    /** A self-started update that waited 12 hours without the home screen: not a download error. */
    internal class NotHome : java.io.IOException("not home")

    /** The TV has no room for the new version: no other address helps. */
    internal class NoSpace : java.io.IOException("no space")

    /** [e] means the storage is full: our own check, the disk's answer while writing, or the installer's. */
    internal fun noSpace(e: Throwable): Boolean = generateSequence(e) { it.cause }.take(8).any {
        it is NoSpace ||
            (it is android.system.ErrnoException && it.errno in listOf(android.system.OsConstants.ENOSPC, android.system.OsConstants.EDQUOT)) ||
            (it is java.io.IOException && NO_SPACE_TEXT.any { t -> it.message.orEmpty().contains(t, ignoreCase = true) })
    }

    /** "Failed to allocate … only … allocatable" is Android's installer refusing the copy. */
    private val NO_SPACE_TEXT = listOf("ENOSPC", "EDQUOT", "No space left", "Failed to allocate")

    /** The notice after a failed try; null when nothing went wrong ([NotHome]). */
    internal fun failedText(e: Exception): String? {
        val why = why(e) ?: return null
        return if (noSpace(e)) "Güncelleme kurulamadı: $why. Yer açıp “Tekrar dene”ye bas."
        else "Güncelleme indirilemedi: $why. Birkaç dakika sonra “Tekrar dene”ye bas."
    }

    /**
     * What a failed try tells the viewer; null for [NotHome] (nothing went wrong: it simply asks
     * again later, no "Bağlantı koptu" for an update that was never cut off).
     */
    internal fun why(e: Exception): String? = when {
        e is NotHome -> null
        noSpace(e) -> "TV'de yer yetersiz"
        e is ServerError -> "Sunucu şu an yanıt vermiyor"
        e is java.net.UnknownHostException -> "İnternet bağlantısı yok"
        e is java.net.SocketTimeoutException -> "Bağlantı çok yavaş"
        e is java.io.IOException -> if (e.message == "not an APK") "Sunucu yanlış dosya verdi" else "Bağlantı koptu"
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
     * The page that started an update, let go when it closes. The update itself goes on (up to 12
     * hours, waiting for the home screen), so its thread holds only this and the app: a home screen
     * made anew meanwhile does not leave the old one in memory.
     */
    internal class Screen(activity: Activity, progress: (String) -> Unit) : android.app.Application.ActivityLifecycleCallbacks {
        private val app = activity.application
        private val main = Handler(Looper.getMainLooper())
        @Volatile private var page: Activity? = activity
        @Volatile private var progress: ((String) -> Unit)? = progress

        init {
            if (activity.isDestroyed) close() else app.registerActivityLifecycleCallbacks(this)
        }

        /** [text] is the update's state from now on; the page shows it while it is there. */
        fun say(text: String) {
            status = text
            progress?.invoke(text)
        }

        fun post(work: () -> Unit) {
            main.post(work)
        }

        /** For a notice: the page itself, or the app once it is gone (Glass finds the page in front). */
        val context: Context get() = page ?: app

        /** The page closed, or the update is over. */
        fun close() {
            page = null
            progress = null
            app.unregisterActivityLifecycleCallbacks(this)
        }

        override fun onActivityDestroyed(a: Activity) {
            if (a === page) close()
        }

        override fun onActivityCreated(a: Activity, b: android.os.Bundle?) {}
        override fun onActivityStarted(a: Activity) {}
        override fun onActivityResumed(a: Activity) {}
        override fun onActivityPaused(a: Activity) {}
        override fun onActivityStopped(a: Activity) {}
        override fun onActivitySaveInstanceState(a: Activity, b: android.os.Bundle) {}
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
        val build = latest
        // The thread below uses only these two, never the page itself (see [Screen]).
        val app = activity.applicationContext
        val screen = Screen(activity, progress)
        screen.say("İndiriliyor…")
        Thread {
            // A session made but not handed to Android is given up at once (it holds a 100 MB copy).
            var session = -1
            var withHints = false
            try {
                val apk = download(link, java.io.File(app.cacheDir, "update.apk")) { pct -> screen.post { screen.say("İndiriliyor %$pct") } }
                val hints = SpeedHints.fetch(app, java.io.File(app.cacheDir, "update.dm"))
                // An update that started by itself waits for the home screen: the install restarts LeXia,
                // which must not happen under a film started while it was downloading (at most 12 hours).
                if (auto) {
                    val until = System.currentTimeMillis() + 12 * 60 * 60 * 1000L
                    var homeSince = 0L
                    readyForHome = true
                    screen.post { screen.say(READY_TEXT) }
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
                    screen.post { screen.say("Kuruluyor…") }
                }
                val installer = app.packageManager.packageInstaller
                // Clear sessions left behind by earlier failed tries.
                for (old in installer.mySessions) {
                    try {
                        installer.abandonSession(old.sessionId)
                    } catch (e: Exception) {
                    }
                }
                val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                params.setAppPackageName(app.packageName)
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
                    // The same name as the APK's, or Android does not see that they belong together.
                    if (hints != null) {
                        s.openWrite("update.dm", 0, hints.length()).use { out ->
                            hints.inputStream().use { it.copyTo(out) }
                            s.fsync(out)
                        }
                        withHints = true
                    }
                    apk.delete()
                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                    val intent = Intent(app, InstallReceiver::class.java).putExtra(SpeedHints.EXTRA, withHints)
                    val pi = PendingIntent.getBroadcast(app, id, intent, flags)
                    s.commit(pi.intentSender)
                }
                session = -1
                screen.post { screen.say("Kuruluyor…") }
            } catch (e: Exception) {
                if (withHints) SpeedHints.refused(app)
                if (session >= 0) try {
                    app.packageManager.packageInstaller.abandonSession(session)
                } catch (x: Exception) {
                }
                val failed = failedText(e)
                screen.post {
                    screen.say("Tekrar dene")
                    if (failed != null) Glass.toast(screen.context, failed, long = true)
                }
            } finally {
                // (One that takes closes LeXia: nobody comes back to read this.)
                if (auto) didNotTake(build)
                busy = false
                installNow = false
                // A failed or finished try leaves no 100 MB file behind.
                java.io.File(app.cacheDir, "update.apk").delete()
                java.io.File(app.cacheDir, "update.dm").delete()
                // After the last word above (posted before this) was said.
                screen.post { screen.close() }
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
        return downloadFrom(listOf(link) + others + link, target, percent = percent)
    }

    /** Wait before the last try (shorter in tests). */
    @Volatile internal var lastTryWaitMs = 3000L

    /** A real LeXia APK is far bigger; anything smaller is an error page or a cut file. */
    internal const val MIN_APK_BYTES = 1L shl 20

    /**
     * Tries each address in turn; the first whole, real APK wins. A file that cannot fit in the
     * [free] bytes of the disk is not begun, and a full disk ends the tries ([NoSpace]).
     */
    internal fun downloadFrom(
        tries: List<String>,
        target: java.io.File,
        free: () -> Long = { target.absoluteFile.parentFile?.usableSpace ?: 0L },
        percent: (Int) -> Unit
    ): java.io.File {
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
                // 0 is "not known", not "full": then the writing itself tells.
                val room = free()
                if (total > 0 && room in 1 until total) throw NoSpace()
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
                if (noSpace(e)) throw e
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
