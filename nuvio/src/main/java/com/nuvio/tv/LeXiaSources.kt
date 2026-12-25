package com.nuvio.tv

/**
 * What LeXia's source page knows of a source, for the player's own list of them (25 Aralık): the
 * site's name, its badges, and the order it would try them in (Türkçe dublaj first, then the picture
 * and each site's record).
 */
object LeXiaSources {
    /** A source as an add-on gives it. */
    class Given(val addonName: String, val name: String, val description: String, val url: String, val fileName: String, val sizeBytes: Long)

    /** [at]: its place in what was given; [badges]: quality words as [LeXiaPlayerActivity.EXTRA_BADGES]; [size]: "2,1 GB" or empty. */
    class Row(val at: Int, val name: String, val badges: List<String>, val size: String)

    /** Set by LeXia's source page while its player is up; the best first. Never asked on the screen's thread. */
    @Volatile var read: ((List<Given>) -> List<Row>)? = null
}
