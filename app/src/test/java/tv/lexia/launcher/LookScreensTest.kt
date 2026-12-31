package tv.lexia.launcher

import android.app.Activity
import android.app.Application
import android.os.Looper
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.github.takahirom.roborazzi.captureRoboImage
import android.content.Intent
import com.nuvio.tv.LeXiaNuvio
import com.nuvio.tv.core.network.NetworkResult
import com.nuvio.tv.domain.model.Addon
import com.nuvio.tv.domain.model.AddonStreams
import com.nuvio.tv.domain.model.Stream
import com.nuvio.tv.domain.repository.StreamRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

/**
 * The screens in the home screen's look (HomeLook), drawn off-device (build/shots), and opened
 * without a crash: Hafta sonu, Arama, Platformlarda yeni, Takvim, Afiş duvarı, Film düellosu, Ayarlar.
 */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class LookScreensTest {
    /** The next test in this JVM searches for itself: these sources stood in its list (25 Aralık). */
    private val before = LeXiaNuvio.streams
    @org.junit.After fun giveBack() { LeXiaNuvio.streams = before }

    private fun settle(ms: Long) {
        val end = System.currentTimeMillis() + ms
        while (System.currentTimeMillis() < end) {
            shadowOf(Looper.getMainLooper()).idleFor(java.time.Duration.ofMillis(50))
            Thread.sleep(50)
        }
    }

    private fun day(offset: Int): String {
        val c = Calendar.getInstance()
        c.add(Calendar.DAY_OF_YEAR, offset)
        return SimpleDateFormat("yyyy-MM-dd", Locale.US).format(c.time)
    }

    private fun film(
        title: String, poster: String, back: String, imdb: Double, genres: List<String>, year: String, id: Int,
        kind: String = "movie", provider: String = "", release: String = "", digital: String = "", tagline: String = ""
    ) = Pick(
        title = title, meta = "", overview = "Uzak bir gezegende geçen, kum ve güç üzerine destansı bir hikâye.", backdrop = back,
        reason = "", trailer = "abcdefghijk", logo = "", imdb = imdb, year = year, genres = genres, runtime = 140,
        poster = poster, kind = kind, id = id, provider = provider, release = release, digital = digital, tagline = tagline
    )

    private fun <T : Activity> shot(cls: Class<T>, name: String, wait: Long = 5000, act: (T) -> Unit = {}) {
        ActivityScenario.launch(cls).use { scenario ->
            settle(wait)
            scenario.onActivity { act(it) }
            settle(1200)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/$name.png") }
        }
    }

    /** Every view in [root], depth first. */
    private fun views(root: android.view.View): List<android.view.View> =
        listOf(root) + if (root is android.view.ViewGroup) (0 until root.childCount).flatMap { views(root.getChildAt(it)) } else emptyList()

    /** As on the TV (no touch): what takes the remote can take focus here too. */
    private fun remote(a: Activity) = views(a.window.decorView).filter { it.isFocusable }.forEach { it.isFocusableInTouchMode = true }

    /** The remote on the first focusable view that [ok] picks. */
    private fun focus(a: Activity, ok: (android.view.View) -> Boolean) {
        remote(a)
        views(a.window.decorView).firstOrNull { it.isFocusable && it.isShown && ok(it) }?.requestFocus()
    }

    @Test fun screens() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        File("build/shots").mkdirs()
        // No silent trailer: it came from YouTube itself, and when that answered in time its video
        // view (TextureView) was on the page, which cannot be drawn here: the result depended on the network.
        Prefs(app).heroTrailer = false
        val dune = film("Dune: Çöl Gezegeni Bölüm İki", "/1pdfLvkbY9ohJlCjQH2CZjjYVvJ.jpg", "/xOMo8BRK7PfcJv9JCnx7s5hj0PX.jpg", 8.5, listOf("Bilim-Kurgu", "Macera"), "2024", 693134, provider = "Netflix", tagline = "Uzun zamandır beklenen geliyor.")
        val opp = film("Oppenheimer", "/8Gxv8gSFCU0XGDykEGv7zR1n2ua.jpg", "/nb3xI8XI3w4pMVZ38VijbsyBqP4.jpg", 8.3, listOf("Dram", "Tarih"), "2023", 872585, provider = "Netflix")
        val wick = film("John Wick: Bölüm 4", "/vZloFAK7NmvMGKE7VkF5UHaz0I.jpg", "/7I6VUdPj6tQECNHdviJkUHD2u89.jpg", 7.7, listOf("Aksiyon", "Gerilim"), "2023", 603692, provider = "Amazon Prime Video")
        val barbie = film("Barbie", "/iuFNMS8U5cb6xfzi51Dbkovj7vM.jpg", "/nHf61UzkfFno5X1ofIhugCPus2R.jpg", 6.8, listOf("Komedi", "Macera"), "2023", 346698, provider = "Disney Plus")
        val soon = film("Kurtuluş Projesi", "/9SSEUrSqhljBMzRe4aBTh17rUaC.jpg", "/9SSEUrSqhljBMzRe4aBTh17rUaC.jpg", 7.9, listOf("Bilim-Kurgu", "Dram"), "2026", 687163, release = day(2))
        val digital = film("Örümcek-Adam: Örümcek Evrenine Geçiş", "/8Vt6mWEReuy4Of61Lnj5Xj704m8.jpg", "/4HodYYKEIsGOdinkGi2Ucz6X9i0.jpg", 8.6, listOf("Animasyon", "Aksiyon"), "2023", 569094, digital = day(4))
        val all = listOf(dune, opp, wick, barbie, digital)
        fun arr(list: List<Pick>) = JSONArray().apply { list.forEach { put(it.toJson()) } }
        File(app.filesDir, "pick.json").writeText(JSONObject()
            .put("picks", arr(all))
            .put("platforms", arr(listOf(dune, opp, wick, barbie)))
            .put("top10", arr(all.take(4)))
            .put("soon", arr(listOf(soon)))
            .put("cinema", arr(listOf(soon)))
            .put("digital", arr(listOf(digital)))
            .toString())

        // The weekend's second page (after "Başla"), the remote on its first film.
        shot(WeekendActivity::class.java, "hafta-sonu") { a ->
            remote(a)
            views(a.window.decorView).firstOrNull { it.contentDescription == "Başla" }?.performClick()
            settle(1500)
            focus(a) { it is android.widget.FrameLayout && it.width in 1 until it.height }
        }
        SearchActivity.pool = all
        shot(SearchActivity::class.java, "arama") { a -> focus(a) { it.getTag(R.id.lexia_pick) != null } }
        shot(PlatformMonthActivity::class.java, "platformlar") { a ->
            focus(a) { it is android.widget.FrameLayout && it.width in 1 until it.height }
            // ▲ from a poster reaches the film's own buttons (İzle), not the platform chips above it.
            val poster = views(a.window.decorView).first { it.isFocusable && it is android.widget.FrameLayout && it.width in 1 until it.height }
            val up = poster.focusSearch(android.view.View.FOCUS_UP)
            check(up is android.widget.TextView && up.text.toString() == "İzle") { "▲ from a poster went to $up" }
        }
        shot(CalendarActivity::class.java, "takvim") { a -> focus(a) { it is android.widget.FrameLayout && it.width > it.height } }
        shot(PosterWallActivity::class.java, "afis-duvari") { a -> focus(a) { it.getTag(R.id.lexia_pick) != null } }
        DuelActivity.pending = all
        shot(DuelActivity::class.java, "duello") { a -> focus(a) { it is android.widget.FrameLayout && it.width > it.height } }
        shot(SettingsActivity::class.java, "ayarlar", 2500)
        sources(app, dune)
    }

    /** The pages without a film of their own, and the game's end. */
    @Test fun smallScreens() {
        java.io.File("build/shots").mkdirs()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val films = (1..4).map { Pick.from(JSONObject().put("title", listOf("Dune: Çöl Gezegeni Bölüm İki", "Oppenheimer", "John Wick: Bölüm 4", "Barbie")[it - 1]).put("type", "movie").put("id", 9900 + it)
            .put("imdb", 8.0).put("year", "2024").put("runtime", 140).put("overview", "Uzak bir gezegende geçen, kum ve güç üzerine destansı bir hikâye.")
            .put("genres", JSONArray(listOf(listOf("Bilim-Kurgu", "Macera"), listOf("Dram", "Tarih"), listOf("Aksiyon", "Gerilim"), listOf("Komedi"))[it - 1])).put("poster", "/yok$it.jpg").put("backdrop", "/yok$it.jpg")) }
        shot(AppsActivity::class.java, "uygulamalar")
        shot(MediaAddonsActivity::class.java, "eklentiler", 1500)
        shot(HomeGuideActivity::class.java, "ana-tusu")
        shot(SetupActivity::class.java, "kurulum")
        DuelActivity.pending = films
        shot(DuelActivity::class.java, "duello-kazanan") { a ->
            repeat(6) { views(a.window.decorView).firstOrNull { it is android.widget.FrameLayout && it.isClickable && it.width > it.height * 1.5 }?.performClick(); settle(400) }
        }
        CinemaNightActivity::class.java.declaredFields.first { it.name == "pending" }.apply { isAccessible = true }.set(null, films)
        shot(CinemaNightActivity::class.java, "sinema-gecesi-yeni", 1500)
        OfferActivity.pending = OfferActivity.Show("SENİN İÇİN", "Karar veremedin mi?", "Senin için üç film seçtim",
            OfferActivity.threes(films, listOf(films[2]), setOf(films[1].key)), undecided = true)
        shot(OfferActivity::class.java, "karar", 3000)
        OfferActivity.pending = OfferActivity.Show("SENİN İÇİN", "Karar veremedin mi?", "Senin için üç film seçtim",
            OfferActivity.threes(films, listOf(films[2]), setOf(films[1].key)), undecided = true)
        shot(OfferActivity::class.java, "karar-secildi", 2500) { a ->
            views(a.window.decorView).first { it.contentDescription == "Sen seç" || it is android.widget.TextView && it.text == "Sen seç" }
                .let { if (it.isClickable) it else it.parent as android.view.View }.performClick()
            settle(3500)
        }
        OfferActivity.pending = OfferActivity.news("Netflix'te", films)
        shot(OfferActivity::class.java, "platform-yeni", 1500)
    }

    private fun stream(provider: String, name: String, title: String) = Stream(
        name = name, title = title, description = null, url = "https://example.com/$provider-${(name + title).hashCode()}.m3u8",
        ytId = null, infoHash = null, fileIdx = null, externalUrl = null, behaviorHints = null,
        addonName = provider, addonLogo = null
    )

    /** The source page: the best one on top, then Hepsi · Dublaj · Altyazılı · 4K beside "TÜM KAYNAKLAR", then the tiles. */
    private fun sources(app: Application, film: Pick) {
        app.getSharedPreferences(MediaAddonRepository.PREFS_NAME, android.content.Context.MODE_PRIVATE).edit()
            .putString(MediaAddonRepository.KEY_INSTALLED, JSONArray().put(JSONObject()
                .put("url", "https://example.com/addon").put("id", "example").put("name", "Örnek")
                .put("types", JSONArray().put("movie")).put("resources", JSONArray().put("stream"))).toString())
            .commit()
        val groups = listOf(
            AddonStreams("Imu", null, listOf(
                stream("Imu", "Vidmody - 1080p", "Türkçe dublaj"),
                stream("Imu", "HDFilmDelisi - 1080p", "dublaj")
            )),
            AddonStreams("JoyBoy", null, listOf(stream("JoyBoy", "JoyBoy - 1080p", "altyazılı"))),
            AddonStreams("Liderfilm", null, listOf(stream("Liderfilm", "DiziMom - 720p", "altyazılı"))),
            AddonStreams("Sinemaizle", null, listOf(stream("Sinemaizle", "Sinemaizle - 4K", "2160p HDR altyazılı"))),
            AddonStreams("Filmekseni", null, listOf(stream("Filmekseni", "Filmekseni - 720p", "dublaj")))
        )
        LeXiaNuvio.streams = object : StreamRepository {
            override fun setLocalPluginSearchPaused(paused: Boolean) = Unit
            override fun getStreamsFromAllAddons(
                type: String, videoId: String, season: Int?, episode: Int?, forceRefresh: Boolean,
                priorityBingeGroup: String?, preferredPluginOnly: Boolean, continuePluginOnly: Boolean
            ): Flow<NetworkResult<List<AddonStreams>>> = flowOf(NetworkResult.Success(groups))
            override suspend fun getCachedStreamsFromAllAddons(type: String, videoId: String, season: Int?, episode: Int?): List<AddonStreams>? = null
            override suspend fun getStreamsFromAddon(addon: Addon, type: String, videoId: String): NetworkResult<List<Stream>> =
                NetworkResult.Success(emptyList())
        }
        Prefs(app).playAutoSource = false
        val withImdb = Pick.from(film.toJson().put("imdbId", "tt15239678"))
        val intent = Intent(app, MediaSourcePickerActivity::class.java).putExtra("media.pick", withImdb.toJson().toString())
        ActivityScenario.launch<MediaSourcePickerActivity>(intent).use { scenario ->
            settle(7000)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/kaynak-listesi.png") }
            // The remote on "Dublaj": only the dubbed copies stay.
            scenario.onActivity { a -> a.window.decorView.findViewWithTag<android.view.View>("filter:dub")?.performClick() }
            settle(1500)
            scenario.onActivity { it.window.decorView.captureRoboImage("build/shots/kaynak-dublaj.png") }
        }
    }
}
