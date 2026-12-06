// LeXia: not Nuvio code. Readies the player before a source is chosen.
package com.nuvio.tv

import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.mediacodec.MediaCodecUtil
import com.nuvio.tv.ui.screens.player.PlayerPlaybackNetworking
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * "Kaynak sayfası açılınca oynatıcı ve siteye bağlantı önceden hazırlansın": while the viewer looks
 * at the sources, the player's network client is made and the TV's video decoders are listed (the
 * first film of a run waits less), and the likely source's site is reached ahead (name lookup and
 * secure handshake), on the very connection pool the player then takes it from.
 */
object LeXiaWarmUp {
    private val playerReady = AtomicBoolean(false)
    private val reached = ConcurrentHashMap<String, Long>()
    private const val AGAIN_MS = 60_000L

    /** Once per run of the app; in the background. */
    @OptIn(UnstableApi::class)
    fun player() {
        if (!playerReady.compareAndSet(false, true)) return
        Thread {
            try {
                PlayerPlaybackNetworking.createHttpClient()
                for (mime in listOf(MimeTypes.VIDEO_H264, MimeTypes.VIDEO_H265, MimeTypes.AUDIO_AAC, MimeTypes.AUDIO_E_AC3)) {
                    try { MediaCodecUtil.getDecoderInfos(mime, false, false) } catch (_: Exception) {}
                }
            } catch (_: Throwable) {
            }
        }.apply { priority = Thread.MIN_PRIORITY }.start()
    }

    /**
     * [url]'s site reached ahead with a bodiless request (HEAD, the source's own headers), its
     * redirects followed: the open connection waits in the pool for the player. Once a minute a site.
     */
    fun site(url: String, headers: Map<String, String>) {
        val address = url.toHttpUrlOrNull() ?: return
        val now = SystemClock.elapsedRealtime()
        val last = reached[address.host]
        if (last != null && now - last < AGAIN_MS) return
        reached[address.host] = now
        Thread {
            try {
                val request = Request.Builder().url(address).head().build()
                PlayerPlaybackNetworking.createHttpClient(headers).newCall(request).execute().close()
            } catch (_: Exception) {
            }
        }.start()
    }
}
