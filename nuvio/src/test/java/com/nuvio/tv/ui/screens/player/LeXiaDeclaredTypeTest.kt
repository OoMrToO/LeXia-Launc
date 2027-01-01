package com.nuvio.tv.ui.screens.player

import androidx.media3.common.MimeTypes
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** What the provider says about a source counts when its address says nothing; an address that says it itself wins. */
class LeXiaDeclaredTypeTest {
    @Test
    fun `a source called hls is opened as a playlist though its address does not show it`() {
        assertEquals(
            MimeTypes.APPLICATION_M3U8,
            PlayerMediaSourceFactory.inferMimeType(
                url = "https://example.com/watch?id=42", filename = null,
                responseHeaders = mapOf("Content-Type" to "video/mp4"), declaredType = "hls"
            )
        )
    }

    @Test
    fun `the address wins over what the provider says`() {
        assertEquals(
            MimeTypes.APPLICATION_MPD,
            PlayerMediaSourceFactory.inferMimeType(url = "https://example.com/film.mpd", filename = null, declaredType = "hls")
        )
    }

    @Test
    fun `a subtitle site that refuses a browser is asked again`() {
        for (client in listOf(subtitleHttpClient, subtitleUnvalidatedTlsHttpClient)) {
            assertTrue(client.interceptors.any { it is PlayerPlaybackNetworking.UserAgentFallbackInterceptor })
        }
    }
}
