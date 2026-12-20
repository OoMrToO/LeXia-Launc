package com.nuvio.tv

import androidx.media3.common.PlaybackException

/**
 * When the player tries the same source again, and how long it waits first (20 Aralık).
 *
 * Nuvio's retry waited a fixed 1.5 s and also retried errors that can only come back the same
 * (a file that is not there, a picture this TV cannot decode, a link refused for good): the viewer
 * then waited two retries before the next source was tried. Here the error is sorted first:
 * - [Kind.NETWORK], [Kind.HTTP_BUSY], [Kind.HICCUP]: worth another try, the wait doubles each time
 *   (1 s, 2 s, 4 s… up to [MAX_BACKOFF_MS]); a busy server's own Retry-After is honoured, capped so
 *   the viewer never stares at a spinner for long ([MAX_BUSY_WAIT_MS]).
 * - [Kind.HTTP_DEAD], [Kind.MISSING], [Kind.UNSUPPORTED]: the same request fails the same way, so
 *   no retry: the next source (or the error) comes at once.
 * - [Kind.DECODER]: a decoder that failed to start or stopped can be a passing state of the TV's
 *   hardware (after pause, after another app used it), so it keeps Nuvio's retry.
 *
 * Plain Kotlin, no clock and no player: tested without a TV (app/src/test PlaybackRetryTest).
 */
object LeXiaRetry {

    enum class Kind { NETWORK, HTTP_BUSY, HTTP_DEAD, MISSING, UNSUPPORTED, CONTENT, DECODER, AUDIO, DRM, HICCUP, OTHER }

    const val BASE_BACKOFF_MS = 1_000L
    const val MAX_BACKOFF_MS = 8_000L
    const val MAX_BUSY_WAIT_MS = 10_000L

    /** HTTP statuses that a second try of the same request gets again. */
    fun permanentHttp(code: Int): Boolean =
        code == 400 || code == 401 || code == 403 || code == 404 || code == 410 || code == 426 || code == 451

    /**
     * What kind of failure [errorCode] (a [PlaybackException] code) is; [httpStatus] when the server
     * answered; [unexpectedCause]: the cause of an unspecified error was an IllegalStateException
     * or NullPointerException (a passing glitch inside the player, Nuvio retried those too).
     */
    fun kind(errorCode: Int, httpStatus: Int? = null, unexpectedCause: Boolean = false): Kind = when (errorCode) {
        PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS -> when {
            httpStatus == null -> Kind.HTTP_BUSY
            permanentHttp(httpStatus) -> Kind.HTTP_DEAD
            else -> Kind.HTTP_BUSY
        }
        PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
        PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
        PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE -> Kind.NETWORK
        PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND,
        PlaybackException.ERROR_CODE_IO_NO_PERMISSION,
        PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED -> Kind.MISSING
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_MALFORMED,
        PlaybackException.ERROR_CODE_PARSING_CONTAINER_UNSUPPORTED,
        PlaybackException.ERROR_CODE_PARSING_MANIFEST_UNSUPPORTED -> Kind.CONTENT
        PlaybackException.ERROR_CODE_DECODER_INIT_FAILED,
        PlaybackException.ERROR_CODE_DECODING_FAILED -> Kind.DECODER
        PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES,
        PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED -> Kind.UNSUPPORTED
        PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED,
        PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED -> Kind.AUDIO
        PlaybackException.ERROR_CODE_UNSPECIFIED -> if (unexpectedCause) Kind.HICCUP else Kind.OTHER
        else -> if (errorCode in 6000..6999) Kind.DRM else Kind.OTHER
    }

    /**
     * Whether trying the same source again can help. Parsing errors stay retryable as in Nuvio: a
     * stream cut mid-segment reads as malformed, and the parsing probe runs before this anyway.
     */
    fun retryable(kind: Kind): Boolean = when (kind) {
        Kind.NETWORK, Kind.HTTP_BUSY, Kind.CONTENT, Kind.DECODER, Kind.HICCUP -> true
        Kind.HTTP_DEAD, Kind.MISSING, Kind.UNSUPPORTED, Kind.AUDIO, Kind.DRM, Kind.OTHER -> false
    }

    /**
     * The wait before retry number [attempt] (0 = the first): 1 s, 2 s, 4 s, 8 s, then 8 s. For a
     * busy server ([httpStatus] 429/503) its Retry-After [retryAfterMs] when longer, up to
     * [MAX_BUSY_WAIT_MS].
     */
    fun delayMs(attempt: Int, httpStatus: Int? = null, retryAfterMs: Long = 0L): Long {
        val backoff = (BASE_BACKOFF_MS shl attempt.coerceIn(0, 3)).coerceAtMost(MAX_BACKOFF_MS)
        val busy = httpStatus == 429 || httpStatus == 503
        return if (busy && retryAfterMs > backoff) retryAfterMs.coerceAtMost(MAX_BUSY_WAIT_MS) else backoff
    }
}
