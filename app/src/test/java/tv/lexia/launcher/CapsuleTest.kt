package tv.lexia.launcher

import android.app.Activity
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.TextView
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import java.time.Duration

/** Bell notices that come down at the top of the home screen (kullanıcı, 25 Aralık: "birbirine giriyor peş peşe olunca"). */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
class CapsuleTest {
    private fun idle(ms: Long) = shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(ms))
    private fun texts(v: View): List<String> =
        (if (v is TextView && v.text.isNotEmpty()) listOf(v.text.toString()) else emptyList()) +
            if (v is ViewGroup) (0 until v.childCount).flatMap { texts(v.getChildAt(it)) } else emptyList()

    private fun page(): Activity = Robolectric.buildActivity(Activity::class.java).setup().windowFocusChanged(true).get().also { it.setContentView(FrameLayout(it)) }
    private fun on(a: Activity) = texts(a.findViewById(android.R.id.content))

    @After fun tearDown() = NoticeCapsule.off()

    @Test fun oneAfterTheOther() {
        val a = page()
        val told = ArrayList<String>()
        for (name in listOf("Bir", "İki", "Üç")) NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, name, seen = { told += name }))
        val order = ArrayList<String>()
        for (i in 1..200) {
            idle(100)
            val now = on(a)
            assertTrue("two at once: $now", now.size <= 1)
            now.firstOrNull()?.let { if (order.lastOrNull() != it) order += it }
        }
        assertEquals(listOf("Bir", "İki", "Üç"), order)
        assertEquals("each is told when it is seen", order, told)
        assertEquals(emptyList<String>(), on(a))
    }

    /** It came down over the beginning of "Güncelleme geldi" (25 Aralık). */
    @Test @GraphicsMode(GraphicsMode.Mode.NATIVE) @Config(qualifiers = "tr-w960dp-h540dp-land-television-xhdpi")
    fun theyStayClearOfWhatStandsInTheBar() {
        val a = page()
        val frame = a.findViewById<ViewGroup>(android.R.id.content).getChildAt(0) as FrameLayout
        fun seen(bar: Int): IntRange {
            frame.removeAllViews()
            val button = View(a)
            frame.addView(button, FrameLayout.LayoutParams(400, 80).apply { leftMargin = bar; topMargin = 40 })
            idle(50)
            NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "Açlık Oyunları: Hasatta Gündoğumu", "Türkçe dublajı çıktı"), button)
            idle(1_500)
            val body = frame.rootView.let { root -> views(root).first { it is TextView && it.text.startsWith("Açlık") }.parent.parent as View }
            val o = android.graphics.Outline().also { body.outlineProvider.getOutline(body, it) }
            val r = android.graphics.Rect().also { o.getRect(it) }
            val x = IntArray(2).also { body.getLocationInWindow(it) }[0]
            NoticeCapsule.off(); idle(2_000)
            return x + r.left..x + r.right
        }
        val near = seen(1_110)
        assertTrue("$near", near.last <= 1_110 && near.first > 0)
        val far = seen(1_500)
        assertEquals("in the middle where there is room: $far", 960f, (far.first + far.last) / 2f, 2f)
    }

    private fun views(v: View): List<View> = listOf(v) + if (v is ViewGroup) (0 until v.childCount).flatMap { views(v.getChildAt(it)) } else emptyList()

    /** What the bar has a button of its own for: "Kurmak için OK'e bas" came down where OK does nothing. */
    @Test fun whatHasItsOwnButtonDoesNotComeDown() {
        fun n(id: String) = Notice(id, 0, "", "") {}
        assertEquals(listOf(false, false, true), listOf(n("upd:295"), n("home"), n("rel:movie:7:2026-12-25")).map { it.drops })
    }

    /** The bell is counted again at every return: what already waits its turn is not put in once more. */
    @Test fun theSameIsNotSaidTwice() {
        val a = page()
        repeat(3) { NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "Bir")); NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "İki")) }
        val order = ArrayList<String>()
        for (i in 1..200) { idle(100); on(a).firstOrNull()?.let { if (order.lastOrNull() != it) order += it } }
        assertEquals(listOf("Bir", "İki"), order)
    }

    /** The bell is opened: everything is read there. What has not come down yet was not told. */
    @Test fun theyMakeWayForTheBell() {
        val a = page()
        val told = ArrayList<String>()
        for (name in listOf("Bir", "İki")) NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, name, seen = { told += name }))
        idle(1_000)
        NoticeCapsule.off()
        idle(8_000)
        assertEquals(emptyList<String>(), on(a))
        assertEquals(listOf("Bir"), told)
        NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, "Üç"))
        idle(500)
        assertEquals(listOf("Üç"), on(a))
    }

    /** Another page is in front when its turn comes. */
    @Test fun notOnAPageThatIsGone() {
        val a = page()
        val told = ArrayList<String>()
        for (name in listOf("Bir", "İki")) NoticeCapsule.say(a, NoticeCapsule.Word(R.drawable.ic_bell, name, seen = { told += name }))
        idle(500)
        a.finish()
        idle(8_000)
        assertEquals(listOf("Bir"), told)
        val b = page()
        NoticeCapsule.say(b, NoticeCapsule.Word(R.drawable.ic_bell, "Yeni"))
        idle(500)
        assertEquals(listOf("Yeni"), on(b))
    }
}
