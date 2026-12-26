package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger

/** Akıllı veri on the TV: no key in the APK, quota, broken answers, one question per title at a time. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class SmartTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()
    private val calls = AtomicInteger()
    private lateinit var dir: File

    @Before
    fun setUp() {
        dir = File(app.filesDir, "smart-" + System.nanoTime()).apply { mkdirs() }
        Smart.useDir(dir)
        calls.set(0)
    }

    @After
    fun tearDown() {
        Smart.transport = null
    }

    private fun film(id: Int) = Pick(
        title = "Film $id", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 0.0, year = "2024", genres = emptyList(), runtime = 0, id = id
    )

    private fun reply(answer: Any): Pair<Int, String> {
        val parts = JSONArray().put(JSONObject().put("text", answer.toString()))
        return 200 to JSONObject().put("candidates", JSONArray().put(JSONObject()
            .put("content", JSONObject().put("parts", parts)))).toString()
    }

    private val good = JSONObject().put("tr_title", "").put("overview", "Bir özet.").put("tagline", "")
        .put("genres", JSONArray(listOf("Dram", "Uydurma"))).put("moods", JSONArray()).put("topics", JSONArray())
        .put("family", "uygun").put("family_note", "")

    private fun serve(vararg replies: () -> Pair<Int, String>) {
        val queue = ArrayDeque(replies.toList())
        Smart.transport = Smart.Transport { _, _ ->
            calls.incrementAndGet()
            queue.removeFirst()()
        }
    }

    @Test
    fun theApkHasNoKey() {
        assertFalse(BuildConfig::class.java.declaredFields.any { it.name.contains("GEMINI", true) })
        Smart.transport = null
        assertFalse(Smart.enabled)
        assertNull(Smart.learn(film(1), "An overview.", ""))
    }

    @Test
    fun anAnswerIsKeptAndNotAskedAgain() {
        serve({ reply(good) })
        val info = Smart.learn(film(2), "An overview.", "")
        assertNotNull(info)
        assertEquals(listOf("Dram"), info!!.genres)
        assertEquals("Bir özet.", info.overview)
        assertNotNull(Smart.learn(film(2), "An overview.", ""))
        assertEquals(1, calls.get())
    }

    @Test
    fun quotaEndsTheDay() {
        serve({ 429 to "" })
        assertNull(Smart.learn(film(3), "", ""))
        serve({ reply(good) })
        assertNull(Smart.learn(film(4), "", ""))
        // Only the question that got the 429.
        assertEquals(1, calls.get())
    }

    @Test
    fun aMissingModelFallsBackToTheNext() {
        serve({ 404 to "" }, { reply(good) })
        assertNotNull(Smart.learn(film(5), "", ""))
        assertEquals(2, calls.get())
    }

    @Test
    fun aNetworkErrorOrBrokenAnswerWaitsAFewDays() {
        serve({ throw java.io.IOException("no route") })
        assertNull(Smart.learn(film(6), "", ""))
        serve({ reply(good) })
        assertNull(Smart.learn(film(6), "", ""))
        // Only the first, failed question.
        assertEquals(1, calls.get())
        // Another title is still asked.
        serve({ 200 to "{not json" })
        assertNull(Smart.learn(film(7), "", ""))
        serve({ reply("[1, 2]") })
        assertNull(Smart.learn(film(8), "", ""))
        serve({ 500 to "" })
        assertNull(Smart.learn(film(9), "", ""))
        assertEquals(4, calls.get())
        serve({ reply(good) })
        assertNull(Smart.learn(film(7), "", ""))
        assertNull(Smart.learn(film(8), "", ""))
        assertNull(Smart.learn(film(9), "", ""))
        assertEquals(4, calls.get())
    }

    @Test
    fun aFailedSeasonIsNotAskedAgain() {
        val eps = listOf(Triple(1, "Pilot", "The start."), Triple(2, "Two", "More."))
        serve({ 503 to "" })
        assertTrue(Smart.episodes(10, 1, eps).isEmpty())
        serve({ reply(JSONArray()) })
        assertTrue(Smart.episodes(10, 1, eps).isEmpty())
        assertEquals(1, calls.get())
    }

    @Test
    fun aSeasonIsAskedOnce() {
        val eps = listOf(Triple(1, "Pilot", "The start."), Triple(2, "Two", "More."))
        val answer = JSONArray().put(JSONObject().put("episode", 1).put("title", "Başlangıç").put("overview", "Özet."))
            .put(JSONObject().put("episode", 9).put("title", "Uydurma").put("overview", ""))
        serve({ reply(answer) })
        val got = Smart.episodes(11, 1, eps)
        assertEquals("Başlangıç" to "Özet.", got[1])
        assertFalse(got.containsKey(9))
        assertEquals(got, Smart.episodes(11, 1, eps))
        assertEquals(1, calls.get())
    }

    /** The words one question asked for: episode → (name, summary). */
    private fun questions(answer: (JSONArray) -> JSONArray): List<Map<Int, Pair<String, String>>> {
        val asked = ArrayList<Map<Int, Pair<String, String>>>()
        Smart.transport = Smart.Transport { _, body ->
            val q = JSONArray(JSONObject(String(body)).getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text"))
            asked += (0 until q.length()).associate { i -> q.getJSONObject(i).let { it.getInt("episode") to (it.getString("title_en") to it.getString("overview_en")) } }
            reply(answer(q))
        }
        return asked
    }

    private fun turkish(q: JSONArray) = JSONArray((0 until q.length()).map { i ->
        val o = q.getJSONObject(i)
        fun tr(k: String) = o.getString(k).let { if (it.isEmpty()) "" else "ş $it" }
        JSONObject().put("episode", o.getInt("episode")).put("title", tr("title_en")).put("overview", tr("overview_en"))
    })

    // 26 Aralık: a weekly series' season was asked when its page was first opened; the episodes that came after stayed English.
    @Test
    fun anEpisodeThatCameSinceIsAskedToo() {
        val asked = questions(::turkish)
        val first = Triple(1, "The Boy Who Lived", "")
        Smart.episodes(20, 1, listOf(first))
        val got = Smart.episodes(20, 1, listOf(first.copy(third = "Harry gets a letter."), Triple(2, "Diagon Alley", "")))
        assertEquals("ş The Boy Who Lived" to "ş Harry gets a letter.", got[1])
        assertEquals("ş Diagon Alley" to "", got[2])
        // The name it knew was not asked again.
        assertEquals(mapOf(1 to ("" to "Harry gets a letter."), 2 to ("Diagon Alley" to "")), asked[1])
        Smart.useDir(dir)
        Smart.episodes(20, 1, listOf(first, Triple(2, "Diagon Alley", "")))
        assertEquals(2, asked.size)
    }

    @Test
    fun aSeasonAskedByAnOlderLeXiaIsAskedOnceMore() {
        File(dir, "ai_local.json").writeText("""{"asked":{"21:1":1},"ep":{"21:1":{"1":["Mektup",""]}}}""")
        Smart.useDir(dir)
        val asked = questions(::turkish)
        val eps = listOf(Triple(1, "Letter", ""), Triple(2, "Diagon Alley", ""))
        assertEquals("Mektup" to "", Smart.episodes(21, 1, eps)[1])
        assertEquals(listOf(mapOf(2 to ("Diagon Alley" to ""))), asked)
    }

    // The door takes 24 KB and gives back 4096 tokens at most: a whole season's summaries do not fit.
    @Test
    fun aLongSeasonFitsThroughTheDoor() {
        var size = 0
        val asked = questions(::turkish)
        val door = Smart.transport!!
        Smart.transport = Smart.Transport { m, b -> size = maxOf(size, String(b).length); door.post(m, b) }
        val eps = (1..60).map { Triple(it, "N$it ".repeat(40), "S$it ".repeat(200)) }
        val got = Smart.episodes(22, 1, eps, from = 31)
        assertEquals((31..40).toList(), got.filter { it.value.second.isNotEmpty() }.keys.sorted())
        assertEquals(40, asked[0].size)
        assertTrue("$size", size < 24 * 1024)
        Smart.episodes(22, 1, eps, from = 41)
        assertEquals((41..50).toList(), asked[1].filter { it.value.second.isNotEmpty() }.keys.sorted())
    }

    @Test
    fun twoScreensAskingTheSameTitleMakeOneQuestion() {
        val gate = CountDownLatch(1)
        Smart.transport = Smart.Transport { _, _ ->
            calls.incrementAndGet()
            gate.await()
            reply(good)
        }
        val results = arrayOfNulls<Smart.Info>(2)
        val threads = (0..1).map { i -> Thread { results[i] = Smart.learn(film(12), "", "") }.apply { start() } }
        Thread.sleep(300)
        gate.countDown()
        threads.forEach { it.join(5_000) }
        assertEquals(1, calls.get())
        assertNotNull(results[0])
        assertNotNull(results[1])
    }

    @Test
    fun theDailyAllowanceHolds() {
        val asked = AtomicInteger()
        Smart.transport = Smart.Transport { _, _ -> asked.incrementAndGet(); reply(good) }
        for (i in 100 until 140) Smart.learn(film(i), "", "")
        assertEquals(25, asked.get())
    }
}
