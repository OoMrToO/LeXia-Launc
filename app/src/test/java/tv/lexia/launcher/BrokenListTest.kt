package tv.lexia.launcher

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/**
 * One broken entry in a list of titles (the day's file, Listem, a home row) is skipped on its own;
 * before, it emptied the whole list.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BrokenListTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun film(title: String) = JSONObject().put("title", title).put("backdrop", "/$title.jpg").put("poster", "/$title-p.jpg")

    @Test
    fun aBrokenEntryIsSkippedNotTheWholeList() {
        val a = JSONArray().put(film("A")).put(JSONObject.NULL).put(42).put("text").put(film("B"))
        assertEquals(listOf("A", "B"), Pick.all(a).map { it.title })
    }

    @Test
    fun noListIsAnEmptyList() {
        assertEquals(emptyList<Pick>(), Pick.all(null))
    }

    @Test
    fun aBrokenCastOrSimilarEntryKeepsTheTitle() {
        val x = film("C")
            .put("cast", JSONArray().put(JSONObject().put("name", "Oyuncu")).put(JSONObject.NULL).put(7))
            .put("similar", JSONArray().put(JSONObject.NULL).put(film("D")))
        val p = Pick.all(JSONArray().put(x)).single()
        assertEquals(listOf("Oyuncu"), p.cast.map { it.name })
        assertEquals(listOf("D"), p.similar.map { it.title })
    }

    @Test
    fun listemWithOneBrokenEntryKeepsTheRest() {
        val raw = JSONArray().put(film("E")).put(JSONObject.NULL).put(film("F")).toString()
        app.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString("watch", raw).commit()
        assertEquals(listOf("E", "F"), Prefs(app).watchlist.map { it.title })
    }

    @Test
    fun ownListsWithOneBrokenEntryKeepTheRest() {
        val lists = JSONArray()
            .put(JSONObject().put("name", "Cuma").put("items", JSONArray().put(film("G")).put(JSONObject.NULL)))
            .put(JSONObject.NULL)
        app.getSharedPreferences("launcher", Context.MODE_PRIVATE).edit().putString("myLists", lists.toString()).commit()
        val got = Prefs(app).myLists
        assertEquals(listOf("Cuma"), got.map { it.first })
        assertEquals(listOf("G"), got.single().second.map { it.title })
    }
}
