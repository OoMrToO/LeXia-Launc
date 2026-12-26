package tv.lexia.launcher

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    private fun t(title: String, id: Int, genres: List<String> = emptyList()) = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2020", genres = genres, runtime = 100, id = id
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

    private fun wipe(file: String) = app.getSharedPreferences(file, 0).edit().clear().commit()

    @Test
    fun whatWasLearnedComesBack() {
        val p = Prefs(app)
        wipe("taste"); wipe("source_memory")
        val film = t("A", 1, listOf("Korku"))
        Taste.played(app, film)
        Taste.sound(app, film, "Dublaj")
        Taste.fix(app, "Korku", 1)
        Taste.fix(app, "Dram", 1)
        val sites = SourceMemory(app)
        repeat(3) { sites.played("İyi Site") }
        sites.started("İyi Site", 2_000L)
        p.sitesOff = setOf("Kötü Site")
        val text = Backup.payload(app, p)

        // After a reset of the TV, with a little learned since.
        wipe("taste"); wipe("source_memory")
        p.sitesOff = setOf("Başka Site")
        Taste.fix(app, "Dram", -1)
        SourceMemory(app).started("İyi Site", 5_000L)
        assertTrue(Backup.apply(app, p, text))
        assertTrue(Backup.apply(app, p, text))

        assertEquals(1, Taste.plays(app).size)
        assertEquals(listOf("Korku"), Taste.plays(app).single().genres)
        assertEquals(mapOf("Korku" to 1, "Dram" to -1), Taste.fixes(app))
        assertTrue(SourceMemory(app).proven("İyi Site"))
        assertEquals(5_000L, SourceMemory(app).startMs("İyi Site"))
        assertEquals(setOf("Kötü Site", "Başka Site"), p.sitesOff)
    }

    @Test
    fun aTasteResetHereIsNotUndone() {
        wipe("taste")
        Taste.played(app, t("A", 1))
        val text = Backup.payload(app, Prefs(app))
        Thread.sleep(5)
        Taste.reset(app)
        assertTrue(Backup.apply(app, Prefs(app), text))
        assertEquals(0, Taste.plays(app).size)
    }

    @Test
    fun anOlderBackupLeavesThemAsTheyAre() {
        val p = Prefs(app)
        p.myLists = listOf("Cuma" to listOf(t("A", 1)))
        Follow.toggle(app, Follow.Person(525, "Christopher Nolan", true))
        val old = JSONObject(Backup.payload(app, p))
            .apply { listOf("lists", "follow", "taste", "sites", "sitesOff").forEach { remove(it) } }.toString()
        assertTrue(Backup.apply(app, p, old))
        assertEquals(listOf("Cuma" to listOf("A")), lists(p))
        assertEquals(1, Follow.people(app).size)
    }

    /** "Biriktir" and what was taken out of "Yarım kalanlar" were lost with the TV (kullanıcı, 23 Aralık: "hepsini yap"). */
    @Test
    fun choicesOfASeriesComeBack() {
        val p = Prefs(app)
        p.batchSeries = setOf("biriken")
        p.contOff = mapOf("çıkarılan" to 1_000L, "ikisinde" to 5_000L)
        val text = Backup.payload(app, p)
        p.batchSeries = setOf("buradaki")
        p.contOff = mapOf("ikisinde" to 9_000L)
        assertTrue(Backup.apply(app, p, text))
        assertEquals(setOf("biriken", "buradaki"), p.batchSeries)
        assertEquals(mapOf("çıkarılan" to 1_000L, "ikisinde" to 9_000L), p.contOff)
        // An older backup has neither: nothing here is lost.
        assertTrue(Backup.apply(app, p, JSONObject(text).apply { remove("batch"); remove("contOff") }.toString()))
        assertEquals(setOf("biriken", "buradaki"), p.batchSeries)
        assertEquals(2, p.contOff.size)
        p.batchSeries = emptySet()
        p.contOff = emptyMap()
    }

    /** "Diziyi bıraktım" comes back on a new TV; taken back on this one, an old backup does not say it again. */
    @Test
    fun aSeriesLetGoOfComesBackSo() {
        val p = Prefs(app)
        wipe(MediaPlaybackStore.FILE_NAME)
        val store = MediaPlaybackStore(app)
        store.save("tt1:1:2", 40 * 60_000L, 45 * 60_000L, 43 * 60_000L)
        store.saveLast("dizi", "tt1:1:2")
        store.letGo("dizi")
        val text = Backup.payload(app, p)
        wipe(MediaPlaybackStore.FILE_NAME)
        assertTrue(Backup.apply(app, p, text))
        assertTrue(store.isLeft("dizi"))
        assertEquals("the credits go with the place", 43 * 60_000L, store.creditsMs("tt1:1:2"))
        store.takeUp("dizi")
        assertTrue(Backup.apply(app, p, text))
        assertTrue(!store.isLeft("dizi"))
        wipe(MediaPlaybackStore.FILE_NAME)
    }

    private fun addons() = MediaAddonRepository(app).installedAddons().map { it.name }
    private fun addon(name: String, url: String) = """{"url":"$url","id":"$name","name":"$name"}"""

    /** One add-on already on the TV (or a list that was emptied) kept all of the backup's out, and "Kaynaklar geldi" was said. */
    @Test
    fun addonsComeBackBesideTheOnesHere() {
        val store = app.getSharedPreferences(MediaAddonRepository.PREFS_NAME, 0)
        fun here(vararg a: String) = store.edit().putString(MediaAddonRepository.KEY_INSTALLED, a.joinToString(",", "[", "]")).commit()
        here(addon("Bir", "https://bir.example/x"), addon("İki", "https://iki.example?ayar=1"))
        val text = Backup.payload(app, Prefs(app))

        here(addon("Üç", "https://uc.example"), addon("İki", "https://IKI.example/?ayar=2"))
        assertTrue(Backup.apply(app, Prefs(app), text))
        assertEquals(listOf("Üç", "İki", "Bir"), addons())

        here()
        assertTrue(Backup.apply(app, Prefs(app), text))
        assertEquals(listOf("Bir", "İki"), addons())

        store.edit().clear().commit()
        assertTrue(Backup.apply(app, Prefs(app), text))
        assertEquals(listOf("Bir", "İki"), addons())
    }

    /** The copy is not made again at every return home when it could not be sent anyway. */
    @Test
    fun theCopyIsNotMadeAtEveryReturnHome() {
        val min = 60_000L
        assertTrue("sent half an hour ago", Backup.rests(30 * min, Long.MAX_VALUE))
        assertTrue("looked at five minutes ago", Backup.rests(3 * 60 * min, 5 * min))
        assertFalse("sent two hours ago, not looked at in this run", Backup.rests(120 * min, Long.MAX_VALUE))
        assertFalse(Backup.rests(120 * min, 11 * min))
        // The TV's clock was ahead when it was sent: not "within the hour" for ever.
        assertFalse(Backup.rests(-24 * 60 * min, Long.MAX_VALUE))
    }
}
