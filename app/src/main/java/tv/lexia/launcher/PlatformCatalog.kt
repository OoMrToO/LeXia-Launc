package tv.lexia.launcher

/** Turkey streaming platforms used everywhere: Explore, calendar, weekend guide, alerts and saver. */
object PlatformCatalog {
    val turkeyList = listOf(
        "Netflix", "Disney+", "Prime Video", "HBO Max", "Apple TV+", "TV+", "TOD",
        "MUBI", "Tabii", "Exxen", "Gain", "puhutv"
    )
    val turkey = turkeyList.toSet()

    private val aliases = mapOf(
        "disney plus" to "Disney+",
        "amazon prime video" to "Prime Video",
        "amazon prime video with ads" to "Prime Video",
        // BluTV became Max (15 April 2025), then HBO Max: one platform.
        "max" to "HBO Max",
        "apple tv plus" to "Apple TV+",
        "apple tv+" to "Apple TV+",
        "tod tv" to "TOD",
        "netflix basic with ads" to "Netflix",
        "mubi amazon channel" to "MUBI",
        "tabii" to "Tabii",
        "exxen" to "Exxen",
        "gain" to "Gain",
        "blutv" to "HBO Max",
        "puhutv" to "puhutv"
    )

    fun canonical(name: String): String? {
        val trimmed = name.trim()
        turkeyList.firstOrNull { it.equals(trimmed, ignoreCase = true) }?.let { return it }
        val key = trimmed.lowercase(java.util.Locale.ROOT).replace(Regex("\\s+"), " ")
        return aliases[key]
    }

    fun valid(name: String): Boolean = canonical(name) != null

    fun validNames(names: Iterable<String>): List<String> =
        names.mapNotNull(::canonical).distinct()
}
