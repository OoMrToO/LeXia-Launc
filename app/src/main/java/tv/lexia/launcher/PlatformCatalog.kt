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

    private val SPACES = Regex("\\s+")

    fun canonical(name: String): String? {
        val trimmed = name.trim()
        // Most titles of the day's list name none.
        if (trimmed.isEmpty()) return null
        turkeyList.firstOrNull { it.equals(trimmed, ignoreCase = true) }?.let { return it }
        val key = trimmed.lowercase(java.util.Locale.ROOT).replace(SPACES, " ")
        return aliases[key]
    }

    /** The channels whose series are a platform's own, by TMDB's name for them; pick.py's CHANNELS has the same ones. */
    private val channels = mapOf("hbo" to "HBO Max", "apple tv" to "Apple TV+", "amazon" to "Prime Video")

    /**
     * The platform that makes a series, from its channels on TMDB ("networks"): its episodes are there the day they
     * air. Empty for a channel that is no platform in Turkey (ABC, BBC).
     */
    fun home(networks: org.json.JSONArray?): String {
        for (i in 0 until (networks?.length() ?: 0)) {
            val n = networks!!.optJSONObject(i) ?: continue
            val name = n.optString("name").trim()
            // "Max" is also a Norwegian and an Australian channel.
            if (name.equals("max", true) && n.optString("origin_country") !in setOf("", "null", "US")) continue
            (channels[name.lowercase(java.util.Locale.ROOT)] ?: canonical(name))?.let { return it }
        }
        return ""
    }

    fun valid(name: String): Boolean = canonical(name) != null

    fun validNames(names: Iterable<String>): List<String> =
        names.mapNotNull(::canonical).distinct()
}
