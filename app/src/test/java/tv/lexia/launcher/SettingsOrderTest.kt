package tv.lexia.launcher

import android.app.Application
import android.os.Looper
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import com.nuvio.tv.LeXiaNuvio
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.time.Duration

/** Ayarlar: where everything is, and what it says (kullanıcı, 25 Aralık: "çok karışık herşey orda şuan"). */
@RunWith(RobolectricTestRunner::class)
@org.robolectric.annotation.GraphicsMode(org.robolectric.annotation.GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class SettingsOrderTest {
    private lateinit var a: SettingsActivity
    private lateinit var prefs: Prefs

    @Before fun open() {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().setInTouchMode(false)
        Net.onlyHosts = listOf("http://127.0.0.1:9")
        a = Robolectric.buildActivity(SettingsActivity::class.java).setup().get()
        prefs = Prefs(a)
        Fx.lite = true
        idle()
    }

    @After fun back() {
        a.finish()
        Fx.lite = false
        Net.onlyHosts = null
        PlayerStores.forget()
    }

    private fun idle(ms: Long = 400) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun Any.get(name: String): Any? = javaClass.getDeclaredField(name).apply { isAccessible = true }.get(this)
    private val stack get() = a.get("stack") as List<*>
    private val here get() = stack.last()!!.get("title") as String
    @Suppress("UNCHECKED_CAST")
    private val rows get() = (a.get("rows") as List<View>).filter { it.tag != null }
    private fun titleOf(row: View) = row.tag.get("title") as String
    private fun row(title: String) = rows.first { titleOf(it) == title }
    @Suppress("UNCHECKED_CAST")
    private fun off(row: Any) = (row.get("off") as () -> String)()
    @Suppress("UNCHECKED_CAST")
    private fun value(row: Any) = (row.get("value") as () -> String)()
    private fun press(v: View, code: Int) = listOf(KeyEvent.ACTION_DOWN, KeyEvent.ACTION_UP).forEach { v.dispatchKeyEvent(KeyEvent(it, code)) }
    private fun ok(title: String) { row(title).let { it.requestFocus(); it.performClick() }; idle() }
    private fun goTo(vararg titles: String) = titles.forEach(::ok)
    @Suppress("DEPRECATION")
    private fun leave() { a.onBackPressed(); idle() }
    private fun texts(v: View): List<TextView> = when (v) { is TextView -> listOf(v); is ViewGroup -> (0 until v.childCount).flatMap { texts(v.getChildAt(it)) }; else -> emptyList() }

    /** 29 Aralık: the screensaver's small picture went on changing (and fetching the next) under another app. */
    @Test fun theLivePictureRestsWhileAnotherAppIsInFront() {
        val page = SettingsActivity::class.java.declaredMethods.first { it.name == "sleepPage" }.apply { isAccessible = true }.invoke(a)
        val preview = a.get("preview")!!
        SettingsActivity::class.java.declaredMethods.first { it.name == "push" }.apply { isAccessible = true }.invoke(a, page)
        idle()
        Preview::class.java.getDeclaredField("films").apply { isAccessible = true }.set(preview,
            (1..3).map { Pick("Film $it", "", "", "/b$it.jpg", "", "", "", 7.0, "2024", listOf("Dram"), 100, id = it) })
        SettingsActivity::class.java.getDeclaredMethod("showPreview").apply { isAccessible = true }.invoke(a)
        fun at() = Preview::class.java.getDeclaredField("saverAt").apply { isAccessible = true }.getInt(preview)
        val first = at()
        idle(8_000)
        assertTrue("it changes while it is looked at", at() > first)
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Any?>(a, "onPause")
        val left = at()
        idle(20_000)
        assertEquals(left, at())
        org.robolectric.util.ReflectionHelpers.callInstanceMethod<Any?>(a, "onResume")
        idle(8_000)
        assertTrue("and goes on when it is back", at() > left)
    }

    /** What opens a page of its own here (Medya kaynakları and the lists open other screens). */
    private fun opens(row: Any) = row.get("chevron") == true && row.get("pageIcon") != 0 && row.get("title") != "Medya kaynakları"

    /** Every page as the owner finds them, one inside the other: [see] is called with each on the screen. */
    private fun everyPage(see: (path: List<String>) -> Unit) {
        fun page(path: List<String>) {
            see(path)
            for (name in rows.filter { opens(it.tag) }.map(::titleOf)) {
                ok(name)
                assertEquals("the page is called what its row says", name, here)
                page(path + name)
                leave()
            }
        }
        page(emptyList())
    }

    /** Nothing got lost on the way: every setting there was, under the name it has now, in one place. */
    @Test fun everySettingIsStillThere() {
        val found = HashMap<String, ArrayList<String>>()
        everyPage { path -> for (r in rows) found.getOrPut(titleOf(r)) { ArrayList() }.add(path.joinToString(" › ")) }
        assertEquals(emptyList<String>(), ALL.filter { it !in found })
        // Rows, genres and platforms are named after what they show: only settings are counted.
        val once = found.mapValues { (_, where) -> where.filter { it.substringAfterLast(" › ") !in LISTS - "Bildirimler" } }
            .filter { (name, where) -> name in ALL && name !in TWICE && where.size > 1 }
        assertEquals(emptyMap<String, List<String>>(), once)
    }

    /** Looked at from the sofa: a page is read at a glance, and what a setting does fits under it. */
    @Test fun everyPageIsShortAndEveryWordIsWhole() {
        val wrong = ArrayList<String>()
        everyPage { path ->
            val at = path.lastOrNull() ?: "Ayarlar"
            if (at !in LISTS && rows.size > 15) wrong += "$at: ${rows.size} rows"
            for (r in rows) {
                r.requestFocus()
                idle(20)
                for (t in texts(r)) {
                    if (t.visibility != View.VISIBLE || t.layout == null || t.text.isEmpty()) continue
                    val lines = t.lineCount
                    if (lines > 2 || t.layout.getEllipsisCount(lines - 1) > 0) wrong += "$at › ${titleOf(r)}: $lines lines “${t.text}”"
                }
                val why = r.tag.get("desc") as String
                if (why.isNotEmpty() && why.last() !in ".!?”") wrong += "$at › ${titleOf(r)}: “$why”"
            }
        }
        assertEquals(emptyList<String>(), wrong)
    }

    /** kullanıcı, 26 Aralık: Keşfet's posters no longer opened, and "Hafif mod" said "Kapalı": which page went light by itself stands here. */
    @Test fun aPageThatWentLightByItselfIsNamed() {
        val guard = a.getSharedPreferences("lexia_guard", android.content.Context.MODE_PRIVATE)
        fun slow(vararg pages: String) = guard.edit().putString("slowPages", org.json.JSONObject().apply {
            for (p in pages) put(p, org.json.JSONObject().put("n", 2).put("at", System.currentTimeMillis()))
        }.toString()).commit()
        slow("ExploreActivity")
        ok("Sorun giderme"); leave()
        assertEquals("Hafif mod: Keşfet", value(row("Sorun giderme").tag))
        ok("Sorun giderme")
        assertEquals("Kendiliğinden: Keşfet", value(row("Hafif mod").tag))
        // The two longest names fit beside the row's own.
        slow("PlatformMonthActivity", "CinemaNightActivity"); leave(); ok("Sorun giderme")
        val r = row("Hafif mod")
        r.requestFocus(); idle()
        val words = texts(r).filter { it.visibility == View.VISIBLE }
        assertTrue(words.map { it.text.toString() }.toString(), words.any { it.text.contains("Kendiliğinden: Platformlarda yeni, Sinema Gecesi") })
        for (t in words) assertTrue("${t.text}", t.paint.measureText(t.text.toString()) <= t.width + 1 || t.lineCount > 1)
        slow("PlatformMonthActivity", "CinemaNightActivity", "ExploreActivity")
        assertEquals("Kendiliğinden: 3 sayfa", value(r.tag))
        // One OK puts them all right.
        ok("Hafif mod")
        assertEquals("Kapalı", value(row("Hafif mod").tag))
        assertFalse(prefs.lite)
        assertEquals(emptyList<String>(), Smooth.lightPages(a))
        leave()
        assertEquals("", value(row("Sorun giderme").tag))
    }

    /** What has no effect now says why, and does not pretend to change. */
    @Test fun whatDoesNothingNowSaysWhy() {
        goTo("Görünüm")
        assertEquals("", off(row("Şehir").tag))
        ok("Hava durumu")
        assertFalse(prefs.weather)
        assertEquals("Hava durumu kapalı", off(row("Şehir").tag))
        val rain = row("Ekranda yağmur ve kar")
        assertTrue(texts(rain).any { it.text.toString() == "Hava durumu kapalı" })
        val was = prefs.ambience
        rain.requestFocus()
        rain.performClick()
        press(rain, KeyEvent.KEYCODE_DPAD_LEFT)
        press(rain, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertEquals(was, prefs.ambience)
        ok("Hava durumu")
        assertEquals("", off(row("Şehir").tag))
    }

    /** A row of the home screen is taken up with OK, carried with the arrows and put down with OK. */
    @Test fun aHomeRowIsCarried() {
        goTo("Ana ekran", "Satırlar")
        val order = prefs.rowOrder
        val v = rows[3]
        v.requestFocus()
        press(v, KeyEvent.KEYCODE_DPAD_UP)
        assertEquals("not taken up: the arrow only moves the remote", order, prefs.rowOrder)
        v.requestFocus()
        v.performClick()
        repeat(2) { press(v, KeyEvent.KEYCODE_DPAD_UP); idle(200) }
        assertTrue("the remote stays on it", v.hasFocus())
        assertEquals(1, rows.indexOf(v))
        v.performClick()
        assertEquals(listOf(order[0], order[3], order[1], order[2]) + order.drop(4), prefs.rowOrder)
        press(v, KeyEvent.KEYCODE_DPAD_DOWN)
        assertEquals("put down: it stays there", 1, rows.indexOf(v))

        // Back puts it down too, and the page stays.
        v.requestFocus()
        v.performClick()
        repeat(4) { press(v, KeyEvent.KEYCODE_DPAD_UP); idle(200) }
        leave()
        assertEquals("Satırlar", here)
        assertEquals(order[3], prefs.rowOrder.first())

        press(v, KeyEvent.KEYCODE_DPAD_LEFT)
        assertTrue(order[3] in prefs.hiddenRows)
        press(v, KeyEvent.KEYCODE_DPAD_RIGHT)
        assertFalse(order[3] in prefs.hiddenRows)
    }

    /** One line for the sound, the same four styles as in the player. */
    @Test fun theStyleOfTheSoundSetsAllOfIt() {
        goTo("Ses ve altyazı")
        assertEquals("Filmdeki gibi", value(row("Ses tarzı").tag))
        fun all() = listOf("Diyalog netleştirme", "TV hoparlörü modu", "Filme göre ses", "Salon hissi", "Gece sesi").map { value(row(it).tag) }
        fun next(key: Int = KeyEvent.KEYCODE_DPAD_RIGHT) { press(row("Ses tarzı").also { it.requestFocus() }, key); idle() }
        next()
        assertEquals("Sinema", value(row("Ses tarzı").tag))
        assertTrue(prefs.playSpeakerMode && prefs.playSoundCharacter)
        assertEquals(listOf("Hafif", "Açık", "Açık", "Açık", "Kapalı"), all())
        next()
        assertEquals(listOf("Güçlü", "Açık", "Kapalı", "Kapalı", "Kapalı"), all())
        next()
        assertEquals("Gece", value(row("Ses tarzı").tag))
        assertEquals(listOf("Hafif", "Açık", "Kapalı", "Kapalı", "Orta"), all())
        ok("Filme göre ses")
        assertEquals("Kendi ayarın", value(row("Ses tarzı").tag))
        next()
        assertEquals("Filmdeki gibi", value(row("Ses tarzı").tag))
        assertEquals(listOf("Kapalı", "Kapalı", "Kapalı", "Kapalı", "Kapalı"), all())
    }

    /** "Sinema" chosen before "Salon hissi" was there is "Sinema" still, and has it; one of its settings changed takes nothing else along. */
    @Test fun theHallComesWithSinema() {
        a.getSharedPreferences("launcher", 0).edit().putBoolean("playSpeakerMode", true).putBoolean("playSoundCharacter", true).remove("playHall").commit()
        LeXiaNuvio.setDialogueBoost(a, 3)
        LeXiaNuvio.setNightMode(a, "off")
        goTo("Ses ve altyazı")
        assertEquals("Sinema", value(row("Ses tarzı").tag))
        ok("Filme göre ses")
        assertEquals("Açık", value(row("Salon hissi").tag))
    }

    /** "Varsayılana döndür" means the whole page: the player keeps some of these in a store of its own. */
    @Test fun aPageGoesBackWhole() {
        LeXiaNuvio.setNextEpisodeAuto(a, false)
        LeXiaNuvio.setFrameRateMatching(a, false)
        LeXiaNuvio.setDialogueBoost(a, 6)
        LeXiaNuvio.setNightMode(a, "strong")
        prefs.playSpeakerMode = true
        prefs.playSoundCharacter = true
        for (name in listOf("Oynatma", "Ses ve altyazı")) {
            goTo(name)
            @Suppress("UNCHECKED_CAST")
            (stack.last()!!.get("reset") as () -> Unit)()
            leave()
        }
        (a.get("playerWrites") as java.util.concurrent.ExecutorService).submit { }.get()
        assertTrue(LeXiaNuvio.nextEpisodeAuto(a))
        assertTrue(LeXiaNuvio.frameRateMatching(a))
        assertEquals(0, LeXiaNuvio.dialogueBoost(a))
        assertEquals("off", LeXiaNuvio.nightMode(a))
        assertFalse(prefs.playSpeakerMode || prefs.playSoundCharacter || prefs.playHall)
    }

    /** "Ayarları sıfırla": the player's own store and what stands in memory go back with the rest. */
    @Test fun everythingGoesBackWhole() {
        LeXiaNuvio.setNextEpisodeAuto(a, false)
        LeXiaNuvio.setNightMode(a, "strong")
        prefs.dnsMode = 1
        com.nuvio.tv.LeXiaDns.mode = 1
        com.nuvio.tv.LeXiaCinema.enabled = false
        SettingsActivity::class.java.getDeclaredMethod("resetAll").apply { isAccessible = true }.invoke(a)
        (a.get("playerWrites") as java.util.concurrent.ExecutorService).submit { }.get()
        assertTrue(LeXiaNuvio.nextEpisodeAuto(a))
        assertEquals("off", LeXiaNuvio.nightMode(a))
        assertEquals(0, prefs.dnsMode)
        assertEquals(0, com.nuvio.tv.LeXiaDns.mode)
        assertTrue(com.nuvio.tv.LeXiaCinema.enabled)
    }

    @Test fun okTwiceOpensAPageOnce() {
        Fx.lite = false
        row("Oynatma").let { it.requestFocus(); it.performClick(); it.performClick() }
        idle(1_000)
        assertEquals("Oynatma", here)
        assertEquals(2, stack.size)
        a.onBackPressed()
        idle(1_000)
        assertEquals("Ayarlar", here)
    }

    /** The cinema corner was a switch beside the two rows it hides: it is those two rows now. */
    @Test fun theCinemaCornerIsItsTwoRows() {
        a.getSharedPreferences("launcher", 0).edit().putBoolean("cinema", false).commit()
        assertTrue(prefs.hiddenRows.containsAll(listOf("cinema", "soon")))
        goTo("Ana ekran")
        assertEquals("Kapalı", value(row("Sinema köşesi").tag))
        ok("Sinema köşesi")
        assertTrue(prefs.hiddenRows.none { it == "cinema" || it == "soon" })
    }

    /** kullanıcı, 26 Aralık: "Keşfette kartlarda oynayan fragman ayarıyla ana ekranda oynayan fragman ayarını ayır". */
    @Test fun trailersOfTheHomeScreenAndOfTheCardsAreTwoSettings() {
        Fx.lite = false
        goTo("Fragmanlar")
        assertEquals("Açık", value(row("Keşfet kartlarında fragman").tag))
        // The home screen's off: the cards stay as they were, though nothing was ever chosen for them.
        press(row("Ana ekranda fragman").also { it.requestFocus() }, KeyEvent.KEYCODE_DPAD_LEFT); idle()
        assertFalse(prefs.heroTrailer)
        assertTrue("the cards went with it", prefs.cardTrailer)
        leave()
        assertEquals("Yalnızca Keşfet kartlarında", value(row("Fragmanlar").tag))
        goTo("Fragmanlar")
        press(row("Ana ekranda fragman").also { it.requestFocus() }, KeyEvent.KEYCODE_DPAD_RIGHT); idle()
        press(row("Keşfet kartlarında fragman").also { it.requestFocus() }, KeyEvent.KEYCODE_DPAD_LEFT); idle()
        assertTrue(prefs.heroTrailer)
        assertFalse(prefs.cardTrailer)
        leave()
        assertEquals("Keşfet kartları dışında", value(row("Fragmanlar").tag))
    }

    /** Off before the two were parted: the cards stay off until their own is chosen. */
    @Test fun whoHadThemAllOffKeepsThemOff() {
        prefs.heroTrailer = false
        assertFalse(prefs.cardTrailer)
        goTo("Fragmanlar")
        press(row("Ana ekranda fragman").also { it.requestFocus() }, KeyEvent.KEYCODE_DPAD_RIGHT); idle()
        assertTrue(prefs.heroTrailer)
        assertFalse(prefs.cardTrailer)
    }

    private companion object {
        /** Lists of genres, platforms, apps and rows: as long as what they list. */
        val LISTS = setOf("Satırlar", "Sevdiğin türler", "LeXia'nın öğrendikleri", "Platformlar", "Uygulamalar", "Bildirimler")

        /** The first page's sign and the page it opens; the screensaver's sound also stands with the other trailers. */
        val TWICE = setOf("Hava durumu", "Platformlar", "Bu sayfayı varsayılana döndür")

        /** Everything Ayarlar could do on 25 Aralık, by today's names. */
        val ALL = """
            Medya kaynakları|En iyi kaynağı kendiliğinden aç|Favori kaynak|En düşük kalite|Önerilmeyen siteler|Sinema modu|Sinema akıcılığı|Sonraki bölüme geçiş|Kart ne zaman çıksın
            Ses dili|Altyazı dili|Ses aynı dildeyse altyazı açılmasın|Altyazı görünümü|Stil|Boyut|Konum|Kutu koyuluğu|Yazı kenarı|HDR filmlerde altyazı
            Diyalog netleştirme|TV hoparlörü modu|Filme göre ses|Gece sesi|Ses çıkışı
            Ana ekranda fragman|Keşfet kartlarında fragman|Bu fragmanlarda ses|Ekran koruyucudaki fragmanlarda ses|Fragman sesi|Fragman kalitesi|Fragmanlar LeXia'da oynasın|YouTube yazıları olmadan fragman
            Film önerileri|Büyük resimdeki filmler|Günün filmleri|Sinemada şimdi|Platformlarda yeni|Büyük resim ne sıklıkta değişsin|Satırlar|Sinema köşesi|Listem
            Uygulamaların yeri|Sıralama|Kart boyutu|Kart şekli|Alfabetik sıraya döndür
            Yazı boyutu|Arka plan|Cam|Karşılama|Adın|Günaydın kartı|Saat biçimi|Hava durumu|Şehir|Ekranda yağmur ve kar|Sesler
            Yeni bölüm çıktı|Yaklaşan bölümler|Yeni sezon geliyor|Yeni bölüm fragmanı|Ara verdiğin diziler|Artık izlenebilir|Türkçe dublajı çıktı|Hatırlattığın filmler|Yeni fragman çıktı|Akşam planı|Listende bekleyenler|Yakında vizyonda|Listendeki yapım platforma geldi|Platformlara yeni gelenler|Yarın platformda|Platforma gelmesini beklediklerin|Gizlediklerini geri getir
            Uyku zamanlayıcısı|Her gece uyku|Başlama süresi|Fragman ya da resim|Hangi filmler|Film değişim hızı|Saat|Açık kalma süresi|Şimdi önizle
            Sevdiğin türler|Komedi|Platformlar|Netflix|Bu ay platformlarda yeni|LeXia'nın öğrendikleri|Zevkimi sıfırla
            İzlediklerin|Son baktıkların|Hatırlatmalar|Listelerini yedekle|Yedekten geri yükle|Yedeği sil
            Ana Sayfa tuşu LeXia'yı açsın|Varsayılan ana ekran yap|Bilgisayardan kurulum|TV açılınca LeXia açılsın|TV açılınca bir uygulama başlasın|Kırmızı tuş|Yeşil tuş|Sarı tuş|Mavi tuş
            Güncellemeleri denetle|Otomatik güncelleme|Neleri oynatabilir|Yüklü sürüm|Film listesi|Ayar kilidi
            Hafif mod|Gece önceden hazırlık|Açılış süreleri|Film sayfasının açılması|Ölçümleri sıfırla|Engelli adreslere eriş|Bağlantıyı dene|Yeni oynatıcı|Eski oynatıcıda gelişmiş ses|Geçici dosyaları temizle|Ayarları sıfırla|LeXia'yı kaldır|Son hata|Kurulum sihirbazı
        """.trim().split('|', '\n').map { it.trim() }.filter { it.isNotEmpty() }
    }
}
