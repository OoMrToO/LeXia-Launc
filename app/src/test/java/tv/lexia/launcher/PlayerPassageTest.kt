package tv.lexia.launcher

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Color
import android.view.KeyEvent
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The player's screens on their way in, frame by frame (25 Aralık). */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(sdk = [34], qualifiers = "tr-w960dp-h540dp-land-television-xhdpi", application = Application::class)
class PlayerPassageTest {
    private val min = 60_000L
    private fun stage(f: (PlayerStage) -> Unit) {
        val s = PlayerStage(Bitmap.createBitmap(64, 36, Bitmap.Config.ARGB_8888).apply { eraseColor(Color.rgb(20, 20, 20)) })
        try { f(s) } finally { s.close() }
    }

    /** The round buttons come in round, their names with them: the fade cut both off at the row's own edge. */
    @Test fun theOptionsComeInWhole() = stage { s ->
        val controls = { s.playing { it.copy(showControls = true) }; s.time(48 * min, 124 * min) }
        s.step(1500, controls)
        s.key(KeyEvent.KEYCODE_DPAD_UP)
        var looked = 0
        repeat(30) {
            controls(); s.frame()
            val x = s.text("Kaynak")?.center?.x?.toInt() ?: return@repeat
            val name = s.text("Kaynak")!!
            val b = s.shot()
            fun light(x: Int, y: Int) = Color.green(b.getPixel(x, y))
            // White on nearly black: where the chosen circle begins, in its middle and aside.
            fun top(x: Int) = (0 until 100).firstOrNull { light(x, it) > light(x - 70, it) + 40 }
            val mid = top(x) ?: return@repeat
            val side = top(x + 26) ?: return@repeat
            looked++
            assertTrue("frame $it: cut flat, $mid and $side", side - mid >= 4)
            val words = (name.top.toInt()..name.bottom.toInt()).maxOf { y -> (name.left.toInt()..name.right.toInt()).maxOf { light(it, y) } }
            assertTrue("frame $it: its name is not there yet ($words)", words > 45)
        }
        assertTrue("$looked frames", looked > 8)
    }

    /** What is said of the internet or the source stands clear of the bar, the times and the film's name. */
    @Test fun theNoteStandsOverTheControls() = stage { s ->
        val note = "İnternet bağlantısı yok  ·  gelince film sürecek"
        val controls = { s.playing { it.copy(showControls = true) }; s.time(48 * min, 124 * min) }
        s.step(600, controls)
        com.nuvio.tv.LeXiaRescueNote.said.value = note
        s.step(400, controls)
        val at = s.text(note)!!
        val over = s.texts().filter { it.first != note && it.second.top > 540f && it.second.width > 0 }
        assertTrue("$at over $over", over.isNotEmpty() && over.all { it.second.top > at.bottom + 20 })
        val seek = { s.playing { it.copy(showSeekOverlay = true) }; s.time(62 * min, 124 * min) }
        com.nuvio.tv.LeXiaRescueNote.said.value = note
        s.step(400, seek)
        val then = s.text(note)!!
        val times = s.texts().filter { it.first == "1:02:00" }
        assertTrue("$then over $times", times.size == 2 && times.all { it.second.top > then.bottom + 20 })
    }
}
