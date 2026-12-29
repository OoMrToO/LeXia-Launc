package tv.lexia.launcher

import android.app.Application
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

/**
 * kullanıcı, 24 Aralık: "otomatik çeviri … altyazı bulamadığımız fragmanlara", for the foreign trailers in
 * their own language: what is said, sentence by sentence, in Turkish, long enough on the screen to be read.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class TrailerWordsTest {

    private val server = MockWebServer()
    private val asked = java.util.Collections.synchronizedList(mutableListOf<String>())
    private var first: (JSONArray) -> MockResponse = { lines -> answer(lines) }
    private var second = MockResponse().setResponseCode(500)
    private var texts = HashMap<String, String>()
    /** So many questions for a text end with the line cut. */
    private var broken = 0

    private fun answer(lines: JSONArray) = MockResponse().setBody(JSONArray().put(JSONArray().also { out ->
        // Of the talk each line, inside its own mark; then those asked by themselves.
        for (i in 0 until lines.length()) out.put(lines.getString(i).let { if (it.startsWith("<a ")) it.replace(Regex("(<a i=\\d+>)"), "$1TR ") else "TR $it" })
    }).toString())

    @Before fun open() {
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(r: RecordedRequest): MockResponse {
                if (r.requestUrl!!.encodedPath == "/text" && broken-- > 0) return MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.DISCONNECT_AFTER_REQUEST)
                asked += r.path!!.substringBefore('?') + (if ("tlang" in r.path!!) " tlang" else "")
                return when (r.requestUrl!!.encodedPath) {
                    "/first" -> first(JSONArray(r.body.readUtf8()).getJSONArray(0).getJSONArray(0))
                    "/second" -> second
                    else -> texts[r.requestUrl!!.queryParameter("v") + (if ("tlang" in r.path!!) "+tr" else "")]
                        ?.let { MockResponse().setBody(it) } ?: MockResponse().setResponseCode(429)
                }
            }
        }
        server.start()
        TrailerWords.reset(server.url("/first").toString(), server.url("/second").toString(), null)
    }

    @After fun close() = server.shutdown()

    private fun text(language: String, heard: Boolean = false, v: String = language + heard) =
        TrailerText(language, heard, server.url("/text?v=$v").toString())

    /** People-made: whole lines with their times. */
    private fun lines(vararg l: Triple<Int, Int, String>) = JSONObject().put("events", JSONArray().also { a ->
        for ((from, to, t) in l) a.put(JSONObject().put("tStartMs", from).put("dDurationMs", to - from)
            .put("segs", JSONArray().put(JSONObject().put("utf8", t))))
    }).toString()

    /** Machine-made: rows of words, each with its own time, and an empty line after each row. */
    private fun heard(vararg rows: Pair<Int, List<Pair<String, Int>>>) = JSONObject().put("events", JSONArray().also { a ->
        a.put(JSONObject().put("tStartMs", 0).put("dDurationMs", 148741).put("id", 1))
        for ((at, words) in rows) {
            a.put(JSONObject().put("tStartMs", at).put("dDurationMs", 4000).put("wWinId", 1).put("segs", JSONArray().also { s ->
                words.forEachIndexed { i, (w, off) -> s.put(JSONObject().put("utf8", if (i == 0) w else " $w").also { if (off > 0) it.put("tOffsetMs", off) }) }
            }))
            a.put(JSONObject().put("tStartMs", at + 1990).put("dDurationMs", 2010).put("wWinId", 1).put("aAppend", 1)
                .put("segs", JSONArray().put(JSONObject().put("utf8", "\n"))))
        }
    }).toString()

    private fun facts(title: String, channel: String, vararg texts: TrailerText, label: String = "", sound: Boolean = false) =
        TrailerFacts(title, channel, texts.toList(), label, sound)

    /**
     * kullanıcı, 25 Aralık: a dubbed trailer's lines are for the silence only, an original one's always.
     * The trailers and their texts as YouTube lists them (24 Aralık).
     */
    @Test fun whichTrailersSpeakTurkish() {
        val heardTr = text("tr", heard = true)
        val heardEn = text("en", heard = true)
        val own = text("tr-TR")
        for (f in listOf(
            facts("Şapkalı Kedi | Türkçe Dublajlı 3. Fragman", "WarnerBrosTurkey", heardTr),
            facts("ANGRY BIRDS FİLMİ 3 | Yeni Fragman", "United International Pictures", heardTr),
            facts("Blue Cave - Official Trailer | Prime Video", "Prime Video", heardTr),
            facts("Blade Runner 2099 | Tanıtım Fragmanı | Prime Video Türkiye", "Amazon Prime Video Türkiye", heardTr, own),
            facts("Rüzgara Bırak | Resmi Fragman | Netflix", "Netflix Türkiye", text("tr")),
            facts("Dune | Türkçe Dublajlı Fragman", "WarnerBrosTurkey"),
            facts("Fragman", "atv", label = "Türkçe dublaj fragman"),
            facts("Venom - Official Trailer", "Sony", heardEn, sound = true)
        )) assertTrue(f.title, f.spoken)
        for (f in listOf(
            facts("Blade Runner 2099: Bıçak Sırtı - Son Fragman | Prime Video Türkiye", "Amazon Prime Video Türkiye", heardEn, own, label = "Türkçe dublaj fragman (1)"),
            facts("Vahşi At Dokuz | Yeni Resmi Fragman | Şimdi Sinemalarda", "Disney Studios Türkiye", heardEn, label = "Türkçe fragman"),
            facts("Örümcek-Adam - Türkçe Alt Yazılı Son Fragman", "Sony Filmleri Türkiye", label = "Türkçe dublaj fragman"),
            facts("Storm - Official Trailer | Prime Video", "Prime Video", text("fr", heard = true), text("en")),
            facts("F1 - Official Trailer", "Apple TV", text("en"), text("tr")),
            facts("", "")
        )) assertTrue(f.title, !f.spoken)
    }

    /** Two lines of words over each other would be worse than none: what the picture itself carries is known. */
    @Test fun whichPicturesCarryWords() {
        val heardEn = text("en", heard = true)
        val heardKo = text("ko", heard = true)
        for (f in listOf(
            facts("Vahşi At Dokuz | Yeni Resmi Fragman | Şimdi Sinemalarda", "Disney Studios Türkiye", heardEn),
            facts("AĞZIMDAN KAÇTI / I SWEAR | 1 MAYIS'TA BAŞKA SİNEMA'DA!", "Başka Sinema", heardEn),
            facts("Örümcek-Adam - Türkçe Alt Yazılı Son Fragman", "Sony Filmleri Türkiye", heardEn),
            facts("Emily in Paris | Resmi Fragman | Netflix", "Netflix Türkiye"),
            facts("DIGGER", "WarnerBrosTurkey", heardEn),
            facts("", "", label = "Türkçe altyazılı fragman")
        )) assertTrue(f.title, f.subtitled)
        for (f in listOf(
            facts("Şapkalı Kedi | Türkçe Dublajlı 3. Fragman", "WarnerBrosTurkey", text("tr", heard = true)),
            facts("Blade Runner 2099 - Son Fragman | Prime Video Türkiye", "Amazon Prime Video Türkiye", heardEn, text("tr-TR")),
            // Called Turkish by the catalogue, but the upload is not.
            facts("The Pitt | Season 1 Official Trailer", "HBO Max UK", heardEn, label = "Türkçe fragman"),
            facts("Anora | Orijinal Fragman", "Box Office Türkiye", heardEn),
            facts("", "", label = "Orijinal fragman")
        )) assertTrue(f.title, !f.subtitled)
        // A third language on an English page: its lines are in the picture in English.
        assertTrue(facts("DECISION TO LEAVE | Official Trailer | Now Streaming on MUBI", "MUBI", heardKo).foreignWords)
        assertTrue(!facts("Culpa Nuestra - Tráiler | Prime Video España", "Amazon Prime Video España", text("es", heard = true)).foreignWords)
        assertTrue(!facts("F1 - Official Trailer", "Apple TV", heardEn).foreignWords)
        assertTrue(!facts("Storm - Official Trailer", "Prime Video", text("fr", heard = true), text("en")).foreignWords)
    }

    @Test fun whichTextBecomesTheLines() {
        val heardTr = text("tr", heard = true)
        val heardEn = text("en", heard = true)
        val own = text("tr")
        val en = text("en-US")
        val ko = text("ko")
        assertEquals(own, TrailerWords.pick(facts("F1 - Official Trailer", "", en, own, heardTr)))
        // What people wrote in Turkish is never translated again from the English beside it.
        assertEquals(own, TrailerWords.pick(facts("F1 - Official Trailer", "", en, own)))
        // Turkish speech: what the machine wrote down, never another language's text.
        assertEquals(heardTr, TrailerWords.pick(facts("F1 - Türkçe Dublaj", "", en, heardTr)))
        assertNull(TrailerWords.pick(facts("F1 - Türkçe Dublaj", "", heardEn)))
        // Its picture carries the Turkish words already.
        assertNull(TrailerWords.pick(facts("F1 | Resmi Fragman", "", heardEn)))
        assertNull(TrailerWords.pick(facts("F1 - Official Trailer", "")))
        // Else another language's, people-made before machine-made, English before the others.
        assertEquals(en, TrailerWords.pick(facts("F1 - Official Trailer", "", heardEn, ko, en)))
        assertEquals(ko, TrailerWords.pick(facts("F1 - Official Trailer", "", heardEn, ko)))
    }

    @Test fun whatAMachineHeard_isReadAsSentences() {
        val s = TrailerWords.sentences(heard(
            3840 to listOf("So," to 0, "what" to 800, "have" to 920, "you" to 1000, "been" to 1040, "up" to 1160, "to" to 1320, "the" to 1400, "last" to 1480),
            5840 to listOf("four" to 0, "years?" to 320, "Nothing." to 900)
        ))
        assertEquals(listOf("So, what have you been up to the last four years?", "Nothing."), s.map { it.text })
        assertEquals(3840L, s[0].words.first().from)
        assertEquals(6160L, s[0].words.last().from)
        assertEquals(6740L, s[1].words.first().from)
    }

    @Test fun whatPeopleWrote_oneSentenceOverTwoLinesIsOne_andOnlyWhatIsSaid() {
        val s = TrailerWords.sentences(lines(
            Triple(1000, 2500, "[dramatic music]"),
            Triple(3000, 4500, "In a world where"),
            Triple(4600, 6000, "nothing is\nwhat it seems."),
            Triple(7000, 9000, "- Who are you?\n- (sighs) Nobody."),
            Triple(9500, 10500, "♪ La la la ♪"),
            Triple(11000, 12000, "DRASA: They &amp; we wait."),
            Triple(15000, 16000, "Mr. Fox is here."),
            // The speaker's name on a row of its own ("Luck").
            Triple(17000, 18000, "Sam:\nI've blamed bad luck."),
        ))
        assertEquals(listOf("In a world where nothing is what it seems.", "Who are you?", "Nobody.", "They & we wait.", "Mr. Fox is here.",
            "I've blamed bad luck."), s.map { it.text })
        assertEquals(3000L, s[0].words.first().from)
        assertEquals(6000L, s[0].words.last().to)
        assertTrue(s[1].words.last().to <= s[2].words.first().from)
    }

    /** An older machine text has no full stops: it is cut where the speaker takes a breath, and never runs on for ever. */
    @Test fun withoutFullStops_itIsCutAtBreaths() {
        var t = 1000
        val rows = (0 until 12).map { r -> t to (0 until 6).map { i -> "word${r * 6 + i}" to i * 300 }.also { t += 1800 + if (r % 2 == 1) 700 else 0 } }
        val s = TrailerWords.sentences(heard(*rows.toTypedArray()))
        assertTrue(s.map { it.words.size }.toString(), s.all { it.words.size in 4..20 })
        assertEquals(72, s.sumOf { it.words.size })
        assertEquals("word12", s[1].words.first().text)
        // A word or two by themselves in such a text say nothing ("vinç peygamberdevesi").
        val lone = TrailerWords.sentences(heard(500 to listOf("monkey" to 0), 9000 to listOf("crane" to 0, "mantis" to 300), *rows.map { it.first + 20_000 to it.second }.toTypedArray()))
        assertEquals(72, lone.sumOf { it.words.size })
    }

    @Test fun aLongSentenceComesInPieces_inStepWithWhatIsSaid() {
        val said = TrailerWords.sentences(lines(
            Triple(1000, 4000, "Every man who has ever crossed this desert told me the same thing,"),
            Triple(5500, 9000, "that nobody comes back the way they were before they left home, and nobody ever will.")
        )).single()
        val tr = "Bu çölü geçen her adam bana aynı şeyi söyledi, kimse evden ayrılmadan önceki haliyle geri dönmez ve dönmeyecek."
        val out = TrailerWords.spread(said, tr)
        assertEquals(2, out.size)
        assertEquals(tr, out.joinToString(" ") { it.text.replace('\n', ' ') })
        assertTrue(out[0].text, out[0].text.endsWith("söyledi,"))
        assertEquals(1000L, out.first().from)
        assertEquals(9000L, out.last().to)
        // The speaker's pause between the two is a pause here too.
        assertEquals(4000L, out[0].to)
        assertEquals(5500L, out[1].from)
        for (l in out) for (row in l.text.split('\n')) assertTrue(row, row.length <= 44)
        for (l in out) assertTrue(l.text, l.text.count { it == '\n' } <= 1)
    }

    @Test fun twoRowsAreEven() {
        assertEquals("Kısa bir cümle.", TrailerWords.rows("Kısa bir cümle."))
        assertEquals("Bu evrende hiçbir şey sonsuza dek\nkaybolmaz, sadece şekil değiştirir.", TrailerWords.rows("Bu evrende hiçbir şey sonsuza dek kaybolmaz, sadece şekil değiştirir."))
    }

    @Test fun eachStaysLongEnoughToBeRead_andTwoQuickOnesStandTogether() {
        fun l(from: Long, to: Long, t: String) = TrailerLine(from, to, t)
        val out = TrailerWords.settle(listOf(
            l(1000, 1300, "Hayır."), l(1350, 1700, "Dur!"), l(4000, 4300, "Şimdi ne yapacağız biz?"),
            l(9000, 12000, "Bu uzun bir söz."), l(12200, 14000, "Bu da ardından gelen.")
        ))
        assertEquals("Hayır.\nDur!", out[0].text)
        assertEquals(1000L, out[0].from)
        assertTrue("${out[0].to}", out[0].to in 2200..3990)
        assertTrue("${out[1].to}", out[1].to - out[1].from >= 1300)
        assertEquals("no blink between two that follow", out[3].from, out[2].to)
        for (i in 1 until out.size) assertTrue(out[i - 1].to <= out[i].from)
    }

    @Test fun theWholeTrailerIsAskedAtOnce_andComesBackInTurkish() {
        first = { lines ->
            // As one talk, and each by itself too, in the one question.
            assertEquals(3, lines.length())
            assertEquals("<a i=0>It is over.</a> <a i=1>Tom &amp; I can&#39;t &lt;wait&gt;.</a>", lines.getString(0))
            assertEquals("Tom &amp; I can&#39;t &lt;wait&gt;.", lines.getString(2))
            MockResponse().setBody("""[["<a i=0>it's over.</a> <a i=1>Tom &amp; ben <b>bekleyemeyiz</b>&#39;.</a>","Yanlış.","Yanlış."]]""")
        }
        texts["enfalse"] = lines(Triple(1000, 2500, "It is over."), Triple(4000, 6000, "Tom & I can't <wait>."))
        val out = load("AAAAAAAAAAA", text("en"))!!.lines
        assertEquals(listOf("İt's over.", "Tom & ben bekleyemeyiz'."), out.map { it.text })
        assertEquals(listOf("/text", "/first"), asked)
    }

    /** 26 Aralık: a line is understood by those around it ("Run!" was "Koşmak!"); where the talk came back tangled, by itself. */
    @Test fun aLineThatCameBackTangledIsTheOneAskedByItself() {
        val said = listOf("Run!", "I promised.", "I will protect you.", "This December,")
        fun back(talk: String) = TrailerWords.untangled(talk, said)
        assertEquals(mapOf(0 to "Kaç!", 1 to "Söz verdim.", 2 to "Seni koruyacağım.", 3 to "Bu Aralık"),
            back("<a i=0>Kaç!</a> <a i=\"1\">Söz verdim.</a> <a i='2'>Seni  koruyacağım.</a> <a i=3>Bu Aralık</a>"))
        // Two grown into one sentence: the first has no end.
        assertEquals(setOf(0, 2), back("<a i=0>Kaç!</a> <a i=1>Söz verdim</a> <a i=2>seni koruyacağıma.</a>").keys)
        // Words left outside belong to one of the two beside them; a stray full stop to nobody.
        assertEquals(setOf(0, 3), back("<a i=0>Kaç!</a> <a i=1>Söz verdim.</a> seni <a i=2>koruyacağım.</a> . <a i=3>Bu Aralık</a>").keys)
        // Twice, one in the other, empty, or not one of ours.
        assertEquals(setOf(3), back("<a i=0>Kaç!</a> <a i=0>Koş!</a> <a i=1>Söz <a i=2>verdim.</a></a> <a i=3>Bu Aralık</a> <a i=9>Ne?</a>").keys)
        assertEquals(emptySet<Int>(), back("Kaç! Söz verdim.").keys)

        texts["enfalse"] = lines(Triple(1000, 2500, "Run!"), Triple(4000, 6000, "I promised."), Triple(8000, 9500, "Hold on."))
        first = { MockResponse().setBody("""[["<a i=0>Kaç!</a> <a i=1>Söz verdim</a> <a i=2>dayan.</a>","Koşmak!","Söz verdim.","Bekle."]]""") }
        assertEquals(listOf("Kaç!", "Söz verdim.", "Dayan."), load("AAAAAAAAAAA", text("en"))!!.lines.map { it.text })
    }

    /** A long trailer is asked as several talks; none of its lines is lost between them. */
    @Test fun aLongTalkIsAskedInParts() {
        val all = (0 until 60).map { "Line number $it is about this many letters long, more or less so." }
        texts["enfalse"] = lines(*all.mapIndexed { i, t -> Triple(i * 5000, i * 5000 + 4000, t) }.toTypedArray())
        var talks = 0
        first = { lines ->
            talks = lines.length() - all.size
            MockResponse().setBody(JSONArray().put(JSONArray((0 until lines.length()).map { i -> lines.getString(i).replace("Line number", if (i < talks) "Satır" else "Tek") })).toString())
        }
        val out = load("AAAAAAAAAAA", text("en"))!!.lines
        assertTrue("$talks", talks in 2..3)
        assertEquals(60, out.size)
        assertTrue(out.all { it.text.startsWith("Satır") })
        assertEquals(listOf("/text", "/first"), asked)
    }

    /** The line to YouTube broke off for a moment: asked once more. */
    @Test fun aBrokenLineIsAskedAgain() {
        texts["enfalse"] = lines(Triple(1000, 2500, "Run."))
        broken = 1
        assertEquals(listOf("TR Run."), load("AAAAAAAAAAA", text("en"))!!.lines.map { it.text })
        broken = 99
        assertNull(load("BBBBBBBBBBB", text("en")))
        broken = 0
    }

    /** The translator shouts short words ("No!" → "HAYIR!"); what was shouted stays so. */
    @Test fun aShortWordIsNotShouted() {
        texts["enfalse"] = lines(Triple(1000, 2500, "No!"), Triple(4000, 6000, "FBI!"), Triple(8000, 9000, "Is it him?"))
        first = { MockResponse().setBody("""[["<a i=0>HAYIR!</a> <a i=1>FBI!</a> <a i=2>O mu?</a>","-","-","-"]]""") }
        assertEquals(listOf("Hayır!", "FBI!", "O mu?"), load("AAAAAAAAAAA", text("en"))!!.lines.map { it.text })
    }

    @Test fun oneDoorShut_theNextIsTried_andAtLastYouTubesOwnTranslation() {
        texts["enfalse"] = lines(Triple(1000, 2500, "It is over."), Triple(4000, 6000, "Run."))
        first = { MockResponse().setResponseCode(403) }
        second = MockResponse().setBody("""{"sentences":[{"trans":"Bitti.\n"},{"trans":"Kaç."}],"src":"en"}""")
        assertEquals(listOf("Bitti.", "Kaç."), load("AAAAAAAAAAA", text("en"))!!.lines.map { it.text })
        second = MockResponse().setResponseCode(503)
        texts["enfalse+tr"] = lines(Triple(1000, 2500, "Bitti artık."))
        assertEquals(listOf("Bitti artık."), load("BBBBBBBBBBB", text("en"))!!.lines.map { it.text })
        texts.remove("enfalse+tr")
        assertNull("could not be had: not the same as none", load("CCCCCCCCCCC", text("en")))
    }

    /** An answer with a line too few would put every line after it on the wrong words. */
    @Test fun anAnswerThatDoesNotMatchIsNotUsed() {
        texts["enfalse"] = lines(Triple(1000, 2500, "It is over."), Triple(4000, 6000, "Run."))
        first = { MockResponse().setBody("""[["Bitti."]]""") }
        second = MockResponse().setBody("""{"sentences":[{"trans":"Bitti.\nKaç."}]}""")
        assertEquals(listOf("Bitti.", "Kaç."), load("AAAAAAAAAAA", text("en"))!!.lines.map { it.text })
        // One too many: which belongs to which is not known.
        first = { MockResponse().setBody("""[["-","Bu","bitti.","Kaç."]]""") }
        assertEquals(listOf("Bitti.", "Kaç."), load("BBBBBBBBBBB", text("en"))!!.lines.map { it.text })
    }

    private fun load(id: String, vararg texts: TrailerText, title: String = "Official Trailer") =
        TrailerWords.load(id, facts(title, "", *texts), "TV")

    @Test fun itsOwnTurkishIsNotTranslated_andNothingThereIsNoError() {
        texts["trfalse"] = lines(Triple(1000, 2500, "- Kimsin sen?\n- Hiç kimse."), Triple(3000, 4000, "[müzik]"))
        val out = load("AAAAAAAAAAA", text("en", heard = true), text("tr"))!!
        assertEquals(listOf("- Kimsin sen?\n- Hiç kimse."), out.lines.map { it.text })
        assertTrue(!out.spoken)
        assertEquals(listOf("/text"), asked)
        assertEquals(0, load("BBBBBBBBBBB")!!.lines.size)
        assertEquals("nothing more was asked", 1, asked.size)
    }

    /** kullanıcı, 25 Aralık: a dubbed trailer has its own words written while it is silent. */
    @Test fun whatADubbedTrailerSays_isWrittenForTheSilence() {
        texts["trtrue"] = heard(1000 to listOf("Büyük" to 0, "bir" to 300, "şeye" to 500, "hazır" to 800, "ol." to 1200), 4000 to listOf(">> Bu" to 0, "Kasım." to 400))
        val out = load("AAAAAAAAAAA", text("tr", heard = true), text("en", heard = true), title = "Türkçe Dublajlı Fragman")!!
        assertEquals(listOf("Büyük bir şeye hazır ol.", "Bu Kasım."), out.lines.map { it.text })
        assertTrue(out.spoken)
        assertEquals(listOf("/text"), asked)
    }

    /** What an older machine wrote down of Turkish speech is wrong too often ("sen beni Alıçlı kelime ama çok süt"): no lines then. */
    @Test fun poorlyHeardTurkishIsNotShown() {
        val old = "ve bu çizmelik edeyim acımasız yaşla hem burada yok süper bir şey geliyor asla ölmez masallarından"
        texts["trtrue"] = heard(1000 to old.split(' ').mapIndexed { i, w -> w to i * 300 })
        assertEquals(0, load("AAAAAAAAAAA", text("tr", heard = true), title = "Türkçe Dublajlı Fragman")!!.lines.size)
        // Called Turkish, but English is spoken (its picture has the Turkish words).
        texts["trtrue"] = heard(1000 to "There are places in the world that people were never meant to go.".split(' ').mapIndexed { i, w -> w to i * 300 })
        assertEquals(0, load("BBBBBBBBBBB", text("tr", heard = true), title = "VAHŞİ ORMAN / WILDWOOD | 8 OCAK'TA SİNEMALARDA!")!!.lines.size)
        // Only a breath was heard.
        texts["trtrue"] = heard(1000 to listOf("i" to 0))
        assertEquals(0, load("CCCCCCCCCCC", text("tr", heard = true), title = "Türkçe Dublajlı Fragman")!!.lines.size)
    }

    /** The picture has the English lines at its foot: ours stand above them. */
    @Test fun overAThirdLanguageTheLinesStandHigher() {
        texts["kotrue"] = heard(1000 to listOf("그렇게" to 0, "말하진" to 400, "않아요." to 800))
        assertTrue(load("AAAAAAAAAAA", text("ko", heard = true))!!.high)
        texts["entrue"] = heard(1000 to listOf("Run." to 0))
        assertTrue(!load("BBBBBBBBBBB", text("en", heard = true))!!.high)
    }

    /** 29 Aralık: the first door took the question and said nothing; ten seconds of the trailer went by without a line. */
    @Test fun aDoorThatSaysNothingIsNotWaitedForLong() {
        texts["enfalse"] = lines(Triple(1000, 2500, "It is over."), Triple(4000, 6000, "Run."))
        first = { MockResponse().setSocketPolicy(okhttp3.mockwebserver.SocketPolicy.NO_RESPONSE) }
        second = MockResponse().setBody(JSONObject().put("sentences", JSONArray().put(JSONObject().put("trans", "Bitti.\n")).put(JSONObject().put("trans", "Kaç."))).toString())
        val from = System.currentTimeMillis()
        assertEquals(listOf("Bitti.", "Kaç."), load("AAAAAAAAAAA", text("en"))!!.lines.map { it.text })
        val took = System.currentTimeMillis() - from
        assertTrue("$took ms", took < 5_000)
    }

    /** A text that comes empty (YouTube does so at times): the next best one. */
    @Test fun anEmptyTextGivesWayToTheNext() {
        texts["enfalse"] = """{"events":[]}"""
        texts["entrue"] = heard(1000 to listOf("Run." to 0))
        assertEquals(listOf("TR Run."), load("AAAAAAAAAAA", text("en"), text("en", heard = true))!!.lines.map { it.text })
    }

    @Test fun onceTranslated_itIsKept_overARestartToo() {
        val dir = File.createTempFile("yazi", "").let { it.delete(); it.mkdirs(); it }
        TrailerWords.reset(server.url("/first").toString(), server.url("/second").toString(), dir)
        texts["enfalse"] = lines(Triple(1000, 2500, "It is over."), Triple(4000, 6000, "Run and\nhide."))
        texts["trtrue"] = heard(1000 to listOf("Büyük" to 0, "bir" to 300, "şeye" to 500, "hazır" to 800, "ol." to 1200))
        val one = load("AAAAAAAAAAA", text("en"))!!
        load("AAAAAAAAAAA", text("en"))
        assertEquals(2, asked.size)
        load("BBBBBBBBBBB", text("tr", heard = true))
        assertEquals(3, asked.size)
        TrailerWords.reset(server.url("/first").toString(), server.url("/second").toString(), dir)
        val again = load("AAAAAAAAAAA", text("en"))!!
        assertEquals(one.lines, again.lines)
        assertTrue(!again.spoken)
        val spoken = load("BBBBBBBBBBB", text("tr", heard = true))!!
        assertEquals(listOf("Büyük bir şeye hazır ol."), spoken.lines.map { it.text })
        assertTrue(spoken.spoken)
        assertEquals(3, asked.size)
        dir.deleteRecursively()
    }

    /** 29 Aralık: a sign written as a number ("&#128512;") came out as another letter, and an impossible one lost the whole trailer's words. */
    @Test fun aSignWrittenAsANumberStaysItself() {
        val said = listOf("I love it.", "Me too.")
        fun back(first: String) = TrailerWords.untangled("<a i=0>$first</a> <a i=1>Ben de.</a>", said)
        assertEquals(mapOf(0 to "Bay\u0131ld\u0131m \uD83D\uDE00.", 1 to "Ben de."), back("Bay&#305;ld&#305;m &#128512;."))
        assertEquals("Ben de.", back("Bay&#305;ld&#305;m &#99999999999;.")[1])
    }
}
