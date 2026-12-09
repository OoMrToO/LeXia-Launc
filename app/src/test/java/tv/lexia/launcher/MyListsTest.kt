package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Kendi listeler ([MyLists]): add, take out, a new name makes a new list; names kept tidy. */
class MyListsTest {
    private fun t(title: String, id: Int) = Pick(
        title = title, meta = "", overview = "", backdrop = "", reason = "", trailer = "", logo = "",
        imdb = 7.0, year = "2020", genres = emptyList(), runtime = 100, id = id
    )

    @Test
    fun addTakeOutAndNewList() {
        val a = t("A", 1)
        val b = t("B", 2)
        var lists = MyLists.toggled(emptyList(), "Cuma", a)
        assertEquals(listOf("Cuma" to listOf("A")), lists.map { it.first to it.second.map { p -> p.title } })
        lists = MyLists.toggled(lists, "Cuma", b)
        assertEquals(listOf("B", "A"), lists.single().second.map { it.title })
        lists = MyLists.toggled(lists, "Cuma", a)
        assertEquals(listOf("B"), lists.single().second.map { it.title })
        lists = MyLists.toggled(lists, "Annemle", a)
        assertEquals(listOf("Cuma", "Annemle"), lists.map { it.first })
    }

    @Test
    fun namesAreTidy() {
        assertEquals("Cuma geceleri", MyLists.clean("  Cuma \n geceleri "))
        assertEquals("", MyLists.clean("   "))
        assertEquals(32, MyLists.clean("x".repeat(50)).length)
    }
}
