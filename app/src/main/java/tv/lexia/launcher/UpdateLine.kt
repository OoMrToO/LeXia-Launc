package tv.lexia.launcher

import android.app.Activity

/** The update as one line and one key: where it stands ([text]) and what OK does ([press]). For Ayarlar and the home screen's side panel; [changed] draws the line again. */
internal class UpdateLine(private val a: Activity, private val changed: () -> Unit) {
    private var state = ""

    val text: String get() = when {
        Updater.readyForHome && state != INSTALLING -> "${Updater.READY_TEXT}  ·  Şimdi kur"
        // While downloading/installing (or after a failure) show the progress here too.
        Updater.busy && state.isEmpty() -> Updater.status.ifEmpty { "İndiriliyor…" }
        state.isNotEmpty() && !state.startsWith("Yeni sürüm") -> state
        Updater.available -> "Yeni sürüm #${Updater.latest}  ·  Kur"
        Updater.latest > 0 -> "Güncel"
        else -> "Sürüm ${Updater.current}"
    }

    private fun say(s: String) {
        state = s
        changed()
    }

    fun press() {
        if (Updater.busy) {
            // A self-started update waits for the home screen: OK here installs it now. While it
            // downloads, its progress is shown instead of nothing happening (20 Aralık denetimi).
            if (Updater.installWaiting()) say(INSTALLING) else say(Updater.status.ifEmpty { "İndiriliyor…" })
            return
        }
        if (Updater.available) {
            Updater.install(a) { say(it) }
            return
        }
        say("Denetleniyor…")
        Updater.check(a) { newer ->
            say(when (newer) { null -> "Bağlantı yok"; true -> "Yeni sürüm #${Updater.latest}  ·  Kur"; false -> "Güncel" })
        }
    }

    private companion object { const val INSTALLING = "Kuruluyor…" }
}
