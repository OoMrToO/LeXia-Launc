package tv.lexia.launcher

import android.media.MediaCodecList
import android.net.Uri
import android.os.Build
import androidx.media3.common.C as MediaC
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.IOException

/** A release date alone cannot establish that a film is still showing in cinemas. */
internal enum class TrailerReleasePhase { UPCOMING, RELEASES_TODAY, PAST_OR_UNKNOWN }

internal fun trailerReleasePhase(daysUntil: Int?): TrailerReleasePhase = when {
    daysUntil == null || daysUntil < 0 -> TrailerReleasePhase.PAST_OR_UNKNOWN
    daysUntil == 0 -> TrailerReleasePhase.RELEASES_TODAY
    else -> TrailerReleasePhase.UPCOMING
}

/**
 * Fetches a YouTube stream in pieces. YouTube slows a stream that is asked for in one go down to
 * a trickle, but serves pieces named in the address ("&range=0-10485759") at full speed. Other
 * addresses (an HLS list, subtitles) pass through untouched.
 */
@UnstableApi
internal class YouTubeChunkedDataSource(private val http: DefaultHttpDataSource) : DataSource {

    class Factory(private val userAgent: String) : DataSource.Factory {
        override fun createDataSource(): DataSource = YouTubeChunkedDataSource(
            DefaultHttpDataSource.Factory()
                .setUserAgent(userAgent)
                .setConnectTimeoutMs(12_000)
                .setReadTimeoutMs(15_000)
                .setAllowCrossProtocolRedirects(true)
                .createDataSource()
        )
    }

    private var chunked = false
    private var spec: DataSpec? = null
    private var position = 0L
    /** One past the last byte wanted. */
    private var end = 0L
    private var chunkLeft = 0L
    private var emptyChunks = 0

    override fun addTransferListener(transferListener: TransferListener) = http.addTransferListener(transferListener)

    override fun open(dataSpec: DataSpec): Long {
        val uri = dataSpec.uri
        val total = uri.getQueryParameter("clen")?.toLongOrNull() ?: 0L
        chunked = uri.host.orEmpty().endsWith("googlevideo.com") && total > 0L && uri.getQueryParameter("range") == null
        if (!chunked) return http.open(dataSpec)
        spec = dataSpec
        position = dataSpec.position
        if (position > total) throw IOException("Position $position is past the end of the stream ($total)")
        end = if (dataSpec.length == MediaC.LENGTH_UNSET.toLong()) total else minOf(total, position + dataSpec.length)
        chunkLeft = 0L
        emptyChunks = 0
        if (position < end) openChunk()
        return end - dataSpec.position
    }

    private fun openChunk() {
        val whole = spec ?: throw IOException("Stream is not open")
        val last = minOf(position + CHUNK_BYTES, end) - 1
        val piece = whole.uri.buildUpon().appendQueryParameter("range", "$position-$last").build()
        http.open(DataSpec.Builder().setUri(piece).setHttpRequestHeaders(whole.httpRequestHeaders).build())
        chunkLeft = last - position + 1
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (!chunked) return http.read(buffer, offset, length)
        if (length == 0) return 0
        if (position >= end) return MediaC.RESULT_END_OF_INPUT
        if (chunkLeft == 0L) {
            http.close()
            openChunk()
        }
        val count = http.read(buffer, offset, minOf(length.toLong(), chunkLeft).toInt())
        if (count == MediaC.RESULT_END_OF_INPUT) {
            // The piece came short. The next read asks again from here; a server that keeps
            // sending nothing is an error, not an endless loop.
            if (++emptyChunks > 3) throw IOException("YouTube sent an empty piece of the stream")
            chunkLeft = 0L
            return 0
        }
        if (count > 0) emptyChunks = 0
        position += count
        chunkLeft -= count
        return count
    }

    override fun getUri(): Uri? = if (chunked) spec?.uri else http.uri

    override fun getResponseHeaders(): Map<String, List<String>> = http.responseHeaders

    override fun close() {
        http.close()
        spec = null
        chunked = false
    }

    private companion object {
        const val CHUNK_BYTES = 10L * 1024 * 1024
    }
}

/** Which picture formats this TV plays well enough for a trailer. */
/**
 * How much of a trailer is fetched ahead. The player's own default keeps up to 128 MB of picture
 * in memory: a 2K trailer filled it, the TV ran out of memory and Android closed LeXia (TV photo,
 * 13 Aralık: "Bellek yetmedi, 252 MB"). Here at most [BYTES] (about 20 seconds of 2K), enough to
 * ride over a slow moment of the internet; after a stall it waits a little longer before going
 * on, so it does not stop again a second later; stopped again and again, longer each time ([afterStall]).
 */
@UnstableApi
internal object TrailerBuffer {
    const val BYTES = 24 * 1024 * 1024

    /** Seconds gathered after a trailer's [stall]th stop: 4, 8, then 12 (always under the 15 it keeps loading to). */
    fun afterStall(stall: Int): Int = 4 * stall.coerceIn(1, 3)

    fun control(): androidx.media3.exoplayer.DefaultLoadControl = Control()

    private class Control : androidx.media3.exoplayer.DefaultLoadControl(
        androidx.media3.exoplayer.upstream.DefaultAllocator(true, androidx.media3.common.C.DEFAULT_BUFFER_SEGMENT_SIZE),
        15_000, 30_000, 2_000, 4_000, BYTES, false, 0, false
    ) {
        private var stalls = 0
        private var stalled = false

        /** Another trailer in the same player begins afresh. */
        override fun onPrepared(playerId: androidx.media3.exoplayer.analytics.PlayerId) {
            super.onPrepared(playerId)
            stalls = 0
            stalled = false
        }

        override fun shouldStartPlayback(parameters: androidx.media3.exoplayer.LoadControl.Parameters): Boolean {
            if (parameters.rebuffering && !stalled) {
                stalled = true
                stalls++
            }
            if (!super.shouldStartPlayback(parameters)) return false
            // Its memory full: no more comes, so nothing more is waited for.
            val full = allocator.totalBytesAllocated >= BYTES
            if (stalled && !full && parameters.bufferedDurationUs < afterStall(stalls) * 1_000_000L) return false
            stalled = false
            return true
        }
    }
}

internal object TrailerDecoders {
    private val answers = HashMap<String, Boolean>()

    /** The TV shows HDR (HDR10, HLG or Dolby Vision): trailers come in HDR where YouTube has it. */
    fun screenHdr(activity: android.app.Activity): Boolean = try {
        @Suppress("DEPRECATION")
        val types = activity.windowManager.defaultDisplay.hdrCapabilities?.supportedHdrTypes
        types != null && types.isNotEmpty() && canDecode("vp9")
    } catch (_: Exception) {
        false
    }

    /** [codec] is "avc1", "vp9" or "av01". H.264 plays everywhere; the others only with the TV's own chip. */
    fun canDecode(codec: String): Boolean = synchronized(answers) {
        answers.getOrPut(codec) {
            when (codec) {
                "avc1" -> true
                "vp9" -> hasHardwareDecoder("video/x-vnd.on2.vp9")
                "av01" -> hasHardwareDecoder("video/av01")
                else -> false
            }
        }
    }

    /**
     * The TV's chip plays a [codec] picture of [width]×[height] (2K, 4K): a size its decoder does not
     * take is never asked for, so "4K" in Ayarlar is 4K wherever the TV can play it, else the
     * sharpest it can. A decoder that does not say what it takes is believed.
     */
    fun fits(codec: String, width: Int, height: Int): Boolean = synchronized(answers) {
        val mime = when (codec) { "avc1" -> "video/avc"; "vp9" -> "video/x-vnd.on2.vp9"; "av01" -> "video/av01"; else -> return@synchronized false }
        answers.getOrPut("$codec:${width}x$height") {
            try {
                MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
                    !info.isEncoder && info.supportedTypes.any { it.equals(mime, true) } &&
                        (codec == "avc1" || if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                        else !info.name.startsWith("OMX.google.", true) && !info.name.startsWith("c2.android.", true)) &&
                        (info.getCapabilitiesForType(mime).videoCapabilities?.let { c ->
                            c.isSizeSupported(width, height) || c.isSizeSupported(height, width)
                        } ?: true)
                }
            } catch (_: Exception) {
                true
            }
        }
    }

    /** "4K", "2K", "1080p", "720p" for a picture [width] wide (a wide film's 4K is 3840×1608: the width tells). */
    fun label(width: Int, height: Int): String = when {
        width >= 3400 || height >= 2000 -> "4K"
        width >= 2400 || height >= 1400 -> "2K"
        width >= 1800 || height >= 1000 -> "1080p"
        width >= 1200 || height >= 700 -> "720p"
        height > 0 -> "${height}p"
        else -> ""
    }

    fun hasHardwareDecoder(mime: String): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { info ->
            !info.isEncoder && info.supportedTypes.any { it.equals(mime, true) } &&
                if (Build.VERSION.SDK_INT >= 29) info.isHardwareAccelerated
                else !info.name.startsWith("OMX.google.", true) && !info.name.startsWith("c2.android.", true)
        }
    } catch (_: Exception) {
        false
    }
}
