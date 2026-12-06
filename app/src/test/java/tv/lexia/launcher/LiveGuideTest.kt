package tv.lexia.launcher

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The public TV guide: its channel names meet the list's, and its programmes are read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveGuideTest {

    @Test fun guideNamesMeetListNames() {
        assertEquals(LiveGuide.key("TRT 1"), LiveGuide.key("TR: TRT 1 HD"))
        assertEquals(LiveGuide.key("TRT 1"), LiveGuide.key("TR: TRT 1 FHD"))
        assertEquals(LiveGuide.key("beIN Sports 2"), LiveGuide.key("TR: beIN SPORTS 2 ʜᴅ (720p)"))
        assertEquals(LiveGuide.key("beIN Sports 1"), LiveGuide.key("TR: beIN SPORTS 1 sᴅ (576p)⚽️"))
        assertEquals(LiveGuide.key("beIN Sports Max 1"), LiveGuide.key("TR:beIN SPORTS MAX  1 ʜᴅ 1080 50 FPS"))
        assertEquals(LiveGuide.key("Kanal D"), LiveGuide.key("KANAL D HD"))
        assertEquals(LiveGuide.key("TRT1"), LiveGuide.key("TRT1.tr"))
        assertTrue(LiveGuide.key("TRT 1") != LiveGuide.key("TRT 2"))
    }

    @Test fun programmesAreRead() {
        val f = SimpleDateFormat("yyyyMMddHHmmss Z", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
        val now = System.currentTimeMillis()
        fun at(ms: Long) = f.format(Date(ms))
        val xml = """<?xml version="1.0" encoding="UTF-8"?>
            <tv>
              <channel id="TRT1.tr"><display-name>TR: TRT 1 HD</display-name></channel>
              <programme channel="TRT1.tr" start="${at(now - 600_000)}" stop="${at(now + 600_000)}"><title>Teşkilat</title><desc>Yeni bölüm</desc></programme>
              <programme channel="TRT1.tr" start="${at(now + 600_000)}" stop="${at(now + 3_600_000)}"><title>Haberler</title></programme>
              <programme channel="TRT1.tr" start="${at(now + 600_000)}" stop="${at(now + 3_600_000)}"><title>Haberler (kopya)</title></programme>
            </tv>"""
        val map = LiveGuide.parse(xml.byteInputStream())
        val list = map[LiveGuide.key("TRT 1")].orEmpty()
        assertEquals(listOf("Teşkilat", "Haberler"), list.map { it.title })
        assertEquals("Yeni bölüm", list[0].about)
    }
}
