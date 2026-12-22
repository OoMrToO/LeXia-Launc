package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** "Kendi listelerin" and the people followed go into the backup and come back, added to what is here. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class BackupListsTest {
    private val app: Application get() = ApplicationProvider.getApplicationContext()

    private fun t(title: String, id: Int) = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2020", genres = emptyList(), runtime = 100, id = id
    )

    private fun lists(p: Prefs) = p.myLists.map { it.first to it.second.map { f -> f.title } }

    @Test
    fun listsAndFollowedPeopleComeBack() {
        val p = Prefs(app)
        p.myLists = listOf("Cuma" to listOf(t("A", 1), t("B", 2)), "Annemle" to listOf(t("C", 3)))
        Follow.toggle(app, Follow.Person(525, "Christopher Nolan", true))
        Follow.toggle(app, Follow.Person(6193, "Leonardo DiCaprio", false))
        val text = Backup.payload(app, p)

        // Another TV with a list of the same name and one person already followed.
        p.myLists = listOf("Cuma" to listOf(t("D", 4), t("A", 1)))
        Follow.toggle(app, Follow.Person(525, "Christopher Nolan", true))
        assertEquals(listOf(6193), Follow.people(app).map { it.id })

        assertTrue(Backup.apply(app, p, text))
        assertEquals(listOf("Cuma" to listOf("D", "A", "B"), "Annemle" to listOf("C")), lists(p))
        assertEquals(listOf(6193 to false, 525 to true), Follow.people(app).map { it.id to it.directing })

        // Twice changes nothing.
        assertTrue(Backup.apply(app, p, text))
        assertEquals(2, p.myLists.size)
        assertEquals(2, Follow.people(app).size)
    }

    @Test
    fun anOlderBackupLeavesThemAsTheyAre() {
        val p = Prefs(app)
        p.myLists = listOf("Cuma" to listOf(t("A", 1)))
        Follow.toggle(app, Follow.Person(525, "Christopher Nolan", true))
        val old = JSONObject(Backup.payload(app, p)).apply { remove("lists"); remove("follow") }.toString()
        assertTrue(Backup.apply(app, p, old))
        assertEquals(listOf("Cuma" to listOf("A")), lists(p))
        assertEquals(1, Follow.people(app).size)
    }
}
