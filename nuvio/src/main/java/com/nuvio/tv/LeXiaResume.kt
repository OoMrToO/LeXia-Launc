// LeXia's own (not Nuvio code): a place in a film kept from another cut of it.
package com.nuvio.tv

/**
 * Another source of the same film can be another cut (an extended or a TV version, a copy with
 * logos before it): the place kept from the last one, as a time, lands in the wrong scene. The
 * kept place and the kept file's length are noted when the player asks for them ([offered]); once
 * the new file's length is known, a clearly different length moves the place by share instead
 * ([moved]).
 */
object LeXiaResume {
    @Volatile private var place = 0L
    @Volatile private var length = 0L

    fun offered(positionMs: Long, durationMs: Long) {
        place = positionMs
        length = durationMs
    }

    /** What was offered, once: the next film or episode starts afresh. */
    fun take(): Pair<Long, Long> = (place to length).also { place = 0L; length = 0L }

    /**
     * Where to go in a file [nowLength] long when it was left at [placeMs] of one [keptLength]
     * long, and the player went to [atMs]: null when the lengths agree (within 4 % or two
     * minutes), the player did not go to the kept place, or the place is in the first minute.
     */
    fun moved(placeMs: Long, keptLength: Long, nowLength: Long, atMs: Long): Long? {
        if (placeMs < 60_000L || keptLength <= 0L || nowLength <= 0L) return null
        val gap = kotlin.math.abs(nowLength - keptLength)
        if (gap < 120_000L || gap < keptLength * 0.04) return null
        if (kotlin.math.abs(atMs - placeMs) > 30_000L) return null
        return (placeMs.toDouble() / keptLength * nowLength).toLong().coerceIn(0L, nowLength - 10_000L)
    }

    /**
     * The player's own file reader broke on the file ("Unexpected ArrayIndexOutOfBoundsException …",
     * TV 14 Aralık, "Devam et"): a fault in reading that spot of the file, not the site. Retrying
     * the same place breaks the same way; the other engine reads the file with its own reader.
     */
    fun readerFault(error: String?): Boolean =
        error != null && READER_FAULT.containsMatchIn(error.trim())

    private val READER_FAULT = Regex("""^Unexpected \w+(Exception|Error)\b""")
}
