// LeXia's own (not Nuvio code): the episodes' names and stories in Turkish, for the player.
package com.nuvio.tv

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.nuvio.tv.domain.model.Meta
import com.nuvio.tv.ui.screens.player.realEpisodeTitle

/**
 * The episodes' Turkish names and stories, handed over by the source page (26 Aralık, TV: "1. Sezon 1. Bölüm · The Boy
 * Who Lived" on the pause screen). The add-ons' details are English and TMDB's Turkish page often has the English name
 * as it is, so what the player finds itself is shown only when it reads as Turkish: "1. Bölüm" says enough without one.
 */
object LeXiaEpisodeWords {
    class Words(val name: String, val story: String)

    /** [ids]: every id the series goes by ("tt…", "tmdb:…"); [local]: a Turkish series, its own words stay as they are; [words] by "season:episode". */
    class Show(val ids: Set<String>, val local: Boolean, val words: Map<String, Words>)

    /** The series being played; null for a film. A page on the screen writes the new words by itself when they come. */
    var show by mutableStateOf<Show?>(null)

    /** The episode's name as it may stand on the screen; null when there is none in Turkish. */
    fun name(season: Int?, episode: Int?, own: String?): String? {
        val s = show ?: return realEpisodeTitle(own)
        s.words["$season:$episode"]?.name?.takeIf { it.isNotBlank() }?.let { return it }
        return realEpisodeTitle(own)?.takeIf { s.local || turkish(it) }
    }

    /** The same for its story. */
    fun story(season: Int?, episode: Int?, own: String?): String? {
        val s = show ?: return own?.takeIf { it.isNotBlank() }
        s.words["$season:$episode"]?.story?.takeIf { it.isNotBlank() }?.let { return it }
        return own?.takeIf { it.isNotBlank() && (s.local || turkish(it)) }
    }

    /** The series' details as the player gets them (the episode list, the next episode), in Turkish. */
    internal fun fix(meta: Meta): Meta {
        if (show?.ids?.contains(meta.id) != true) return meta
        return meta.copy(videos = meta.videos.map { v ->
            val number = v.episode ?: return@map v
            v.copy(title = name(v.season, number, v.title) ?: "$number. Bölüm", overview = story(v.season, number, v.overview))
        })
    }

    /** Reads as Turkish: a letter only Turkish has, or one of its everyday words. */
    fun turkish(text: String): Boolean = LETTERS.containsMatchIn(text) || WORDS.containsMatchIn(text)

    private val LETTERS = Regex("[ığşİĞŞ]")
    private val WORDS = Regex(
        "(?<!\\p{L})(ve|bir|bu|için|ile|gibi|değil|var|yok|her|hiç|çok|büyük|küçük|yeni|ilk|gün|gece|ölüm|dönüş|bölüm|oyunu|evi|yolu|sonu)(?!\\p{L})",
        RegexOption.IGNORE_CASE
    )
}
