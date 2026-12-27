package tv.lexia.launcher

import android.os.Handler
import android.os.Looper
import androidx.media3.common.text.Cue

/**
 * Keeps a trailer's Turkish lines ([TrailerWords]) with its picture, wherever a trailer plays (home
 * screen, screensaver, trailer page): in LeXia's own player by its clock, in YouTube's embedded one as
 * that tells ([TubeInside]). And it says when they are seen (kullanıcı, 25 Aralık): an original
 * trailer's always, one that speaks Turkish only while it is silent, or the TV is ([TvSilence]).
 */
internal class TrailerPrompter(private val context: android.content.Context? = null, private val show: (List<Cue>) -> Unit) {

    private val handler = Handler(Looper.getMainLooper())

    /** The trailer can be heard. */
    var heard = false
        set(value) {
            if (field == value) return
            field = value
            put()
        }

    /** The TV's own sound is off: nothing is heard, whatever the trailer does. */
    private var silent = false
    private val ear: (Boolean) -> Unit = { if (silent != it) { silent = it; put() } }

    /** The viewer turned them off. */
    var off = false
        set(value) {
            if (field == value) return
            field = value
            put()
        }

    /** The lines of the trailer on the screen; null until they come. */
    var lines: TrailerLines? = null
        private set

    /** What is known of the trailer on the screen; null until YouTube told. */
    var facts: TrailerFacts? = null
        private set

    /** Its picture has words written into it: no cinema bands over them, nothing moved closer. */
    val wordsInPicture: Boolean get() = facts?.let { it.subtitled || it.foreignWords } == true

    /** How far over the screen's foot the lines stand at least (a part of its height): over the picture's own. */
    val lift: Float get() = if (facts?.foreignWords == true) OVER_THEIRS else 0f

    private var id = ""
    private var token = 0
    private var clock: (() -> Long)? = null
    private var due = -1
    private var shown = -1
    private var last = -1L

    /**
     * Trailer [id] is on: its lines are fetched while it plays. [clock]: where LeXia's own player is, in
     * ms; null for the embedded one, which tells ([due]). [came]: they are here, or could not be had (null); then they
     * are asked for again while it plays ([AGAIN_MS]), and [came] is told once more when they do come.
     */
    fun ask(id: String, facts: TrailerFacts, agent: String, clock: (() -> Long)?, came: (TrailerLines?) -> Unit = {}) {
        stop()
        this.id = id
        this.facts = facts
        this.clock = clock
        context?.let { TvSilence.follow(it, ear) }
        ask(facts, agent, token, 0, came)
    }

    private fun ask(facts: TrailerFacts, agent: String, mine: Int, tried: Int, came: (TrailerLines?) -> Unit) {
        TrailerWords.get(id, facts, agent) { l ->
            if (mine != token) return@get
            lines = l
            if (l != null || tried == 0) came(l)
            // (What was told may have begun another trailer.)
            if (mine != token) return@get
            when {
                l == null -> AGAIN_MS.getOrNull(tried)?.let { wait ->
                    handler.postDelayed({ if (mine == token) ask(facts, agent, mine, tried + 1, came) }, wait)
                }
                clock != null && l.lines.isNotEmpty() -> look.run()
            }
        }
    }

    /** The embedded player: line [line] of trailer [id] is due (-1: none). */
    fun due(id: String, line: Int) {
        if (id != this.id) return
        due = line
        put()
    }

    /** The trailer went. */
    fun stop() {
        token++
        handler.removeCallbacks(look)
        id = ""
        facts = null
        lines = null
        clock = null
        due = -1
        last = -1L
        put()
        TvSilence.unfollow(ear)
    }

    /** LeXia's own player has no word for a line's moment: its clock is looked at then, and now and again for a jump. */
    private val look = object : Runnable {
        override fun run() {
            val all = lines?.lines ?: return
            val at = clock?.invoke() ?: return
            var i = all.binarySearchBy(at) { it.from }
            if (i < 0) i = -i - 2
            due = if (i >= 0 && at < all[i].to) i else -1
            put()
            val next = if (due >= 0) all[due].to else all.getOrNull(i + 1)?.from ?: Long.MAX_VALUE
            // It stands still (paused, or gathering): no hurry.
            handler.postDelayed(this, if (at == last) 500L else (next - at).coerceIn(20L, 250L))
            last = at
        }
    }

    private fun put() {
        val l = lines
        val i = if (l == null || off || (l.spoken && heard && !silent) || due !in l.lines.indices) -1 else due
        if (i == shown) return
        shown = i
        show(if (i < 0) emptyList() else listOf(Cue.Builder().setText(l!!.lines[i].text).build()))
    }

    companion object {
        /** English subtitles in a picture stand up to a quarter over its foot (measured on 13 trailers, 24 Aralık). */
        private const val OVER_THEIRS = 0.27f
        /** Lines that did not come (the Wi-Fi or a door shut for a moment) are asked for again after this long, each time. */
        private val AGAIN_MS = longArrayOf(4_000L, 12_000L, 30_000L)
    }
}
