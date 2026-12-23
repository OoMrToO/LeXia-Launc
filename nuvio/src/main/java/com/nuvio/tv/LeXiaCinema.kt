// LeXia's own (not Nuvio code): "Sinema modu", shared by LeXia and the player screen it opens.
package com.nuvio.tv

/**
 * Sinema modu (Ayarlar › Oynatma ve Takip): a film starts behind a curtain that opens, and while
 * anything plays LeXia keeps quiet (no notices, no update installing itself mid-film).
 */
object LeXiaCinema {
    /** The setting; LeXia writes it before a player opens. */
    @Volatile
    var enabled = true

    /** A film or an episode is on screen right now (either player). */
    @Volatile
    var playing = false

    /** The film's own colour (ARGB, 0 = none): the player's bar and highlights take it. */
    @Volatile
    var accent = 0

    /** Light mode (weaker TVs): the player leaves out the heavier touches. */
    @Volatile
    var light = false

    /** LeXia's own Turkish story of the film or episode, for the pause screen (Nuvio's may be English). */
    @Volatile
    var description = ""

    /** Which episode [description] is about ("2:5"), "" for a film; Nuvio may move on to the next one. */
    @Volatile
    var descriptionOf = ""

    /** A scene in the credits (TMDB keywords): 1 = during them, 2 = after them, 3 = both; 0 = none or unknown. */
    @Volatile
    var creditsScene = 0

    /** Films to offer while the credits roll ("Bunu sevdiysen"); empty for episodes. */
    @Volatile
    var suggestions: List<Suggestion> = emptyList()

    /** The next episode ("2:6") and its length in minutes, as LeXia's episode list knows it; 0 = unknown. */
    @Volatile
    var nextOf = ""

    @Volatile
    var nextMinutes = 0

    /** The length of the episode playing (ms), read by the player; 0 = unknown. */
    @Volatile
    var episodeMs = 0L

    /** "Yaklaşık 00:50'de biter": the next episode started at [now], by its own length or as long as this one; null when neither is known. */
    fun nextEnds(season: Int, episode: Int, now: Long = System.currentTimeMillis()): String? {
        val minutes = nextMinutes.takeIf { it > 0 && nextOf == "$season:$episode" }?.toLong() ?: (episodeMs / 60_000L)
        if (minutes !in 5..300) return null
        val at = java.util.Calendar.getInstance().apply { timeInMillis = now + minutes * 60_000L }
        return "Yaklaşık ${clockAt(at.get(java.util.Calendar.HOUR_OF_DAY), at.get(java.util.Calendar.MINUTE))} biter"
    }

    /** "00:50'de", "23:40'ta", "21:00'de": the ending follows the last number said. */
    internal fun clockAt(hour: Int, minute: Int): String {
        val said = if (minute > 0) minute else hour
        val end = when {
            said == 0 -> "da"
            said % 10 != 0 -> arrayOf("", "de", "de", "te", "te", "te", "da", "de", "de", "da")[said % 10]
            else -> when (said) { 10 -> "da"; 20 -> "de"; 30 -> "da"; 40 -> "ta"; else -> "de" }
        }
        return "%02d:%02d'%s".format(java.util.Locale.ROOT, hour, minute, end)
    }

    class Suggestion(val title: String, val poster: String, val line: String, val backdrop: String = "")

    /** Quiet: sinema modu is on and something plays. */
    val quiet: Boolean get() = enabled && playing
}
