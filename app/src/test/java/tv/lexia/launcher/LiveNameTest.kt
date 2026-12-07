package tv.lexia.launcher

import org.junit.Assert.assertEquals
import org.junit.Test

/** Channel names as the screen shows them: no country mark, no picture details, no emoji. */
class LiveNameTest {
    @Test fun namesAreClean() {
        assertEquals("NOW TV 4K", LiveTv.shownName("TR: NOW TV 4K"))
        assertEquals("TRT 1", LiveTv.shownName("[TR] TRT 1"))
        assertEquals("Show TV HD", LiveTv.shownName("TR | Show TV HD"))
        assertEquals("beIN SPORTS 2 HD", LiveTv.shownName("TR: beIN SPORTS 2 ʜᴅ (720p)"))
        assertEquals("beIN SPORTS 1 SD", LiveTv.shownName("TR: beIN SPORTS 1 sᴅ (576p)⚽️"))
        assertEquals("beIN SPORTS MAX 1 HD", LiveTv.shownName("TR:beIN SPORTS MAX  1 ʜᴅ 1080 50 FPS"))
        assertEquals("Kanal D", LiveTv.shownName("Kanal D"))
        assertEquals("TRT Spor", LiveTv.shownName("TR- TRT Spor"))
    }

    @Test fun guideKinds() {
        assertEquals("Film", LiveGuide.kindOf("Film"))
        assertEquals("Spor", LiveGuide.kindOf("Sports"))
        assertEquals("Spor", LiveGuide.kindOf("Spor Programı"))
        assertEquals("Haber", LiveGuide.kindOf("Hava Durumu"))
        assertEquals("Çocuk", LiveGuide.kindOf("Animasyon"))
        assertEquals("Belgesel", LiveGuide.kindOf("Gezi & Seyahat"))
        assertEquals("", LiveGuide.kindOf("Magazin"))
    }

    @Test fun logosByName() {
        LiveLogos.use(LiveLogos.build(listOf("kanal-d-tr.png", "show-tr.png", "trt-1-hd-tr.png", "trt-1-tr.png", "now-tr.png",
            "bein-movies-turk-hd-hz-tr.png", "bein-movies-turk-hd-tr.png", "star-tv-tr.png")))
        assertEquals(true, LiveLogos.of("Kanal D HD").endsWith("kanal-d-tr.png"))
        assertEquals(true, LiveLogos.of("Show TV").endsWith("show-tr.png"))
        assertEquals(true, LiveLogos.of("NOW TV 4K").endsWith("now-tr.png"))
        assertEquals(true, LiveLogos.of("Star TV").endsWith("star-tv-tr.png"))
        assertEquals(true, LiveLogos.of("beIN MOVIES TURK HD").endsWith("bein-movies-turk-hd-hz-tr.png"))
        assertEquals("", LiveLogos.of("Bilinmeyen Kanal"))
    }

    // As LiveReminders.seriesName (that object needs the main thread, which a plain test has not).
    private fun series(t: String) = LiveTv.cleanTitle(t).lowercase(java.util.Locale("tr", "TR")).trim()

    @Test fun seriesKeepsItsName() {
        assertEquals("kızılcık şerbeti", series("Kızılcık Şerbeti 85. Bölüm"))
        assertEquals("kızılcık şerbeti", series("Kızılcık Şerbeti (Yeni Bölüm)"))
        assertEquals("yalı çapkını", series("Yalı Çapkını - 3. Sezon"))
        assertEquals(0, LiveGuide.kindColor("Magazin"))
        assertEquals(true, LiveGuide.kindColor("Spor") != 0)
    }
}
