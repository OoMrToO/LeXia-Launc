package tv.lexia.launcher

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.util.concurrent.TimeUnit

/** The screensaver's film name over a trailer (TV photos, 21 Aralık): quiet, no platform twice, then gone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class SaverNowTagTest {
    private fun film(provider: String) = Pick(
        title = "Give Me Some Sugah", meta = "", overview = "", backdrop = "/b.jpg", reason = "", trailer = "", logo = "",
        imdb = 6.7, year = "2026-01-02", genres = listOf("Komedi"), runtime = 100, poster = "/p.jpg", kind = "movie",
        provider = provider
    )

    private fun texts(v: View): List<String> = when (v) {
        is TextView -> if (v.visibility == View.VISIBLE && v.text.isNotEmpty()) listOf(v.text.toString()) else emptyList()
        is ViewGroup -> (0 until v.childCount).flatMap { i -> v.getChildAt(i).takeIf { it.visibility == View.VISIBLE }?.let { texts(it) } ?: emptyList() }
        else -> emptyList()
    }

    @Test
    fun thePlatformIsNotWrittenAgainAndTheFactsAreOneQuietLine() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val tag = SaverNowTag(a, Ui(a))
        tag.prepare(film("Netflix"), "YENİ  ·  NETFLIX")
        val shown = texts(tag)
        assertFalse("platform twice: $shown", shown.any { "NETFLIX" in it.uppercase() })
        assertTrue(shown.toString(), "YENİ" in shown)
        assertTrue(shown.toString(), "2026  ·  IMDb 6,7" in shown)
    }

    @Test
    fun theNameComesThenLeavesThePictureAlone() {
        val a = Robolectric.buildActivity(Activity::class.java).setup().get()
        val tag = SaverNowTag(a, Ui(a))
        a.setContentView(tag)
        tag.prepare(film(""), "")
        tag.up(0)
        assertEquals(View.VISIBLE, tag.visibility)
        Shadows.shadowOf(android.os.Looper.getMainLooper()).idleFor(SaverNowTag.STAY_MS + 2_000, TimeUnit.MILLISECONDS)
        assertEquals(View.GONE, tag.visibility)
    }
}
