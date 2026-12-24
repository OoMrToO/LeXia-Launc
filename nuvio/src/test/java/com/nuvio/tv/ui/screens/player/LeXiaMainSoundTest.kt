package com.nuvio.tv.ui.screens.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Doğru ses izi (24 Aralık): a film never starts by mistake with a narrator or its makers talking over it. */
class LeXiaMainSoundTest {
    private fun tracks(vararg of: Pair<String, String?>) = of.mapIndexed { i, (name, lang) -> TrackInfo(index = i, name = name, language = lang) }

    @Test fun knownByTheirNames() {
        for (name in listOf(
            "Türkçe Sesli Betimleme (E-AC-3 5.1)", "Turkish [Audio Description]", "English Descriptive (AAC Stereo)", "English (AD)", "English AD (AC-3 5.1)",
            "Görme Engelliler İçin", "Español (Audiodescripción)", "Français - Audiodescription", "Hörfilm", "English DVS", "Visually Impaired"
        )) assertEquals(name, "Sesli betimleme", LeXiaMainSound.aside(name))
        for (name in listOf(
            "Commentary by Christopher Nolan (AC-3 Stereo)", "Director's Commentary", "Yönetmen Yorumu", "YÖNETMEN YORUMU", "Türkçe Yorumlu", "Commentaire du réalisateur",
            "Audiokommentar", "Comentarios del director"
        )) assertEquals(name, "Yorumlu", LeXiaMainSound.aside(name))
        for (name in listOf("Isolated Score (DTS 5.1)", "Music Only")) assertEquals(name, "Yalnızca müzik", LeXiaMainSound.aside(name))
    }

    @Test fun theFilmsOwnSoundIsNotMistaken() {
        for (name in listOf(
            "Türkçe (E-AC-3 5.1)", "Türkçe Dublaj", "TR Dublaj 5.1 (AAC)", "Turkish", "English (AC-3 5.1)", "Dolby Digital Plus 5.1", "English (TrueHD Atmos 7.1)",
            "Stereo", "Surround 5.1", "Ses 1", "", "Orijinal", "Yorumsuz Orijinal", "Madrid", "BluRay AD Free Rip".lowercase(), "DTS-HD MA 5.1"
        )) assertNull(name, LeXiaMainSound.aside(name))
    }

    @Test fun theFilmsOwnTurkishInsteadOfTheNarrated() {
        val t = tracks("Türkçe Sesli Betimleme (AAC Stereo)" to "tr", "English (E-AC-3 5.1)" to "en", "Türkçe (E-AC-3 5.1)" to "tur")
        assertEquals(2, LeXiaMainSound.instead(t, 0, asked = null))
    }

    /** In the sound panel both rows said "Türkçe": now it is told which is which. */
    @Test fun thePanelTellsThemApart() {
        fun row(name: String) = soundNote(TrackInfo(index = 0, name = name, language = "tr", codec = "AAC", channelCount = 2))
        assertEquals("Sesli betimleme", row("Türkçe Sesli Betimleme (AAC Stereo)"))
        assertEquals("Yorumlu", row("Yönetmen Yorumu (AAC Stereo)"))
        assertNull(row("Türkçe (AAC Stereo)"))
    }

    @Test fun nothingToPutRight() {
        val t = tracks("Türkçe (E-AC-3 5.1)" to "tr", "Türkçe Sesli Betimleme" to "tr", "English" to "en")
        assertEquals(-1, LeXiaMainSound.instead(t, 0, asked = null))
        assertEquals(-1, LeXiaMainSound.instead(t, 2, asked = null))
        assertEquals(-1, LeXiaMainSound.instead(t, -1, asked = null))
        assertEquals(-1, LeXiaMainSound.instead(emptyList(), 0, asked = null))
    }

    @Test fun theOriginalWhenOnlyTheNarratedIsInThatLanguage() {
        val t = tracks("Türkçe Yorumlu" to "tr", "Commentary" to "en", "English" to "en", "Deutsch" to "de")
        assertEquals(2, LeXiaMainSound.instead(t, 0, asked = null))
        // No other sound at all: the film is not left silent.
        assertEquals(-1, LeXiaMainSound.instead(tracks("Commentary" to "en"), 0, asked = null))
    }

    @Test fun oneTheViewerChoseStays() {
        val t = tracks("Türkçe Sesli Betimleme" to "tr", "Türkçe" to "tr")
        assertEquals(-1, LeXiaMainSound.instead(t, 0, asked = "Türkçe Sesli Betimleme"))
        // The next episode's narrated sound has a slightly different name.
        assertEquals(-1, LeXiaMainSound.instead(t, 0, asked = "Turkish [Audio Description] (AAC Stereo)"))
        // What was asked is the film's own sound: the narrated one came in by its language alone.
        assertEquals(1, LeXiaMainSound.instead(t, 0, asked = "Türkçe (AC-3 5.1)"))
    }
}
