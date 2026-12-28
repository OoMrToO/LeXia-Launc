package com.nuvio.tv

import androidx.compose.runtime.mutableStateOf
import androidx.media3.common.PlaybackException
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

    /**
     * An error at the start that the other engine would meet just the same: the file is not there, the server is busy or
     * does not answer. A refusal (401, 403) or a certificate ([secure]) is another matter: that one asks in its own way.
     */
    fun goneForBoth(errorCode: Int, httpStatus: Int?, secure: Boolean = false): Boolean = when {
        httpStatus != null -> httpStatus == 404 || httpStatus == 410 || httpStatus == 451 || LeXiaRescue.busyStatus(httpStatus)
        secure -> false
        else -> errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED ||
            errorCode == PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT ||
            errorCode == PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND
    }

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
 * A source keeps its engine when the trouble is the way to it. The player took any error at the start, and the third
 * failed try later, for a fault of its engine and went over to the other one (mpv), which did not reach the source
 * either and whose errors nobody hears after such a change: a wheel for ever, and a film without LeXia's sound once it
 * did go on (25, 28 Aralık). A fault of the picture, the sound or the file still brings the other engine, and what that
 * one says is heard.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
internal class LeXiaKeepEngine(private val controller: PlayerRuntimeController) : androidx.media3.exoplayer.analytics.AnalyticsListener {
    private var player: androidx.media3.exoplayer.ExoPlayer? = null
    private var url = ""
    /** The source on now has played. */
    var played = false
        private set
    /** The setting is on, and held off for now. */
    private var held = false

    /** The player now: its [exo] (null while the other engine plays), what it plays and whether it really does. */
    fun look(exo: androidx.media3.exoplayer.ExoPlayer?, mpv: Boolean, address: String, plays: Boolean) {
        if (address != url) { url = address; played = false }
        // Held off until [onPlayerError] has seen what it is: a source that is gone may say so before this one listens
        // to the new player, and a fault of the picture never comes that soon.
        if (!played && !mpv) holdOff()
        if (exo !== player) {
            player?.let { runCatching { it.removeAnalyticsListener(this) } }
            player = exo
            exo?.addAnalyticsListener(this)
        }
        if (mpv && (plays || controller.startupEngineFailoverTriggered)) {
            // It took over: from now on its errors are told, and it does not go back to the one that could not.
            controller.startupEngineFailoverTriggered = false
            holdOff()
        }
        if (!plays) return
        played = true
        if (!mpv) giveBack()
    }

    /** Comes before the player's own handling of the same error. */
    override fun onPlayerError(eventTime: androidx.media3.exoplayer.analytics.AnalyticsListener.EventTime, error: PlaybackException) {
        val causes = generateSequence<Throwable>(error) { it.cause }.take(8).toList()
        val status = causes.firstNotNullOfOrNull { it as? androidx.media3.datasource.HttpDataSource.InvalidResponseCodeException }?.responseCode
        val hold = if (played) LeXiaLineBack.ofLine(error.errorCode, status)
            else LeXiaLineBack.goneForBoth(error.errorCode, status, causes.any { it is javax.net.ssl.SSLException })
        if (hold) holdOff() else giveBack()
    }

    private fun holdOff() {
        if (!controller.autoSwitchInternalPlayerOnErrorEnabled) return
        held = true
        controller.autoSwitchInternalPlayerOnErrorEnabled = false
    }

    /** As the setting says. */
    private fun giveBack() {
        if (held) controller.autoSwitchInternalPlayerOnErrorEnabled = true
        held = false
    }
}
