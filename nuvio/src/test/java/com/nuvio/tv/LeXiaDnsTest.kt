package com.nuvio.tv

import okhttp3.Dns
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

/** "Engelli adreslere eriş" with a DNS that does not answer: one address waits for it, not every one (25 Aralık). */
class LeXiaDnsTest {
    private val sec = 1_000_000_000L
    private var clock = 1_000 * sec
    private var asked = 0
    private val there = InetAddress.getByName("192.0.2.1")
    private val own = dns { listOf(there) }

    private fun dns(answer: (String) -> List<InetAddress>) = object : Dns { override fun lookup(hostname: String) = answer(hostname) }
    /** Ten seconds without an answer, as OkHttp gives up on both of its addresses. */
    private val silent = dns { asked++; clock += 10 * sec; throw UnknownHostException(it) }
    private fun ask(chosen: Dns, own: Dns = this.own) = LeXiaDns.ask("site.example", chosen, own) { clock }

    @After fun back() { LeXiaDns.mode = 0 }

    @Test fun onlyTheFirstAddressWaits() {
        LeXiaDns.mode = 1
        val began = clock
        repeat(12) { assertEquals(listOf(there), ask(silent)) }
        assertEquals("times it was waited for", 1, asked)
        assertEquals(10 * sec, clock - began)
        // Two minutes on it is asked again: it may answer by then.
        clock += 121 * sec
        ask(silent)
        assertEquals(2, asked)
        // Chosen anew in the settings: at once.
        LeXiaDns.mode = 2
        ask(silent)
        assertEquals(3, asked)
    }

    @Test fun aQuickNoAndALostInternetAreNotSilence() {
        LeXiaDns.mode = 1
        val no = dns { asked++; throw UnknownHostException(it) }
        repeat(3) { ask(no) }
        assertEquals("a name it does not know", 3, asked)
        asked = 0
        val gone = dns { throw UnknownHostException(it) }
        repeat(3) { assertTrue(runCatching { ask(silent, gone) }.isFailure) }
        assertEquals("the internet is gone, not it", 3, asked)
        val good = dns { asked++; listOf(InetAddress.getByName("192.0.2.9")) }
        assertEquals("192.0.2.9", ask(good).single().hostAddress)
    }
}
