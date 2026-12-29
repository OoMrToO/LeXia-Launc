package tv.lexia.launcher

/**
 * Back on a series' page from the player (21 Aralık; NuvioTV 310eb34's idea in LeXia's page):
 * when an episode card had the focus and the player went on to other episodes (the next-episode
 * card, auto-play), the focus comes back on the episode watched last, in its season, instead of
 * on the card that was pressed. Anything else (the focus on "Devam et", nothing new played)
 * leaves the page as it was.
 */
internal object EpisodeReturn {
    private val END = Regex(":(\\d{1,9}):(\\d{1,9})$")

    /** The episode to focus on return, or null to keep the focus where it is. */
    fun target(focusedTag: String?, lastBefore: String, lastNow: String, episodes: List<MediaEpisode>): MediaEpisode? {
        if (focusedTag == null || !focusedTag.startsWith("episode:")) return null
        if (lastNow.isBlank() || lastNow == lastBefore) return null
        episodes.firstOrNull { it.id == lastNow }?.let { return it }
        // A record kept under the player's own name ("tt…:2:5") still finds its card.
        val m = END.find(lastNow) ?: return null
        val season = m.groupValues[1].toInt()
        val number = m.groupValues[2].toInt()
        return episodes.firstOrNull { it.season == season && it.episode == number }
    }

    fun tag(e: MediaEpisode) = "episode:${e.id}"
}
