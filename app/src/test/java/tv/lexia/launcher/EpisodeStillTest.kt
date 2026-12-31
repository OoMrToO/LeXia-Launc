package tv.lexia.launcher

import org.json.JSONArray
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** An episode card never shows an empty box ([EpisodeStill]). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class EpisodeStillTest {
    @Test fun pictureComesFromWhatIsKnown() {
        assertEquals(EpisodeStill.Kind.STILL, EpisodeStill.kind("/s.jpg", "/b.jpg"))
        assertEquals(EpisodeStill.Kind.BACKDROP, EpisodeStill.kind("", "/b.jpg"))
        assertEquals(EpisodeStill.Kind.CARD, EpisodeStill.kind("", ""))
        assertEquals(EpisodeStill.Kind.CARD, EpisodeStill.kind("  ", ""))
    }

    private val list = """[
        {"season":1,"number":1,"airdate":"2026-03-01","image":{"medium":"https://m/1.jpg","original":"https://o/1.jpg"}},
        {"season":1,"number":2,"airdate":"2026-03-08","image":null},
        {"season":1,"number":3,"airdate":"2026-03-15","image":{"medium":"http://m/3.jpg","original":"http://o/3.jpg"}},
        {"season":1,"number":null,"airdate":"2026-03-20","image":{"medium":"https://m/o.jpg","original":"https://o/o.jpg"}}]"""
    private fun ep(n: Int, day: String = "") = MediaEpisode("tt1234567:1:$n", "", 1, n, day)

    /** Only the same episode's own picture: a series numbered otherwise elsewhere must not show another one's. */
    @Test fun theSparePictureIsOfTheSameEpisode() {
        val s = SpareStills.stills(JSONArray(list))
        assertEquals("https://o/1.jpg", SpareStills.pick(s, ep(1, "2026-03-02T01:00:00.000Z")))
        assertEquals("https://o/1.jpg", SpareStills.pick(s, ep(1)))
        assertNull(SpareStills.pick(s, ep(1, "2026-06-01")))
        for (n in 2..4) assertNull("$n", SpareStills.pick(s, ep(n)))
    }

    /** A page of cards asks once for the whole series; an episode still to come is not asked for. */
    @Test fun theSeriesIsAskedOnce() {
        val asked = java.util.Collections.synchronizedList(ArrayList<String>())
        val before = SpareStills.get
        SpareStills.forget()
        SpareStills.get = { u -> asked += u; if ("lookup" in u) """{"id":7}""" else list }
        try {
            val got = ArrayList<String>()
            SpareStills.of(ep(1, "2099-01-01")) { got += it }
            repeat(3) { SpareStills.of(ep(1)) { got += it } }
            val end = System.currentTimeMillis() + 5000
            while (got.size < 3 && System.currentTimeMillis() < end) { Thread.sleep(10); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            SpareStills.of(ep(1)) { got += it }
            assertEquals(List(4) { "https://o/1.jpg" }, got)
            assertEquals(listOf("https://api.tvmaze.com/lookup/shows?imdb=tt1234567", "https://api.tvmaze.com/shows/7/episodes"), asked)
        } finally { SpareStills.get = before; SpareStills.forget() }
    }

    /** 31 Aralık, TV: Eşref Tek's third episode was out and nobody had its picture yet. A frame of its own trailer, of no other episode's. */
    @Test fun withoutAPictureAFrameOfItsOwnTrailer() {
        val before = SpareStills.get
        SpareStills.forget()
        SpareStills.get = { u -> if ("lookup" in u) """{"id":7}""" else list }
        EpisodeTrailers.load(org.json.JSONObject("""{"episode_trailers":[{"id":337372,"video":"Ty1l7N_ChpI","episode":3,"at":1,"of":{"season":1,"episode":3,"date":"2026-12-29"}}],
            "episode_videos":{"337372:1:2":"AAAAAAAAAAA","337372:1:1":"BBBBBBBBBBB","337372:1:4":"javascript:x"}}"""))
        try {
            val got = LinkedHashMap<Int, String>()
            for (n in 1..5) SpareStills.of(ep(n), 337372) { got[n] = it }
            SpareStills.of(ep(3, "2099-01-01"), 337372) { got[99] = it }
            val end = System.currentTimeMillis() + 5000
            while (got.size < 4 && System.currentTimeMillis() < end) { Thread.sleep(10); org.robolectric.shadows.ShadowLooper.idleMainLooper() }
            fun frame(v: String) = "https://i.ytimg.com/vi/$v/maxres2.jpg#orta"
            // Its own picture goes before the trailer's.
            assertEquals(mapOf(1 to "https://o/1.jpg", 2 to frame("AAAAAAAAAAA"), 3 to frame("Ty1l7N_ChpI"), 99 to frame("Ty1l7N_ChpI")), got.toSortedMap())
        } finally { SpareStills.get = before; SpareStills.forget(); EpisodeTrailers.load(org.json.JSONObject()) }
    }
}
