package com.nuvio.tv

import androidx.media3.common.PlaybackException
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which errors are the line's (the same source is waited for), and which the link's or the file's. */
class LeXiaLineBackTest {
    @Test fun theLineAndTheSourceAreToldApart() {
        for (e in listOf(
            "Unable to resolve host \"cdn.example\": No address associated with hostname [ERROR_CODE_IO_NETWORK_CONNECTION_FAILED]",
            "timeout [ERROR_CODE_IO_NETWORK_CONNECTION_TIMEOUT]", "unexpected end of stream [ERROR_CODE_IO_UNSPECIFIED]",
            "Connection reset [ERROR_CODE_IO_NETWORK_CONNECTION_FAILED]", "HTTP 503 Service Unavailable [ERROR_CODE_IO_BAD_HTTP_STATUS]"
        )) assertTrue(e, LeXiaLineBack.ofLine(e))
        for (e in listOf(
            null, "", "HTTP 403 Forbidden [ERROR_CODE_IO_BAD_HTTP_STATUS]", "HTTP 404 [ERROR_CODE_IO_BAD_HTTP_STATUS]",
            "Decoder init failed: c2.x [ERROR_CODE_DECODER_INIT_FAILED]", "[ERROR_CODE_PARSING_CONTAINER_MALFORMED]"
        )) assertFalse("$e", LeXiaLineBack.ofLine(e))
    }

    /** A fault of the picture, the sound or the file still brings the other engine; the line's does not. */
    @Test fun onlyTheLineKeepsTheEngine() {
        assertTrue(LeXiaLineBack.ofLine(PlaybackException.ERROR_CODE_IO_NETWORK_CONNECTION_FAILED, null))
        assertTrue(LeXiaLineBack.ofLine(PlaybackException.ERROR_CODE_IO_UNSPECIFIED, null))
        assertTrue(LeXiaLineBack.ofLine(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 503))
        assertFalse(LeXiaLineBack.ofLine(PlaybackException.ERROR_CODE_IO_BAD_HTTP_STATUS, 403))
        for (code in listOf(
            PlaybackException.ERROR_CODE_DECODER_INIT_FAILED, PlaybackException.ERROR_CODE_DECODING_FAILED,
            PlaybackException.ERROR_CODE_AUDIO_TRACK_INIT_FAILED, PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED
        )) assertFalse("$code", LeXiaLineBack.ofLine(code, null))
    }

    @Test fun itLooksLessAndLessOften() {
        assertEquals(listOf(3_000L, 5_000L, 8_000L, 12_000L, 20_000L, 20_000L), (0..5).map { LeXiaLineBack.lookMs(it) })
    }
}
