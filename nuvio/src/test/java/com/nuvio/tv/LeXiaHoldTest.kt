package com.nuvio.tv

import androidx.media3.common.Player
import java.lang.reflect.Proxy
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The film waits while the screen changes to 4K ([LeXiaHold]), and a start is never lost. */
class LeXiaHoldTest {
    /** A player that only knows whether it is to play, and tells its listeners. */
    private class Fake(var on: Boolean) {
        val listeners = mutableListOf<Player.Listener>()
        fun set(now: Boolean) {
            if (on == now) return
            on = now
            listeners.toList().forEach { it.onPlayWhenReadyChanged(now, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST) }
        }
        val player = Proxy.newProxyInstance(Player::class.java.classLoader, arrayOf(Player::class.java)) { self, m, args ->
            when (m.name) {
                "getPlayWhenReady" -> on
                "setPlayWhenReady" -> set(args[0] as Boolean)
                "play" -> set(true)
                "addListener" -> { listeners.add(args[0] as Player.Listener); null }
                "removeListener" -> { listeners.remove(args[0]); null }
                "equals" -> self === args[0]
                "hashCode" -> 1
                else -> null
            }
        } as Player
    }

    @Test fun aStartDuringTheWaitIsGivenAtItsEnd() {
        val film = Fake(on = false)
        val hold = LeXiaHold { true }
        hold.follow(film.player)
        film.set(true)
        assertFalse(film.on)
        hold.follow(film.player)
        hold.letGo()
        assertTrue(film.on)
        assertEquals(0, film.listeners.size)
        // Free now: a pause and a start go through, and a second end changes nothing.
        film.set(false)
        hold.letGo()
        assertFalse(film.on)
    }

    @Test fun aPlayingFilmWaitsAndGoesOn() {
        val film = Fake(on = true)
        val hold = LeXiaHold { true }
        hold.follow(film.player)
        assertFalse(film.on)
        hold.letGo()
        assertTrue(film.on)
    }

    @Test fun pausedOrLeftMeanwhileStaysPaused() {
        val film = Fake(on = true)
        val hold = LeXiaHold { false }
        hold.follow(film.player)
        hold.letGo()
        assertFalse(film.on)
    }

    @Test fun aFilmThatWasNotToPlayIsNotStarted() {
        val film = Fake(on = false)
        val hold = LeXiaHold { true }
        hold.follow(film.player)
        hold.letGo()
        assertFalse(film.on)
    }

    @Test fun aPlayerBuiltAnewIsHeldInItsPlace() {
        val old = Fake(on = true)
        val fresh = Fake(on = false)
        val hold = LeXiaHold { true }
        hold.follow(old.player)
        hold.follow(fresh.player)
        fresh.set(true)
        assertFalse(fresh.on)
        hold.letGo()
        assertTrue(fresh.on)
        assertFalse(old.on)
        assertEquals(0, old.listeners.size)
    }
}
