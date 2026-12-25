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

    /**
     * kullanıcı, 24 Aralık: "bazı fragmanlar erken kapanıyor, sonunu göremiyorum". The distributors' own
     * trailers run on under YouTube's end screen: the film's name and "şu tarihte sinemalarda" stand
     * there (measured on 1251 trailers). Only a page that is known to put its own card there is cut.
     */
    @Test fun aFilmStillRunningUnderTheEndScreenIsNeverCut() {
        for (other in listOf("WarnerBrosTurkey", "Warner Bros.", "UIP Türkiye", "Sony Filmleri Türkiye", "Paramount Pictures",
            "KanalD", "TRT 1", "puhutv", "Signature Entertainment", "Boxoffice Trailers", "Beyond the Box Office", "Bir Hayran", "")) {
            assertFalse(other, TrailerTrim.framed(other, zelda))
            assertEquals(0L, TrailerTrim.start(other, zelda))
            assertEquals(other, 0L, TrailerTrim.end(other, zelda, 161_000L, 0L))
            assertEquals(other, 0L, TrailerTrim.end(other, zelda, 161_000L, 150_000L))
        }
        assertTrue(TrailerTrim.framed("Box Office Turkiye", zelda))
    }

    /** The pages whose own card ("SUBSCRIBE", "Abone Ol", their logo) comes up just where the end screen starts. */
    @Test fun aPagesOwnCardIsLeftOut() {
        for (page in listOf("Netflix", "Netflix Türkiye", "Netflix Anime", "Apple TV", "Prime Video", "Amazon Prime Video Türkiye",
            "HBO Max", "HBO", "Focus Features", "Crunchyroll", "Shudder", "tabii resmi", "Beşiktaş Kültür Merkezi (BKM)", "Özen Film", "MUBI Türkiye")) {
            assertEquals(page, 110_000L, TrailerTrim.end(page, "X | Fragman", 120_000L, 110_000L))
            assertEquals(page, 0L, TrailerTrim.start(page, "X | Fragman"))
            // Short teasers have the card too.
            assertEquals(page, 30_000L, TrailerTrim.end(page, "X | Teaser", 40_000L, 30_000L))
        }
        // Only the page itself, not one with its name inside.
        assertEquals(0L, TrailerTrim.end("HBO Hayranları", "X", 120_000L, 110_000L))
    }

    /** Where the end screen starts is not known: some have no card, and their name and date went with the old cut. */
    @Test fun nothingIsCutWithoutKnowingWhere() {
        for (page in listOf("Netflix", "Netflix Türkiye", "Apple TV", "Prime Video"))
            assertEquals(page, 0L, TrailerTrim.end(page, "X | Fragman", 120_000L, 0L))
    }

    /** A long end screen is the channel's promotion; a short one stands over the show's own title. */
    @Test fun someOnlyWithALongEndScreen() {
        assertEquals(100_000L, TrailerTrim.end("atv", "X 5. Bölüm Fragmanı", 120_000L, 100_000L))
        assertEquals(0L, TrailerTrim.end("atv", "X 5. Bölüm Fragmanı", 120_000L, 114_800L))
        assertEquals(0L, TrailerTrim.end("Show TV", "X | Fragman", 120_000L, 114_700L))
        assertEquals(111_000L, TrailerTrim.end("CBS", "X", 120_000L, 111_000L))
    }

    /** NOW's red "ABONE OL" comes 4 to 5 seconds before the end screen, Kanal 7's card too. */
    @Test fun aCardThatComesBeforeTheEndScreen() {
        assertEquals(105_000L, TrailerTrim.end("NOW", "X 8. Bölüm Fragmanı", 120_000L, 108_500L))
        assertEquals(105_000L, TrailerTrim.end("NOW", "X 8. Bölüm Fragmanı", 120_000L, 0L))
        assertEquals(110_200L, TrailerTrim.end("Kanal 7", "X Fragman", 120_000L, 115_000L))
        assertEquals(0L, TrailerTrim.end("NOW", "X", 25_000L, 0L))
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
