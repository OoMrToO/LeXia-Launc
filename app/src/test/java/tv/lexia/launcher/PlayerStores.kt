package tv.lexia.launcher

import com.nuvio.tv.LeXiaNuvio

/**
 * The player's settings stores live as long as the app, so in tests they pass from one to the next.
 * A test that ends while a store waits for the main thread (a change half made: the thread's waiting
 * work is thrown away with the test) leaves it closed for good, and the next player waited at
 * "Preparing stream…" forever (pr-build, twice on 23 Aralık). On the TV that work is never thrown away.
 */
internal object PlayerStores {
    /** A test that made a player calls it when it is over: the next one opens its own. */
    fun forget() {
        fun field(name: String) = LeXiaNuvio::class.java.getDeclaredField(name).apply { isAccessible = true }
        (field("singles").get(LeXiaNuvio) as MutableMap<*, *>).clear()
        for (name in listOf("factory", "devicePrefs", "preferences", "dataStore", "manager", "addons", "meta")) field(name).set(LeXiaNuvio, null)
    }
}
