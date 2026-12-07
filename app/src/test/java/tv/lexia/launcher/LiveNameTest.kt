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
}
