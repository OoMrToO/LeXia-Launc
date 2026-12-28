package tv.lexia.launcher

import android.app.ActivityManager
import android.app.ApplicationExitInfo
import android.content.Context
import android.os.Build
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Why LeXia closed last time, as Android itself saw it (Android 11 and later). A crash in native
 * code (a provider's script engine, the video decoder), a page that stopped answering, or
 * memory running out while LeXia was on screen does not reach the app's own crash handler: it is
 * written to the crash file from here, so the owner's photo of it says what to fix.
 */
object ExitReason {
    /** The last exit, read once at start. Null before Android 11 or when there is none. */
    @Volatile var last: Last? = null
        private set

    /** [codeCrash]: the code itself broke (a provider's script can cause it); a freeze or no memory is not that. */
    class Last(val at: Long, val crashed: Boolean, val codeCrash: Boolean = false)

    /**
     * What is on screen now ("Film oynuyordu"), left with Android: it comes back with the reason LeXia closed for, so
     * the owner's photo says where the memory ran out (28 Aralık: it said only how much). Off the main thread.
     */
    fun note(ctx: Context, page: String) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).setProcessStateSummary(page.take(100).toByteArray())
        } catch (_: Throwable) {
        }
    }

    /** A page's class name in the owner's words. */
    internal fun said(page: String): String = when (page) {
        "" -> ""
        "MainActivity" -> "Ana ekrandaydı"
        "LeXiaPlayerActivity", "PlayerActivity" -> "Film oynuyordu"
        "TrailerActivity" -> "Fragman oynuyordu"
        "MediaSourcePickerActivity" -> "Kaynak sayfasındaydı"
        "DetailActivity" -> "Film sayfasındaydı"
        "ExploreActivity" -> "Keşfet'teydi"
        "SaverActivity" -> "Ekran koruyucudaydı"
        "SettingsActivity" -> "Ayarlar'daydı"
        else -> "Sayfa: ${page.removeSuffix("Activity")}"
    }

    fun read(ctx: Context) {
        if (Build.VERSION.SDK_INT < 30) return
        try {
            val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val e = am.getHistoricalProcessExitReasons(ctx.packageName, 0, 1).firstOrNull() ?: return
            val shown = e.importance <= ActivityManager.RunningAppProcessInfo.IMPORTANCE_VISIBLE
            val crashed = when (e.reason) {
                ApplicationExitInfo.REASON_CRASH, ApplicationExitInfo.REASON_CRASH_NATIVE, ApplicationExitInfo.REASON_ANR -> true
                ApplicationExitInfo.REASON_LOW_MEMORY, ApplicationExitInfo.REASON_EXCESSIVE_RESOURCE_USAGE -> shown
                else -> false
            }
            last = Last(e.timestamp, crashed, e.reason == ApplicationExitInfo.REASON_CRASH_NATIVE || e.reason == ApplicationExitInfo.REASON_CRASH)
            // A plain crash the app's own handler wrote already.
            if (!crashed || e.reason == ApplicationExitInfo.REASON_CRASH) return
            val p = Prefs(ctx)
            if (e.timestamp <= p.exitSeen) return
            p.exitSeen = e.timestamp
            val what = when (e.reason) {
                ApplicationExitInfo.REASON_CRASH_NATIVE -> "LeXia'nın bir parçası çöktü"
                ApplicationExitInfo.REASON_ANR -> "Sayfa yanıt vermedi (donma)"
                ApplicationExitInfo.REASON_LOW_MEMORY -> "Bellek yetmedi"
                else -> "TV'yi fazla zorladı"
            }
            val time = SimpleDateFormat("d MMMM HH:mm", Locale("tr", "TR")).format(Date(e.timestamp))
            val about = e.description.orEmpty()
            val ofTv = Perf.totalMb.takeIf { it > 0 }?.let { "  ·  TV'nin belleği: $it MB" }.orEmpty()
            val mb = if (e.pss > 0) "Bellek: ${e.pss / 1024} MB$ofTv" else ""
            val where = said(e.processStateSummary?.toString(Charsets.UTF_8).orEmpty())
            val trace = if (e.reason == ApplicationExitInfo.REASON_ANR) anrMain(e) else ""
            val text = listOf("$time  ·  #${BuildConfig.BUILD_NO}", what, where, about, mb, trace).filter { it.isNotBlank() }.joinToString("\n\n")
            App.crashFile(ctx).writeText(text)
        } catch (_: Throwable) {
        }
    }

    /** The main thread's lines of an ANR trace: where the page was stuck. */
    private fun anrMain(e: ApplicationExitInfo): String = try {
        val lines = e.traceInputStream?.bufferedReader()?.use { r -> r.lineSequence().take(4000).toList() }.orEmpty()
        val start = lines.indexOfFirst { it.startsWith("\"main\"") }
        if (start < 0) "" else lines.drop(start).takeWhile { it.isNotBlank() }.filter { "at " in it }.take(25).joinToString("\n") { it.trim() }
    } catch (_: Throwable) {
        ""
    }
}
