package tv.lexia.launcher

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The last source that did not open because a header stayed at home ([com.nuvio.tv.LeXiaWithheld]),
 * for Ayarlar › Hakkında › Son hata. Its own file: the crash records stay as they are.
 */
internal object WithheldRecord {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_withheld.txt")

    /** Not for the screen's own thread. */
    fun write(ctx: Context, text: String) {
        val time = SimpleDateFormat("d MMMM HH:mm", Locale("tr", "TR")).format(Date())
        file(ctx).writeText("$time  ·  #${BuildConfig.BUILD_NO}\n\n$text")
    }

    fun read(ctx: Context): String? = try { file(ctx).takeIf { it.exists() }?.readText() } catch (_: Exception) { null }

    fun exists(ctx: Context) = file(ctx).exists()

    fun delete(ctx: Context) { file(ctx).delete() }
}
