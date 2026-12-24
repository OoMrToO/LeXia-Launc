package com.nuvio.tv.ui.screens.player

import java.util.Locale

/**
 * Doğru ses izi (24 Aralık): a file can carry sounds that are not the film's own: one with a
 * narrator telling the picture to those who cannot see it, one with its makers talking over it.
 * Players choose by language alone, and those wear the same language: a film could start with a
 * voice saying what is on the screen.
 */
internal object LeXiaMainSound {
    private val NARRATED = Regex("betimle|görme engel|audio ?des[ck]ri|descriptive|described (video|audio)|visual(ly)? impaired|hörfilm|\\bdvs\\b")
    /** "English (AD)", "English AD": the short name, only in capitals. */
    private val NARRATED_SHORT = Regex("\\bAD\\b")
    private val TALKED_OVER = Regex("comment(ar|air)|kommentar|comentario|commento|yorum(?!suz)")
    private val MUSIC = Regex("isolated (score|music)|(music|score) only|sadece müzik|yalnızca müzik")

    /** What the sound called [name] is besides the film's own ("Sesli betimleme", "Yorumlu"); null for the film's own. */
    fun aside(name: String): String? {
        val low = name.lowercase(Locale.ROOT)
        return when {
            NARRATED.containsMatchIn(low) || NARRATED_SHORT.containsMatchIn(name) -> "Sesli betimleme"
            TALKED_OVER.containsMatchIn(low) -> "Yorumlu"
            MUSIC.containsMatchIn(low) -> "Yalnızca müzik"
            else -> null
        }
    }

    /**
     * The film's own sound to play instead of [chosen], in the same language when there is one; -1:
     * it stays. [asked]: the name of the sound the viewer last chose themself for this film or
     * series; one they asked for is left to them.
     */
    fun instead(tracks: List<TrackInfo>, chosen: Int, asked: String?): Int {
        val now = tracks.getOrNull(chosen) ?: return -1
        val kind = aside(now.name) ?: return -1
        if (asked != null && aside(asked) == kind) return -1
        val own = tracks.filter { aside(it.name) == null }
        return (own.firstOrNull { sameLanguage(it.language, now.language) } ?: own.firstOrNull())?.index ?: -1
    }

    private fun sameLanguage(a: String?, b: String?): Boolean =
        if (isTurkish(a)) isTurkish(b) else a != null && b != null && a.take(2).equals(b.take(2), ignoreCase = true)
}
