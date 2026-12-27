// LeXia's own (not Nuvio code): the sound and the picture a film or series was given stay its own.
package com.nuvio.tv

import android.content.Context
import com.nuvio.tv.ui.screens.player.AspectMode
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * "Ses tarzı" and "Görüntü" of one film or series (27 Aralık): "Gece" or "Kırp" chosen in one film was there in every
 * film after it. While a title's page is open the player's settings are the title's own (what it was given before,
 * otherwise Ayarlar's sound and "Sığdır"); what the viewer changes in the player is kept for it, and Ayarlar's
 * own come back as the page goes. The player itself knows nothing of it: it reads and writes its settings as ever.
 *
 * Ayarlar's sound is written down for as long as a title's is in its place, so it comes back even when Android closed
 * LeXia in the middle of a film ([settle]). Reads and writes files: never on the screen's thread, but for [ready].
 */
class LeXiaTitleLook(
    context: Context,
    /** What the title was given: its sound and its picture, "" where it follows the rest. */
    private val kept: () -> Pair<String, String>,
    /** The viewer changed one of the two (null: that one stayed); "" follows the rest again. */
    private val keep: (sound: String?, picture: String?) -> Unit,
    /** "Görüntüyü sabitle" in Ayarlar: the picture every title opens with, whatever it was given; "": each its own. */
    private val pinned: () -> String = { "" }
) {
    private val app = context.applicationContext
    private val opened = CountDownLatch(1)
    private var closed = false
    private var sound = ""
    private var picture = ""
    private var pin = false

    /** The title's settings in the player's place; again after the player closed, which notes what was changed in it. */
    fun open() {
        try {
            synchronized(LOCK) {
                if (closed) return
                now?.learn()
                val general = general(app) ?: encode(mix(app)).also { marks(app).edit().putString(GENERAL, it).commit() }
                val own = kept()
                sound = decode(own.first)?.let { own.first } ?: general
                val fixed = pinned().takeIf(::fit)
                pin = fixed != null
                picture = fixed ?: own.second.takeIf(::fit) ?: PLAIN
                write(app, sound)
                if (LeXiaNuvio.aspectMode(app) != picture) LeXiaNuvio.setAspectMode(app, picture)
                now = this
            }
        } finally {
            opened.countDown()
        }
    }

    /** The page goes: what was changed is kept, Ayarlar's sound comes back. Not when another title's page is open already. */
    fun close() = synchronized(LOCK) {
        closed = true
        if (now !== this) return
        learn()
        now = null
        settle(app)
    }

    /** Waits a moment for [open] (it is nearly always long done): the player reads its settings as it starts. */
    fun ready() {
        try { opened.await(READY_MS, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
    }

    private fun fit(name: String) = AspectMode.entries.any { it.name == name }

    private fun learn() {
        val heard = encode(mix(app))
        val seen = LeXiaNuvio.aspectMode(app)
        val newSound = heard.takeIf { it != sound }?.let { if (it == general(app)) "" else it }
        // While Ayarlar holds the picture, what is changed in the player is for this once; the title's own stays as it was.
        val newPicture = seen.takeIf { it != picture && !pin }?.let { if (it == PLAIN) "" else it }
        if (newSound != null || newPicture != null) keep(newSound, newPicture)
        sound = heard
        picture = seen
    }

    companion object {
        private const val FILE = "launcher"
        private const val GENERAL = "sound_general"
        private const val READY_MS = 400L
        private val PLAIN = AspectMode.ORIGINAL.name
        private val LOCK = Any()
        private var now: LeXiaTitleLook? = null

        private fun marks(app: Context) = app.getSharedPreferences("lexia_nuvio", Context.MODE_PRIVATE)
        private fun switches(app: Context) = app.getSharedPreferences(FILE, Context.MODE_PRIVATE)
        private fun general(app: Context): String? = marks(app).getString(GENERAL, null)?.takeIf { decode(it) != null }

        /** Ayarlar's sound put back, unless a title's page is open. Also as LeXia starts: Android may have closed it in a film. */
        fun settle(context: Context) = synchronized(LOCK) {
            val app = context.applicationContext
            if (now != null) return
            general(app)?.let { write(app, it) }
            if (marks(app).contains(GENERAL)) marks(app).edit().remove(GENERAL).commit()
        }

        /** The sound settings as they are now. */
        fun mix(context: Context): LeXiaSoundStyle.Mix {
            val s = switches(context)
            val speaker = s.getBoolean("playSpeakerMode", false)
            val character = s.getBoolean("playSoundCharacter", false)
            return LeXiaSoundStyle.Mix(speaker, character, s.getBoolean("playHall", speaker && character),
                LeXiaNuvio.dialogueBoost(context), LeXiaNuvio.nightMode(context))
        }

        private fun write(app: Context, text: String) {
            val to = decode(text) ?: return
            val was = mix(app)
            if (to == was) return
            switches(app).edit().putBoolean("playSpeakerMode", to.speaker).putBoolean("playSoundCharacter", to.character)
                .putBoolean("playHall", to.hall).commit()
            if (to.dialogue != was.dialogue) LeXiaNuvio.setDialogueBoost(app, to.dialogue)
            if (to.night != was.night) LeXiaNuvio.setNightMode(app, to.night)
        }

        internal fun encode(m: LeXiaSoundStyle.Mix): String =
            listOf(if (m.speaker) 1 else 0, if (m.character) 1 else 0, if (m.hall) 1 else 0, m.dialogue, m.night).joinToString("|")

        internal fun decode(text: String): LeXiaSoundStyle.Mix? {
            val p = text.split("|")
            if (p.size != 5 || p.take(3).any { it != "0" && it != "1" }) return null
            val db = p[3].toIntOrNull()?.takeIf { it in 0..10 } ?: return null
            if (p[4] !in setOf("off", "light", "medium", "strong")) return null
            return LeXiaSoundStyle.Mix(p[0] == "1", p[1] == "1", p[2] == "1", db, p[4])
        }
    }
}
