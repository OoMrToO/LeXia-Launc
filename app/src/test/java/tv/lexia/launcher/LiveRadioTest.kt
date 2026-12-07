package tv.lexia.launcher

import android.app.Application
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Radyo: Türkiye's stations read from the open radio list, cleaned and without repeats. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = Application::class)
class LiveRadioTest {
    @Test
    fun readsCleansAndSkipsBrokenOrRepeated() {
        val text = """[
          {"stationuuid":"a","name":"  Power FM  - Türkiye's No.1 ","url_resolved":"https://p.example/live","codec":"MP3","lastcheckok":1,"favicon":"https://p.example/logo.png"},
          {"stationuuid":"b","name":"power fm","url_resolved":"https://p2.example/live","codec":"AAC"},
          {"stationuuid":"c","name":"Bozuk","url_resolved":"https://b.example/live","lastcheckok":0},
          {"stationuuid":"d","name":"Video","url_resolved":"https://v.example/live","codec":"H.264"},
          {"stationuuid":"e","name":"Kral FM","url":"http://k.example/live","favicon":""}
        ]"""
        val list = LiveRadio.parse(text)
        assertEquals(listOf("Power FM", "Kral FM"), list.map { it.name })
        assertEquals("https://p.example/logo.png", list[0].logo)
        assertEquals("", list[1].logo)
        assertEquals("http://k.example/live", list[1].url)
    }
}
