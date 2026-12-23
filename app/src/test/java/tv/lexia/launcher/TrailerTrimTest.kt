package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** kullanıcı, 23 Aralık: Box Office Türkiye's logo at the start and coloured screen at the end are not shown. */
class TrailerTrimTest {
    private val channel = "Box Office Türkiye"
    private val zelda = "The Legend of Zelda | Altyazılı Fragman - 30 Nisan 2027'de Sinemalarda"

    @Test fun theFilmsOwnPart() {
        // 2:41 long: the film from 0:02, the coloured screen at 2:20 (the last 20 to 20.4 seconds).
        assertEquals(2_000L, TrailerTrim.start(channel, zelda))
        assertEquals(140_600L, TrailerTrim.end(channel, zelda, 161_000L, 0L))
    }

    @Test fun youTubesEndScreenComesFirstWhenEarlier() {
        assertEquals(130_000L, TrailerTrim.end(channel, zelda, 161_000L, 130_000L))
        assertEquals(140_600L, TrailerTrim.end(channel, zelda, 161_000L, 150_000L))
    }

    @Test fun aShortTeaserToo_butNothingIsLeftOfAVeryShortOne() {
        assertEquals(38_600L, TrailerTrim.end(channel, "The Batman Part II | Teaser", 59_000L, 0L))
        assertEquals(0L, TrailerTrim.end(channel, "The Batman Part II | Teaser", 30_000L, 0L))
    }

    @Test fun theChannelsOldAndOtherVideosPlayWhole() {
        for (title in listOf("Ayla - Fragman", "Venom 3'e Bir Bakış | Venom 3 Hakkında Bilmeniz Gerekenler", "")) {
            assertFalse(title, TrailerTrim.framed(channel, title))
            assertEquals(0L, TrailerTrim.start(channel, title))
            assertEquals(0L, TrailerTrim.end(channel, title, 161_000L, 0L))
        }
    }

    @Test fun otherChannelsAreLeftAlone() {
        for (other in listOf("WarnerBrosTurkey", "UIP Türkiye", "Boxoffice Trailers", "Beyond the Box Office", "")) {
            assertFalse(other, TrailerTrim.framed(other, zelda))
            assertEquals(0L, TrailerTrim.start(other, zelda))
            assertEquals(0L, TrailerTrim.end(other, zelda, 161_000L, 0L))
            assertEquals(150_000L, TrailerTrim.end(other, zelda, 161_000L, 150_000L))
        }
        assertTrue(TrailerTrim.framed("Box Office Turkiye", zelda))
    }

    @Test fun netflixsCard() {
        assertEquals(0L, TrailerTrim.start("Netflix Türkiye", "X | Fragman"))
        assertEquals(107_600L, TrailerTrim.end("Netflix Türkiye", "X | Fragman", 120_000L, 0L))
        assertEquals(100_000L, TrailerTrim.end("Netflix", "X", 120_000L, 100_000L))
        assertEquals(0L, TrailerTrim.end("Netflix", "X", 45_000L, 0L))
    }

    /** kullanıcı, 23 Aralık: trailers went before "şu tarihte sinemalarda" could be read. */
    @Test fun lexiasOwnPlayerPlaysToTheEndToo() {
        // Whole: no cut, the player's own end.
        assertEquals(null, HeroTrailer.untilCut(position = 118_000, duration = 120_000, end = 0))
        assertEquals(null, HeroTrailer.untilCut(position = 118_000, duration = 120_000, end = 120_000))
        // A card at the end: up to the card, not before it.
        assertEquals(2_600L, HeroTrailer.untilCut(position = 138_000, duration = 161_000, end = 140_600))
        assertEquals(0L, HeroTrailer.untilCut(position = 140_600, duration = 161_000, end = 140_600))
        assertEquals(0L, HeroTrailer.untilCut(position = 141_000, duration = 161_000, end = 140_600))
        // Its length is not known yet, or it is very short.
        assertEquals(null, HeroTrailer.untilCut(position = 0, duration = -9_223_372_036_854_775_807L, end = 0))
        assertEquals(null, HeroTrailer.untilCut(position = 7_000, duration = 9_000, end = 6_000))
    }
}
