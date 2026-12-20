package tv.lexia.launcher

import androidx.media3.common.PlaybackException
import com.nuvio.tv.LeXiaRetry
import com.nuvio.tv.LeXiaRetry.Kind
import com.nuvio.tv.data.local.NextEpisodeThresholdMode
import com.nuvio.tv.data.repository.SkipInterval
import com.nuvio.tv.ui.screens.player.PlayerNextEpisodeRules
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The player's retry of the same source (LeXiaRetry, 20 Aralık): passing errors are tried again
 * after a doubling wait, lasting ones go to the next source at once. Plus the Nuvio fixes taken
 * from upstream that are plain rules (outro past the file's end, post-credits preload).
 */
class PlaybackRetryTest {

    /** A dropped or slow connection is temporary; a busy server too. */
    @Test fun passingErrorsAreRetried() {
        listOf(
            PlaybackException.ERROR_CODE_IO_UNSPECIFIED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED,
            PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT,
            PlaybackException.ERROR_CODE_IO_READ_POSITION_OUT_OF_RANGE
        ).forEach { assertEquals(Kind.NETWORK, LeXiaRetry.kind(it)); assertTrue(LeXiaRetry.retryable(LeXiaRetry.kind(it))) }
        listOf(408, 429, 500, 502, 503, 504).forEach {
            val k = LeXiaRetry.kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, it)
            assertEquals("$it", Kind.HTTP_BUSY, k)
            assertTrue("$it", LeXiaRetry.retryable(k))
        }
    }

    /** A refused or removed link answers the same the second time: no retry, next source now. */
    @Test fun lastingHttpErrorsAreNotRetried() {
        listOf(400, 401, 403, 404, 410, 426, 451).forEach {
            val k = LeXiaRetry.kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, it)
            assertEquals("$it", Kind.HTTP_DEAD, k)
            assertFalse("$it", LeXiaRetry.retryable(k))
        }
        // Without a status (unknown server answer), it is given the benefit of the doubt.
        assertTrue(LeXiaRetry.retryable(LeXiaRetry.kind(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, null)))
    }

    /** Decoder, codec, source and connection failures are told apart. */
    @Test fun failuresAreToldApart() {
        assertEquals(Kind.MISSING, LeXiaRetry.kind(PlaybackException.ERROR_CODE_IO_FILE_NOT_FOUND))
        assertEquals(Kind.MISSING, LeXiaRetry.kind(PlaybackException.ERROR_CODE_IO_CLEARTEXT_NOT_PERMITTED))
        assertEquals(Kind.UNSUPPORTED, LeXiaRetry.kind(PlaybackException.ERROR_CODE_DECODING_FORMAT_UNSUPPORTED))
        assertEquals(Kind.UNSUPPORTED, LeXiaRetry.kind(PlaybackException.ERROR_CODE_DECODING_FORMAT_EXCEEDS_CAPABILITIES))
        assertEquals(Kind.DECODER, LeXiaRetry.kind(PlaybackException.ERROR_CODE_DECODER_INIT_FAILED))
        assertEquals(Kind.DECODER, LeXiaRetry.kind(PlaybackException.ERROR_CODE_DECODING_FAILED))
        assertEquals(Kind.CONTENT, LeXiaRetry.kind(PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED))
        assertEquals(Kind.AUDIO, LeXiaRetry.kind(PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED))
        assertEquals(Kind.AUDIO, LeXiaRetry.kind(PlaybackException.ERROR_CODE_AUDIO_TRACK_WRITE_FAILED))
        assertEquals(Kind.DRM, LeXiaRetry.kind(PlaybackException.ERROR_CODE_DRM_LICENSE_ACQUISITION_FAILED))
        // A picture this TV cannot decode does not decode on the second try either.
        assertFalse(LeXiaRetry.retryable(Kind.UNSUPPORTED))
        assertFalse(LeXiaRetry.retryable(Kind.MISSING))
        // Audio failures have their own ladder (safe audio, PCM, no audio); DRM is final.
        assertFalse(LeXiaRetry.retryable(Kind.AUDIO))
        assertFalse(LeXiaRetry.retryable(Kind.DRM))
        // The decoder may just have been taken by another app for a moment.
        assertTrue(LeXiaRetry.retryable(Kind.DECODER))
    }

    @Test fun unexpectedGlitchesAreRetriedOnlyWhenKnown() {
        assertEquals(Kind.HICCUP, LeXiaRetry.kind(PlaybackException.ERROR_CODE_UNSPECIFIED, unexpectedCause = true))
        assertTrue(LeXiaRetry.retryable(Kind.HICCUP))
        assertEquals(Kind.OTHER, LeXiaRetry.kind(PlaybackException.ERROR_CODE_UNSPECIFIED))
        assertFalse(LeXiaRetry.retryable(Kind.OTHER))
    }

    /** 1 s, 2 s, 4 s, 8 s, then 8 s: the first retry is quicker than Nuvio's fixed 1.5 s. */
    @Test fun waitDoubles() {
        assertEquals(1_000L, LeXiaRetry.delayMs(0))
        assertEquals(2_000L, LeXiaRetry.delayMs(1))
        assertEquals(4_000L, LeXiaRetry.delayMs(2))
        assertEquals(8_000L, LeXiaRetry.delayMs(3))
        assertEquals(8_000L, LeXiaRetry.delayMs(30))
        assertEquals(1_000L, LeXiaRetry.delayMs(-1))
    }

    /** A busy server's Retry-After is honoured, but never leaves the viewer waiting long. */
    @Test fun busyServerWaitIsHonouredAndCapped() {
        assertEquals(5_000L, LeXiaRetry.delayMs(0, 429, 5_000L))
        assertEquals(LeXiaRetry.MAX_BUSY_WAIT_MS, LeXiaRetry.delayMs(0, 503, 120_000L))
        // A shorter Retry-After than the backoff does not shorten it.
        assertEquals(2_000L, LeXiaRetry.delayMs(1, 429, 500L))
        // Only busy statuses read it.
        assertEquals(1_000L, LeXiaRetry.delayMs(0, 500, 9_000L))
    }

    // ---------- Nuvio upstream fixes (7154bd05f, 15b444e4d) ----------

    private fun seg(start: Double, end: Double, type: String) = SkipInterval(start, end, type, "introdb")

    /** Outro times from a longer release start after this file ends: the user's threshold is used. */
    @Test fun outroPastTheEndIsIgnored() {
        val durationMs = 40 * 60_000L
        val outroAfterEnd = listOf(seg(45 * 60.0, 46 * 60.0, "outro"))
        // 30 s before the end with a 95 % threshold: the card shows (it never did before the fix).
        assertTrue(
            PlayerNextEpisodeRules.shouldShowNextEpisodeCard(
                positionMs = durationMs - 30_000L,
                durationMs = durationMs,
                skipIntervals = outroAfterEnd,
                thresholdMode = NextEpisodeThresholdMode.PERCENTAGE,
                thresholdPercent = 95f,
                thresholdMinutesBeforeEnd = 2f
            )
        )
    }

    @Test fun postCreditsStartIsFound() {
        val durationMs = 40 * 60_000L
        assertNull(PlayerNextEpisodeRules.postCreditsSkipStartMs(emptyList(), durationMs))
        assertNull(PlayerNextEpisodeRules.postCreditsSkipStartMs(listOf(seg(60.0, 90.0, "intro")), durationMs))
    }
}
