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
