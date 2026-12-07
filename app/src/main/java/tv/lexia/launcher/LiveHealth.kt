package tv.lexia.launcher

import org.json.JSONObject
import kotlin.math.pow

/**
 * Each source's record for each channel ("TRT 1 from Abonelik", "TRT 1 from Kool Türkiye"), and
 * for the source as a whole: how long it takes to open, how often it fails or stops, how often
 * and how long it stalls, when it last played, how switching to it went. The channel's sources
 * are tried in the order these records give (`LiveTv.ordered`).
 *
 * A passing network fault is not held against a source: nothing is counted while the TV has no
 * network; a failure that the same source mends within [FORGIVE_MS] is taken back; a failure
 * while other sources fail too (the network, not the source) counts half and never rests it; and
 * everything fades with a half-life of [HALF_LIFE_MS]. Only a source that fails again and again
 * rests for a while ([rest]); a success ends that at once.
 */
internal class LiveHealth(private val now: () -> Long = System::currentTimeMillis) {

    enum class Event { OPENED, FAILED, STOPPED, REBUFFER, SWAP_OK, SWAP_FAIL }

    class Record {
        var opens = 0
        /** Opening time, a running average (ms). */
        var openMs = 0.0
        var fails = 0.0
        var stops = 0.0
        var rebuffers = 0.0
        var rebufferMs = 0.0
        var lastOk = 0L
        var swapOk = 0.0
        var swapFail = 0.0
        /** Hard failures one after another, with no success between. */
        var streak = 0
        var restUntil = 0L
        var lastFailAt = 0L
        var lastFailWeight = 0.0
        /** When the counts were last faded. */
        var at = 0L

        fun toJson(): JSONObject = JSONObject().put("o", opens).put("om", openMs.toLong()).put("f", fails).put("s", stops)
            .put("r", rebuffers).put("rm", rebufferMs.toLong()).put("ok", lastOk).put("so", swapOk).put("sf", swapFail)
            .put("k", streak).put("ru", restUntil).put("lf", lastFailAt).put("lw", lastFailWeight).put("at", at)

        companion object {
            fun from(o: JSONObject) = Record().apply {
                opens = o.optInt("o"); openMs = o.optDouble("om", 0.0); fails = o.optDouble("f", 0.0); stops = o.optDouble("s", 0.0)
                rebuffers = o.optDouble("r", 0.0); rebufferMs = o.optDouble("rm", 0.0); lastOk = o.optLong("ok")
                swapOk = o.optDouble("so", 0.0); swapFail = o.optDouble("sf", 0.0); streak = o.optInt("k")
                restUntil = o.optLong("ru"); lastFailAt = o.optLong("lf"); lastFailWeight = o.optDouble("lw", 0.0); at = o.optLong("at")
            }
        }
    }

    private val records = LinkedHashMap<String, Record>()
    /** Recent failures of any source (time, source): many sources failing together is the network. */
    private val recentFails = ArrayDeque<Pair<Long, String>>()

    private fun id(channel: String, source: String) = "$channel|$source"
    private fun whole(source: String) = id(ALL, source)

    @Synchronized fun record(channel: String, source: String): Record? = records[id(channel, source)]?.also { fade(it) }

    /**
     * [event] for [channel] played from [source]. [ms]: how long it took to open, or how long the
     * stall was. [netUp]: false when the TV had no network (nothing is counted then).
     */
    @Synchronized fun note(channel: String, source: String, event: Event, ms: Long = 0L, netUp: Boolean = true) {
        if (source.isBlank() || channel.isBlank()) return
        val t = now()
        val bad = event == Event.FAILED || event == Event.STOPPED || event == Event.REBUFFER || event == Event.SWAP_FAIL
        if (bad && !netUp) return
        var weight = 1.0
        var networkWide = false
        if (event == Event.FAILED || event == Event.STOPPED || event == Event.SWAP_FAIL) {
            while (recentFails.isNotEmpty() && t - recentFails.first().first > TOGETHER_MS) recentFails.removeFirst()
            networkWide = recentFails.any { it.second != source }
            recentFails.addLast(t to source)
            if (networkWide) weight = 0.5
        }
        for (key in listOf(id(channel, source), whole(source))) {
            val r = records.getOrPut(key) { Record().also { it.at = t } }
            fade(r)
            // A whole source rests only after a third failure in a row (one dead channel is not the source).
            val need = if (key == whole(source)) REST_AFTER + 1 else REST_AFTER
            when (event) {
                Event.OPENED -> {
                    r.openMs = if (r.opens == 0) ms.toDouble() else r.openMs * 0.7 + ms * 0.3
                    r.opens++
                    r.lastOk = t
                    // It works again soon after failing: that failure was a passing one.
                    if (r.lastFailAt > 0 && t - r.lastFailAt < FORGIVE_MS) {
                        r.fails = (r.fails - r.lastFailWeight).coerceAtLeast(0.0)
                        r.stops = (r.stops - r.lastFailWeight).coerceAtLeast(0.0)
                    }
                    r.lastFailAt = 0L
                    r.lastFailWeight = 0.0
                    r.streak = 0
                    r.restUntil = 0L
                }
                Event.FAILED, Event.STOPPED -> {
                    if (event == Event.FAILED) r.fails += weight else r.stops += weight
                    r.lastFailAt = t
                    r.lastFailWeight = weight
                    if (!networkWide) {
                        r.streak++
                        if (r.streak >= need) r.restUntil = t + rest(r.streak)
                    }
                }
                Event.REBUFFER -> {
                    r.rebuffers += 1.0
                    r.rebufferMs += ms
                }
                Event.SWAP_OK -> {
                    r.swapOk += 1.0
                    r.lastOk = t
                    r.streak = 0
                    r.restUntil = 0L
                }
                Event.SWAP_FAIL -> {
                    r.swapFail += weight
                    r.lastFailAt = t
                    r.lastFailWeight = weight
                    if (!networkWide) {
                        r.streak++
                        if (r.streak >= need) r.restUntil = t + rest(r.streak)
                    }
                }
            }
        }
        trim()
        changed = true
    }

    /** How long a source that failed [streak] times in a row rests: 10 min, doubling, at most 2 hours. */
    private fun rest(streak: Int): Long = (REST_MS * 2.0.pow((streak - REST_AFTER).coerceIn(0, 4))).toLong().coerceAtMost(REST_MAX_MS)

    /** The source rests (failed again and again): tried after the others. */
    @Synchronized fun resting(channel: String, source: String): Boolean {
        val t = now()
        return (records[id(channel, source)]?.restUntil ?: 0L) > t || (records[whole(source)]?.restUntil ?: 0L) > t
    }

    /** Higher is better; 0 when nothing is known. The source as a whole counts half. */
    @Synchronized fun score(channel: String, source: String): Double {
        val one = records[id(channel, source)]?.let { fade(it); scoreOf(it) } ?: 0.0
        val all = records[whole(source)]?.let { fade(it); scoreOf(it) } ?: 0.0
        return one + all * 0.5
    }

    private fun scoreOf(r: Record): Double {
        var s = 0.0
        s -= r.fails * 12 + r.stops * 8 + r.rebuffers * 1.5 + r.rebufferMs / 1000.0 * 0.3
        if (r.opens > 0) s -= r.openMs / 1000.0 * 1.5
        s += r.swapOk.coerceAtMost(5.0) * 2 - r.swapFail * 6
        if (r.lastOk > 0 && now() - r.lastOk < DAY_MS) s += 10
        return s
    }

    /** Counts fade by half every [HALF_LIFE_MS]: an old bad day is forgotten. */
    private fun fade(r: Record) {
        val t = now()
        val dt = t - r.at
        if (dt <= 0) return
        val k = 0.5.pow(dt.toDouble() / HALF_LIFE_MS)
        r.fails *= k; r.stops *= k; r.rebuffers *= k; r.rebufferMs *= k; r.swapOk *= k; r.swapFail *= k
        r.at = t
    }

    private fun trim() {
        if (records.size <= MAX_RECORDS) return
        records.entries.sortedBy { it.value.at }.take(records.size - MAX_RECORDS).forEach { records.remove(it.key) }
    }

    /** Something was noted since the last [toJson]. */
    @Volatile var changed = false
        private set

    @Synchronized fun toJson(): String {
        changed = false
        return JSONObject().apply { records.forEach { (k, r) -> put(k, r.toJson()) } }.toString()
    }

    @Synchronized fun read(json: String) {
        records.clear()
        try {
            val o = JSONObject(json)
            o.keys().forEach { k -> o.optJSONObject(k)?.let { records[k] = Record.from(it) } }
        } catch (e: Exception) {
            // A broken record starts afresh.
        }
    }

    companion object {
        const val ALL = "*"
        const val HALF_LIFE_MS = 12 * 60 * 60_000L
        const val FORGIVE_MS = 90_000L
        const val TOGETHER_MS = 30_000L
        const val REST_AFTER = 2
        const val REST_MS = 10 * 60_000L
        const val REST_MAX_MS = 2 * 60 * 60_000L
        const val DAY_MS = 24 * 60 * 60_000L
        const val MAX_RECORDS = 600
    }
}
