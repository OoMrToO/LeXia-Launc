package com.nuvio.tv

import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The film on screen is looked for first: the searches of films left behind wait (27 Aralık). */
class LeXiaSearchesTest {
    private class Fake : StreamRepository {
        var paused = false
        val asked = ArrayList<String>()
        override fun setLocalPluginSearchPaused(paused: Boolean) { this.paused = paused }
        override fun getStreamsFromAllAddons(
            type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
            priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
        ): Flow<NetworkResult<List<AddonStreams>>> { asked += videoId; return emptyFlow() }
        override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
        override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> = NetworkResult.Success(emptyList())
    }

    private val made = ArrayList<Fake>()
    private val searches = LeXiaSearches(most = 3) { Fake().also { made += it } }
    private fun ask(id: String): Fake { searches.getStreamsFromAllAddons("movie", id); return made.first { id in it.asked } }

    @Test fun theOneOnScreenGoesFirst() {
        val a = ask("a"); val b = ask("b")
        assertFalse(a.paused); assertFalse(b.paused)
        searches.only("b")
        assertTrue(a.paused); assertFalse(b.paused)
    }

    @Test fun askedForAgainItGoesOnWhereItWas() {
        val a = ask("a")
        ask("b"); searches.only("b")
        ask("a")
        assertFalse(a.paused)
        assertEquals("the same search", listOf("a", "a"), a.asked)
    }

    /** The player's pause ends: what waited before it still waits. */
    @Test fun thePlayersPauseLetsOnlyTheOneOnScreenGo() {
        val a = ask("a"); val b = ask("b")
        searches.only("b")
        searches.setLocalPluginSearchPaused(true)
        assertTrue(a.paused && b.paused)
        searches.setLocalPluginSearchPaused(false)
        assertTrue(a.paused); assertFalse(b.paused)
    }

    @Test fun aSearchBegunWhileAFilmPlaysWaitsToo() {
        searches.setLocalPluginSearchPaused(true)
        assertTrue(ask("a").paused)
    }

    @Test fun theForgottenOneIsStopped() {
        val a = ask("a")
        for (id in listOf("b", "c", "d")) ask(id)
        assertTrue(a.paused)
    }
}
