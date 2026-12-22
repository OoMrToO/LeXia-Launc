package tv.lexia.launcher

/**
 * "İnternetine ağır" (22 Aralık): a 4K copy so big that a home line of about 100 Mbps, shared and
 * never quite full, cannot bring it as fast as it plays. It is not started by itself while a lighter
 * good one is there; the viewer may still pick it. Worked out from what the source says of itself:
 * nothing is fetched or measured. Copies below 4K are never judged.
 */
internal object LineFit {
    const val HEAVY = "İnternetine ağır"
    private const val HEAVY_MBPS = 40.0
    /** Above what any film disc holds: the size is not this one video's (a whole season's). */
    private const val NOT_ONE_VIDEO = 130.0
    private const val USUAL_FILM_MINUTES = 120

    /** What the copy needs each second, in Mbps; 0 when its size or length is not known. */
    fun mbps(sizeBytes: Long, minutes: Int): Double =
        if (sizeBytes <= 0L || minutes <= 0) 0.0 else sizeBytes * 8.0 / (minutes * 60.0) / 1_000_000.0

    /** [minutes]: the film's or the episode's length, 0 when not known (a film is then taken as two hours). */
    fun heavy(resolution: Int, sizeBytes: Long, minutes: Int, series: Boolean): Boolean {
        if (resolution < 2160) return false
        val need = mbps(sizeBytes, if (minutes >= 10) minutes else if (series) 0 else USUAL_FILM_MINUTES)
        return need > HEAVY_MBPS && (!series || need < NOT_ONE_VIDEO)
    }

    /**
     * [order] with the good light copies ([stands]) before the first heavy one of the same sound
     * ([dubbed]), light 4K ahead of the rest of them. Without a heavy one, or a good light one, the
     * order stays as it is.
     */
    fun <T> lightFirst(order: List<T>, heavy: (T) -> Boolean, stands: (T) -> Boolean, dubbed: (T) -> Boolean, fourK: (T) -> Boolean): List<T> {
        var out = order
        for (sound in listOf(true, false)) {
            val at = out.indexOfFirst { dubbed(it) == sound && heavy(it) }
            if (at < 0) continue
            val rest = out.drop(at)
            val (light, others) = rest.partition { dubbed(it) == sound && !heavy(it) && stands(it) }
            if (light.isNotEmpty()) out = out.take(at) + light.sortedByDescending { fourK(it) } + others
        }
        return out
    }
}
