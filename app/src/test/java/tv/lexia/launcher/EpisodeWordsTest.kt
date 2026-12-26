package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import androidx.test.core.app.ApplicationProvider
import com.nuvio.tv.LeXiaEpisodeWords
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File

/** kullanıcı, 26 Aralık (TV fotoğrafı): "1. Sezon 1. Bölüm · The Boy Who Lived" over a Turkish story. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EpisodeWordsTest {
    private val answers = HashMap<String, String>()
    private var questions = 0

    @Before fun setUp() {
        Smart.useDir(File(ApplicationProvider.getApplicationContext<Application>().filesDir, "words-" + System.nanoTime()).apply { mkdirs() })
    }

    @After fun tearDown() { Smart.transport = null; LeXiaEpisodeWords.show = null }

    /** Someone who puts into Turkish what is in [answers], and gives nothing for the rest. */
    private fun translator() {
        Smart.transport = Smart.Transport { _, body ->
            questions++
            val q = JSONArray(JSONObject(String(body)).getJSONArray("contents").getJSONObject(0).getJSONArray("parts").getJSONObject(0).getString("text"))
            val a = JSONArray((0 until q.length()).map { i -> q.getJSONObject(i).let { o ->
                JSONObject().put("episode", o.getInt("episode")).put("title", answers[o.getString("title_en")].orEmpty()).put("overview", answers[o.getString("overview_en")].orEmpty())
            } })
            200 to JSONObject().put("candidates", JSONArray().put(JSONObject().put("content", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", a.toString())))))).toString()
        }
    }

    /** Numbers no series has: the build machine can ask the real TMDB (its actor "Valerie Boyle" came onto the page of number 6). */
    private fun series(id: Int, vararg from: String) = Pick(
        title = "Harry Potter", meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 0.0, year = "2026", genres = emptyList(), runtime = 0, id = 1_999_964_000 + id, kind = "tv", imdbId = "tt1", countries = from.toList()
    )

    private fun ep(n: Int, title: String, story: String = "") = MediaEpisode("tt1:1:$n", title, 1, n, "2026-12-25", overview = story)
    private fun tmdb(vararg e: Pair<String, String>) = { _: Int, _: Int -> e.withIndex().associate { (i, w) -> i + 1 to MediaEpisode("", w.first, 1, i + 1, overview = w.second) } }

    @Test fun theEnglishNameOnTheTurkishPageIsPutIntoTurkish() {
        answers["The Boy Who Lived"] = "Sağ Kalan Çocuk"
        translator()
        val soon = ArrayList<List<MediaEpisode>>()
        val got = EpisodeWords.season(series(1, "GB"), 1, listOf(ep(1, "The Boy Who Lived", "Ten years after…")), 1,
            tmdb("The Boy Who Lived" to "Harry gizemli bir mektup alır.")) { soon += it }!!.single()
        assertEquals("Sağ Kalan Çocuk", EpisodeWords.name(got, false))
        assertEquals("Harry gizemli bir mektup alır.", EpisodeWords.story(got, false))
        // The Turkish story did not wait for the name, and no English stood there meanwhile.
        assertEquals("Harry gizemli bir mektup alır.", EpisodeWords.story(soon.single().single(), false))
        assertEquals("", EpisodeWords.name(soon.single().single(), false))
        assertEquals(1, questions)
    }

    @Test fun withNobodyToPutItIntoTurkishItsNumberStandsAlone() {
        val got = EpisodeWords.season(series(2, "US"), 1, listOf(ep(1, "The Boy Who Lived", "Ten years after his parents."), ep(2, "Silence")), 1,
            tmdb("The Boy Who Lived" to "", "Sessizlik" to ""))!!
        assertEquals(listOf("", "Sessizlik"), got.map { EpisodeWords.name(it, false) })
        assertEquals("", EpisodeWords.story(got[0], false))
        // The add-on's own name stays underneath: whether an undated episode is out is told by it.
        assertEquals("The Boy Who Lived", got[0].title)
        assertNull(EpisodeWords.season(series(2, "US"), 1, listOf(ep(1, "The Boy Who Lived")), 1, { _, _ -> emptyMap() }))
    }

    @Test fun aTurkishSeriesKeepsItsOwnWords() {
        translator()
        val film = series(3, "TR")
        val got = EpisodeWords.season(film, 1, listOf(ep(1, "Final", "Ezel kaybolur.")), 1, tmdb("1. Bölüm" to ""))!!.single()
        assertEquals("Final", EpisodeWords.name(got, EpisodeWords.isLocal(film)))
        assertEquals("Ezel kaybolur.", EpisodeWords.story(got, EpisodeWords.isLocal(film)))
        assertEquals(0, questions)
    }

    @Test fun whatReadsAsTurkish() {
        for (t in listOf("Sağ Kalan Çocuk", "Gece ve Gündüz", "Yeni Bir Gün", "Kış Geliyor")) assertTrue(t, LeXiaEpisodeWords.turkish(t))
        for (t in listOf("The Boy Who Lived", "Pilot", "Winter Is Coming", "Déjà Vu", "Über Alles", "La casa de papel", "Harry gets a mysterious letter.")) assertFalse(t, LeXiaEpisodeWords.turkish(t))
    }

    /** The player's own details say the English name whatever it was handed: on the pause screen and before the film. */
    @Test fun thePauseScreenSaysItInTurkish() {
        val stage = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888), series = true)
        try {
            fun pause() = stage.playing { it.copy(isPlaying = false, showPauseOverlay = true, currentEpisodeTitle = "The Boy Who Lived") }
            fun words() = stage.texts().map { it.first }
            LeXiaEpisodeWords.show = LeXiaEpisodeWords.Show(setOf("tt0000001"), false, emptyMap())
            assertTrue("${words()}", stage.until(8_000, ::pause) { "2. Sezon 5. Bölüm" in words() })
            assertFalse("${words()}", words().any { "Boy" in it })
            // It comes while the film is paused: written there by itself.
            LeXiaEpisodeWords.show = LeXiaEpisodeWords.Show(setOf("tt0000001"), false, mapOf("2:5" to LeXiaEpisodeWords.Words("Sağ Kalan Çocuk", "")))
            assertTrue("${words()}", stage.until(8_000, ::pause) { "2. Sezon 5. Bölüm  ·  Sağ Kalan Çocuk" in words() })
        } finally { stage.close() }
    }

    private fun words(v: android.view.View): List<String> =
        listOfNotNull((v as? android.widget.TextView)?.takeIf { it.visibility == android.view.View.VISIBLE }?.text?.toString()) +
            if (v is android.view.ViewGroup) (0 until v.childCount).flatMap { words(v.getChildAt(it)) } else emptyList()

    /** The screen's words, until [done] says they are right (or a while has gone). */
    private fun <A : android.app.Activity> words(a: A, done: (List<String>) -> Boolean): List<String> {
        val end = System.currentTimeMillis() + 20_000
        while (true) {
            org.robolectric.Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            val now = words(a.window.decorView)
            if (done(now) || System.currentTimeMillis() > end) return now
            Thread.sleep(20)
        }
    }

    private val potter = listOf(ep(1, "The Boy Who Lived", "Ten years after."), ep(2, "Diagon Alley", "Harry goes shopping."))
    private fun english(words: List<String>) = words.filter { w -> listOf("Boy", "Alley", "after", "shopping").any { it in w } }

    /** The film's page and the list of episodes before the sources: what was put into Turkish, a bare number for the rest. */
    @Test fun theCardsAreTurkish() {
        answers["The Boy Who Lived"] = "Sağ Kalan Çocuk"; answers["Ten years after."] = "Bir mektup gelir."
        translator()
        val app = ApplicationProvider.getApplicationContext<Application>()
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        org.robolectric.shadows.ShadowChoreographer.setPaused(true)
        org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(16))
        DetailActivity.episodeSource = { potter }
        try {
            val film = series(6, "GB")
            val page = org.robolectric.Robolectric.buildActivity(DetailActivity::class.java, android.content.Intent(app, DetailActivity::class.java)
                .putExtra("film", film.toJson().toString()).putExtra("full", true)).setup()
            val onPage = words(page.get()) { "1. Sağ Kalan Çocuk" in it }
            assertTrue("$onPage", "1. Sağ Kalan Çocuk" in onPage && "2. Bölüm" in onPage)
            assertEquals(emptyList<String>(), english(onPage))
            page.pause().stop().destroy()

            // Another series: the answer of the first is kept, and a new page would show it at once.
            val list = org.robolectric.Robolectric.buildActivity(MediaSourcePickerActivity::class.java, android.content.Intent(app, MediaSourcePickerActivity::class.java)
                .putExtra("media.pick", series(7, "GB").toJson().toString())).setup()
            // No add-on in a test: the page says so first, then it is given its list.
            words(list.get()) { "Kaynak ekle" in it }
            val c = MediaSourcePickerActivity::class.java
            c.getDeclaredField("episodes").apply { isAccessible = true }.set(list.get(), potter)
            c.getDeclaredMethod("showEpisodes", Boolean::class.java).apply { isAccessible = true }.invoke(list.get(), false)
            assertEquals("nothing English while the words are on their way", emptyList<String>(), english(words(list.get().window.decorView)))
            val inList = words(list.get()) { "Sağ Kalan Çocuk" in it }
            assertTrue("$inList", listOf("Sağ Kalan Çocuk", "Bir mektup gelir.", "2. Bölüm").all { it in inList })
            assertEquals(emptyList<String>(), english(inList))
            list.pause().stop().destroy()
        } finally {
            DetailActivity.episodeSource = null; Net.onlyHosts = null
            org.robolectric.shadows.ShadowChoreographer.setPaused(false)
            org.robolectric.shadows.ShadowChoreographer.setFrameDelay(java.time.Duration.ofMillis(1))
        }
    }

    @Test fun theEpisodeListInThePlayerIsTurkishToo() {
        fun video(n: Int, title: String, story: String) = com.nuvio.tv.domain.model.Video("tt1:1:$n", title, null, null, season = 1, episode = n, overview = story)
        val meta = com.nuvio.tv.domain.model.Meta(
            id = "tt1", type = com.nuvio.tv.domain.model.ContentType.SERIES, name = "Harry Potter", poster = null, posterShape = com.nuvio.tv.domain.model.PosterShape.POSTER,
            background = null, logo = null, description = null, releaseInfo = null, imdbRating = null, genres = emptyList(), runtime = null, director = emptyList(), cast = emptyList(),
            videos = listOf(video(1, "The Boy Who Lived", "Ten years after."), video(2, "Diagon Alley", "Harry goes shopping.")), country = null, awards = null, language = null, links = emptyList()
        )
        val fix = LeXiaEpisodeWords::class.java.methods.first { it.name.startsWith("fix") }
        fun shown() = (fix.invoke(LeXiaEpisodeWords, meta) as com.nuvio.tv.domain.model.Meta).videos.map { it.title to it.overview }
        assertEquals("The Boy Who Lived", shown()[0].first)
        EpisodeWords.toPlayer(series(5, "GB"), "tt1", "tt1:1:1", listOf(ep(1, "The Boy Who Lived").copy(name = "Sağ Kalan Çocuk", story = "Bir mektup gelir."), ep(2, "Diagon Alley")))
        assertEquals(listOf("Sağ Kalan Çocuk" to "Bir mektup gelir.", "2. Bölüm" to null), shown())
    }
}
