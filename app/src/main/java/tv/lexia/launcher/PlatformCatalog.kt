package tv.lexia.launcher

/** Turkey streaming platforms used everywhere: Explore, calendar, weekend guide, alerts and saver. */
object PlatformCatalog {
    val turkeyList = listOf(
        "Netflix", "Disney+", "Prime Video", "Max", "Apple TV+", "TV+", "TOD",
        "MUBI", "Tabii", "Exxen", "Gain", "puhutv", "BluTV"
    )
    val turkey = turkeyList.toSet()

    fun valid(name: String): Boolean = name.trim() in turkey

    fun validNames(names: Iterable<String>): List<String> =
        names.map { it.trim() }.filter(::valid).distinct()
}
