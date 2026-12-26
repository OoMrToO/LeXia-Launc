package com.nuvio.tv

import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.nuvio.tv.ui.screens.player.PlayerRuntimeController

/**
 * The line went while a film played, not the source: the player had tried twice, for some seconds, and
 * then said "Bu kaynak açılmadı" for good (25 Aralık), under it "gelince film sürecek", which nothing
 * did. Now the page says so and waits, and the same source goes on from the same minute once it
 * answers ([LeXiaRescueRunner]). Not a change of the source: one the viewer chose goes on too.
 */
object LeXiaLineBack {
    enum class Wait {
        NO,
        /** The TV has no internet. */
        LINE,
        /** The TV thinks it has, but the source does not answer (a modem without internet; the source's server away). */
        SOURCE
    }

    /** What the film stands and waits for, for the card over it. */
    val waiting = mutableStateOf(Wait.NO)

    /** An error of the way to the source, which may pass ("… [ERROR_CODE_IO_NETWORK_CONNECTION_FAILED]"); not of the link or the file. */
    fun ofLine(error: String?): Boolean {
        val e = error.orEmpty()
        HTTP.find(e)?.let { return LeXiaRescue.busyStatus(it.groupValues[1].toInt()) }
        return WAY.containsMatchIn(e)
    }

    /** The same of the player's own error. */
    fun ofLine(errorCode: Int, httpStatus: Int?): Boolean =
        LeXiaRetry.kind(errorCode, httpStatus).let { it == LeXiaRetry.Kind.NETWORK || it == LeXiaRetry.Kind.HTTP_BUSY }

    private val HTTP = Regex("""^HTTP (\d{3})\b""")
    private val WAY = Regex("NETWORK_CONNECTION_(FAILED|TIMEOUT)|IO_UNSPECIFIED|ERROR_CODE_TIMEOUT|time[d ]*out|unable to resolve|" +
        "failed to connect|connection (reset|refused|abort|closed)|unexpected end of stream", RegexOption.IGNORE_CASE)

    /** The wait before look number [n] (0 = the first) at a source that did not answer: 3 s, 5, 8, 12, then 20. */
    fun lookMs(n: Int): Long = LOOKS[n.coerceIn(0, LOOKS.lastIndex)]
    private val LOOKS = longArrayOf(3_000L, 5_000L, 8_000L, 12_000L, 20_000L)

    /** Without internet nothing is asked of anyone: only whether it is back. */
    const val LINE_MS = 2_000L
    /** So many times it answered and still did not play: it is the source after all. */
    const val MAX_FRUITLESS = 3
    /** So many times in a row its link was refused: it died meanwhile. */
    const val MAX_REFUSED = 3
}

/**
 * A source that has played keeps its engine when the line goes. The player took the third failed try for a fault of
 * its engine and went over to the other one (mpv), which did not reach the source either and tells no error after such
 * a change: a wheel for ever, and a film without LeXia's sound once it did go on (25 Aralık). A fault of the picture
 * or the sound still brings the other engine, as does a source that never played.
 */
internal class LeXiaKeepEngine(private val controller: PlayerRuntimeController) : Player.Listener {
    private var player: Player? = null
    private var url = ""
    private var played = false
    /** The setting as it was, while it is held off. */
    private var setting: Boolean? = null

    /** The player now: its [exo] (null while the other engine plays), what it plays and whether it really does. */
    fun look(exo: Player?, mpv: Boolean, address: String, plays: Boolean) {
        if (address != url) { url = address; played = false; giveBack() }
        if (exo !== player) {
            player?.let { runCatching { it.removeListener(this) } }
            player = exo
            exo?.addListener(this)
        }
        if (!plays) return
        played = true
        if (mpv) {
            // It took over and plays: from now on its errors are told, and it does not go back to the one that could not.
            controller.startupEngineFailoverTriggered = false
            holdOff()
        } else giveBack()
    }

    // The player's own listener came first: this is for the try after this one.
    override fun onPlayerError(error: PlaybackException) {
        if (!played) return
        val status = (error.cause as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException)?.responseCode
        if (LeXiaLineBack.ofLine(error.errorCode, status)) holdOff() else giveBack()
    }

    private fun holdOff() {
        if (setting == null) setting = controller.autoSwitchInternalPlayerOnErrorEnabled
        controller.autoSwitchInternalPlayerOnErrorEnabled = false
    }

    /** Another source, or the film plays: as the setting says. */
    fun giveBack() {
        setting?.let { controller.autoSwitchInternalPlayerOnErrorEnabled = it }
        setting = null
    }
}
