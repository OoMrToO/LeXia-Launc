package tv.lexia.launcher

import android.app.Application
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Keeps the last crash on the device so it can be read in Settings › Hakkında. */
class App : Application() {
    private val kept = Kept { super.getSharedPreferences(it, MODE_PRIVATE) }

    /** LeXia's files, and the player's: written without the screen waiting for the disk ([Kept]). Everybody asks here, never a page. */
    override fun getSharedPreferences(name: String?, mode: Int): android.content.SharedPreferences =
        if (Kept.ours(name) && mode == MODE_PRIVATE) kept.of(name!!) else super.getSharedPreferences(name, mode)

    /**
     * The TV runs short of memory: pictures are given back in steps (Perf.keepFor), the shared
     * cache and the pages' own ones alike, before Android starts closing things.
     */
    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        Perf.trim(level)
    }

    override fun onLowMemory() {
        super.onLowMemory()
        Perf.trimTo(0f)
    }

    override fun onCreate() {
        super.onCreate()
        Opening.due = true
        // First: the picture caches and threads are sized from what this TV can afford.
        Perf.init(this)
        // The day's film list starts being read now, while the home screen is built (PickFile).
        PickFile.warm(this)
        // The posters' TR and quality corners (two small files) before the first poster asks for them.
        Thread { TrMarks.warm(this) }.start()
        // The TV's apps too, so the home screen's first look at them does not wait for it.
        Apps.refresh(this)
        Guard.started(this)
        // Before any page reads a title's key: the kept titles, under one lasting key each.
        TitleIds.init(this)
        // The pictures chosen by hand, before the first title is drawn.
        Looks.init(Prefs(this))
        Logos.init(Prefs(this))
        // The daily file of Turkish summaries and tags, and what this TV asked Gemini itself.
        // Then the taste profile (it uses those tags): the home screen asks for it as its first films are
        // chosen, and with none worked out yet it was computed there, on the main thread, at every start.
        val self = this
        Smart.init(this) { Perf.later("taste-warm") { Taste.cached(self) } }
        // An app installed or removed: the app list is read again (it is kept for 30 s otherwise).
        try {
            val f = android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_PACKAGE_ADDED)
                addAction(android.content.Intent.ACTION_PACKAGE_REMOVED)
                addAction(android.content.Intent.ACTION_PACKAGE_CHANGED)
                addAction(android.content.Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) = Apps.forget()
            }
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, android.content.Context.RECEIVER_EXPORTED) else registerReceiver(r, f)
        } catch (_: Throwable) {
        }
        Unplugged.init(this)
        // Switched off by hand: a sleep timer still running was for this evening.
        try {
            val r = object : android.content.BroadcastReceiver() {
                override fun onReceive(c: android.content.Context, i: android.content.Intent) = Sleep.screenOff()
            }
            val f = android.content.IntentFilter(android.content.Intent.ACTION_SCREEN_OFF)
            if (android.os.Build.VERSION.SDK_INT >= 33) registerReceiver(r, f, android.content.Context.RECEIVER_NOT_EXPORTED) else registerReceiver(r, f)
        } catch (_: Throwable) {
        }
        // Why LeXia closed last time (a native crash or a frozen page never reaches the handler below).
        ExitReason.read(this)
        // Before anything goes online: the DNS chosen in Ayarlar › Hız ve bakım.
        com.nuvio.tv.LeXiaDns.mode = Prefs(this).dnsMode
        com.nuvio.tv.LeXiaImages.install(this)
        Net.diskCache = File(cacheDir, "img")
        StreailerTrailers.init(this)
        YouTubeStreams.init(this)
        // The player asks LeXia's subtitle add-ons itself once the film runs (OpenSubtitles when
        // none has Turkish): a film without subtitles gets them without searching.
        val app = this
        com.nuvio.tv.LeXiaNuvio.subtitleSource = { type, videoId ->
            SubtitleCache.get(MediaAddonRepository(app), type, videoId).mapIndexed { i, s ->
                com.nuvio.tv.domain.model.Subtitle(
                    id = "lexia-addon-$i",
                    url = s.url,
                    lang = s.language.ifBlank { "und" },
                    addonName = s.label.ifBlank { "Altyazı" },
                    addonLogo = null
                )
            }
        }
        // Closed by Android in the middle of a film: Ayarlar's own sound comes back.
        Perf.later("titleLook") { com.nuvio.tv.LeXiaTitleLook.settle(app) }
        // Off the main thread: a crash from last time, and the setup build's "I was opened".
        Thread {
            Remote.sendCrash(this)
            if (BuildConfig.SETUP) Remote.ping(this)
        }.start()
        // Hatadan öğrenme: the page on screen is known to the crash shield; one that crashed twice
        // lately opens in light mode (the others keep the owner's choice).
        registerActivityLifecycleCallbacks(object : ActivityLifecycleCallbacks {
            override fun onActivityResumed(a: android.app.Activity) {
                Guard.page = a.javaClass.simpleName
                Perf.later("page-note") { ExitReason.note(app, Guard.page) }
                if (a is com.nuvio.tv.LeXiaPlayerActivity) FilmRoom.opened(a)
                Glass.front(a)
                // Also light where this TV draws the page slowly (Smooth measures it while it is used).
                Smooth.dress(a, Guard.page)
                Smooth.watch(a, Guard.page)
                PageSaver.resumed(a)
                FocusGuard.install(a)
            }
            override fun onActivityCreated(a: android.app.Activity, b: android.os.Bundle?) {
                Guard.page = a.javaClass.simpleName
                if (Guard.fragile(a, Guard.page) || Smooth.slow(a, Guard.page)) Smooth.dress(a, Guard.page)
            }
            override fun onActivityStarted(a: android.app.Activity) {}
            override fun onActivityPaused(a: android.app.Activity) {
                Glass.away(a)
                Smooth.stop()
                PageSaver.paused(a)
            }
            override fun onActivityStopped(a: android.app.Activity) {}
            override fun onActivitySaveInstanceState(a: android.app.Activity, b: android.os.Bundle) {}
            override fun onActivityDestroyed(a: android.app.Activity) {}
        })
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            // A fault in a background job (a list read, a picture, an add-on's odd answer) ends only
            // that job: the launcher stays on screen. It is written down apart (last_background_fault.txt).
            // The screen's own thread and memory errors (Error) end the app as before.
            if (t !== android.os.Looper.getMainLooper().thread && e is Exception) {
                try {
                    val sw = StringWriter()
                    e.printStackTrace(PrintWriter(sw))
                    val lines = sw.toString().lines().take(40).joinToString("\n")
                    val time = SimpleDateFormat("d MMMM HH:mm", Locale("tr", "TR")).format(Date())
                    // Its own file: the home screen's "LeXia az önce kapandı" is only for a real close.
                    File(filesDir, "last_background_fault.txt").writeText("$time  ·  #${BuildConfig.BUILD_NO}\n\n$lines")
                } catch (x: Throwable) {
                }
                return@setDefaultUncaughtExceptionHandler
            }
            try {
                val sw = StringWriter()
                e.printStackTrace(PrintWriter(sw))
                val lines = sw.toString().lines().take(40).joinToString("\n")
                val time = SimpleDateFormat("d MMMM HH:mm", Locale("tr", "TR")).format(Date())
                crashFile(this).writeText("$time  ·  #${BuildConfig.BUILD_NO}\n\n$lines")
            } catch (x: Throwable) {
            }
            Guard.crashed(this)
            previous?.uncaughtException(t, e)
        }
    }

    companion object {
        fun crashFile(app: android.content.Context) = File(app.filesDir, "last_crash.txt")
    }
}
