package tv.lexia.launcher

import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Test

/** 31 Aralık (the user: "yazım hatası var mı"): the stories the TV asks TMDB for itself. */
class StoryWordsTest {
    @Test fun slipsArePutRight() {
        for ((wrong, right) in listOf(
            "Bir adam itirafte bulunmak için gelir." to "Bir adam itirafta bulunmak için gelir.",
            "Kanıt bulunmamasına arağmen" to "Kanıt bulunmamasına rağmen",
            "Üç yahudi kardeş, 1200 yahudinin hayatını" to "Üç Yahudi kardeş, 1200 Yahudinin hayatını",
            "Cumhuriyet Bayramı’ na kadar" to "Cumhuriyet Bayramı’na kadar",
            "Türk istibarat teşkilatından birgün" to "Türk istihbarat teşkilatından bir gün",
            "olduğunu farkeden, onunla şavaşmak" to "olduğunu fark eden, onunla savaşmak",
            "Herşey bir gecede değişir. Birgün, süpriz bir misafir gelir." to "Her şey bir gecede değişir. Bir gün, sürpriz bir misafir gelir.",
            "İtirafte bulunur. Şavaş biter. Ünvanını alır." to "İtirafta bulunur. Savaş biter. Unvanını alır.",
            "Virüs yapar.Bu virüsün , ilacı" to "Virüs yapar. Bu virüsün, ilacı"
        )) assertEquals(right, StoryWords.clean(wrong))
    }

    @Test fun whatIsWellWrittenStays() {
        for (s in listOf("", "Savaş her şeyi değiştirir.", "'Baba' ne dedi?", "Hiçbir gün aynı değil.", "“Babam’ ve ben”", "S.W.A.T ve Ph.D", "Durdu... Sonra?", "The one and only."))
            assertEquals(s, StoryWords.clean(s))
    }

    @Test fun theDaysListHasTheSameWords() {
        val py = File("../scripts/facts.py").readText().substringAfter("SLIPS = [").substringBefore(")]")
        val there = Regex("\\(r\"([^\"]+)\", \"([^\"]+)\"\\)").findAll(py).associate { it.groupValues[1].replace("\\b", "|") to it.groupValues[2] }
        assertEquals(there, StoryWords.SLIPS.toMap())
    }
}
